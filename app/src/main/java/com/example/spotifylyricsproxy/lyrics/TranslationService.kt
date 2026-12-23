package com.example.spotifylyricsproxy.lyrics

import com.example.spotifylyricsproxy.util.sharedHttpClient
import android.content.Context
import android.util.Log
import com.example.spotifylyricsproxy.core.ChineseConverter
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device lyrics translation using ML Kit.
 */
class TranslationService(@Suppress("UNUSED_PARAMETER") context: Context) {

    companion object {
        private const val TAG = "TranslationService"
        private const val MODEL_DOWNLOAD_TIMEOUT_MS = 90_000L
        private const val ONLINE_TRANSLATE_URL = "https://translate.googleapis.com/translate_a/single"
    }

    private val httpClient = sharedHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val languageIdentifier = LanguageIdentification.getClient(
        LanguageIdentificationOptions.Builder()
            .setConfidenceThreshold(0.5f)
            .build()
    )

    private val translatorLock = Any()
    private val translators = mutableMapOf<String, Translator>()
    @Volatile
    private var closed = false

    /** Normalize a BCP-47 tag to the code ML Kit actually supports (zh variants -> zh). */
    fun normalizeLang(code: String): String = if (code.startsWith("zh")) "zh" else code

    /** Convert simplified Chinese text to traditional (used when target is zh-TW). */
    fun toTraditional(text: String): String = ChineseConverter.toTraditional(text)

    /**
     * Detect the language code of [text] (e.g. "en", "zh", "ja", "ko").
     * Returns null when detection is inconclusive.
     */
    suspend fun detectLanguage(text: String): String? {
        if (text.isBlank() || closed) return null
        return withContext(Dispatchers.IO) {
            try {
                val detected = awaitTask(languageIdentifier.identifyLanguage(text))
                LyricsTranslationHelper.normalizeDetectedLang(detected)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Language detection failed", e)
                null
            }
        }
    }

    /**
     * Batch-translate [lines] via Google Translate's free web endpoint (device-direct).
     * Returns a list with the exact same size as [lines], or null on network/alignment failure.
     */
    suspend fun translateBatchOnline(
        lines: List<String>,
        sourceLang: String?,
        targetLang: String
    ): List<String>? {
        if (lines.isEmpty() || closed) return null
        val sl = sourceLang?.let { normalizeLang(it) } ?: "auto"
        val tl = when (targetLang) {
            "zh-TW", "zh-Hant", "zh-HK" -> "zh-TW"
            "zh" -> "zh-CN"
            "ja" -> "ja"
            else -> "en"
        }
        val query = lines.joinToString("\n") { line ->
            LyricsTranslationHelper.preprocessForTranslation(line, sourceLang ?: "en")
        }
        return withContext(Dispatchers.IO) {
            try {
                val body = FormBody.Builder()
                    .add("client", "gtx")
                    .add("dt", "t")
                    .add("sl", sl)
                    .add("tl", tl)
                    .add("q", query)
                    .build()
                val req = okhttp3.Request.Builder()
                    .url(ONLINE_TRANSLATE_URL)
                    .header("User-Agent", "Mozilla/5.0")
                    .post(body)
                    .build()
                val raw = httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    resp.body?.string()
                } ?: return@withContext null
                val parsed = LyricsTranslationHelper.parseGoogleTranslateResponse(raw) ?: return@withContext null
                LyricsTranslationHelper.alignBatchLines(lines.size, parsed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Online batch translation failed ($sl->$tl): ${e.message}")
                null
            }
        }
    }

    /**
     * Translate [text] from [sourceLang] to [targetLang] on-device via ML Kit.
     */
    suspend fun translate(text: String, sourceLang: String, targetLang: String): String? {
        if (text.isBlank() || closed) return null

        val toTraditional = targetLang == "zh-TW" || targetLang == "zh-Hant" || targetLang == "zh-HK"
        val normSource = normalizeLang(sourceLang)
        val source = TranslateLanguage.fromLanguageTag(normSource) ?: return null
        val target = TranslateLanguage.fromLanguageTag(if (toTraditional) "zh" else normalizeLang(targetLang)) ?: return null
        val prepared = LyricsTranslationHelper.preprocessForTranslation(text, normSource)
        if (prepared.isBlank()) return null

        return withContext(Dispatchers.IO) {
            try {
                val translator = getOrCreateTranslator(source, target) ?: return@withContext null
                val conditions = DownloadConditions.Builder().build()
                val downloaded = withTimeoutOrNull(MODEL_DOWNLOAD_TIMEOUT_MS) {
                    awaitTask(translator.downloadModelIfNeeded(conditions))
                    true
                } ?: return@withContext null
                if (!downloaded || closed) return@withContext null
                val raw = awaitTask(translator.translate(prepared))
                val converted = if (toTraditional) toTraditional(raw) else raw
                LyricsTranslationHelper.postprocessTranslation(text, converted, targetLang)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Translation failed for $sourceLang->$targetLang", e)
                null
            }
        }
    }

    private fun getOrCreateTranslator(source: String, target: String): Translator? {
        val key = "${source}_${target}"
        synchronized(translatorLock) {
            if (closed) return null
            return translators.getOrPut(key) {
                val options = TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(target)
                    .build()
                Translation.getClient(options)
            }
        }
    }

    /** Release all translators and the language identifier. Call from ViewModel.onCleared(). */
    fun onCleared() {
        synchronized(translatorLock) {
            closed = true
            translators.values.forEach { runCatching { it.close() } }
            translators.clear()
        }
        runCatching { languageIdentifier.close() }
    }

    private suspend fun <T> awaitTask(task: Task<T>): T = suspendCancellableCoroutine { continuation ->
        task.addOnSuccessListener { result ->
            if (continuation.isActive) continuation.resume(result)
        }.addOnFailureListener { e ->
            if (continuation.isActive) continuation.resumeWithException(e)
        }.addOnCanceledListener {
            if (continuation.isActive) continuation.cancel()
        }
    }
}
