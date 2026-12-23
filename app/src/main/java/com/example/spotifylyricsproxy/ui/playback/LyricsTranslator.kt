package com.example.spotifylyricsproxy.ui.playback

import android.content.Context
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import com.example.spotifylyricsproxy.core.model.LrcLine
import com.example.spotifylyricsproxy.lyrics.LyricsTranslationHelper
import com.example.spotifylyricsproxy.lyrics.TranslationService
import com.example.spotifylyricsproxy.ui.theme.TranslationPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * The translation shown under (or instead of) the lyrics on screen: shipped translations,
 * Simplified/Traditional conversion, then online and on-device machine translation.
 */
class LyricsTranslator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val parsedLyrics: StateFlow<List<LrcLine>>,
    private val currentLine: StateFlow<LrcLine?>,
    /** False while there is no network; on-device translation still runs. */
    private val isOnline: () -> Boolean
) {
    private companion object {
        const val TAG = "LyricsTranslator"
    }

    private val translationService = TranslationService(context)

    private val _translatedLine = MutableStateFlow<String?>(null)
    val translatedLine: StateFlow<String?> = _translatedLine.asStateFlow()

    private val _lineTranslations = MutableStateFlow<Map<Int, String>>(emptyMap())
    val lineTranslations: StateFlow<Map<Int, String>> = _lineTranslations.asStateFlow()

    /** Indices of lines currently awaiting machine translation (controls per-line preparing text). */
    private val _pendingTranslationIndices = MutableStateFlow<Set<Int>>(emptySet())
    val pendingTranslationIndices: StateFlow<Set<Int>> = _pendingTranslationIndices.asStateFlow()

    /** True while a machine translation is pending (first use also downloads a language pack). */
    private val _isPreparingTranslation = MutableStateFlow(false)
    val isPreparingTranslation: StateFlow<Boolean> = _isPreparingTranslation.asStateFlow()

    private var translationGeneration = 0L

    /**
     * Translation shipped with the lyrics (NetEase / QQ / TTML), converted for the target.
     * These are Chinese, so they only serve Chinese targets. Instant, no ML model needed.
     */
    private fun shippedTranslation(line: LrcLine): String? {
        val text = line.translation ?: return null
        return when (_targetTranslationLang.value) {
            "zh" -> convertChineseForm(text, "simplified")
            "zh-TW" -> convertChineseForm(text, "traditional")
            else -> null
        }
    }

    private var fullTranslationJob: Job? = null

    private val _isTranslationEnabled = MutableStateFlow(false)
    val isTranslationEnabled: StateFlow<Boolean> = _isTranslationEnabled.asStateFlow()

    private val _targetTranslationLang = MutableStateFlow(TranslationPrefs.loadTargetLang(context))
    val targetTranslationLang: StateFlow<String> = _targetTranslationLang.asStateFlow()

    private val _detectedLyricsLang = MutableStateFlow<String?>(null)
    val detectedLyricsLang: StateFlow<String?> = _detectedLyricsLang.asStateFlow()

    init {
        observeCurrentLineForTranslation()
        observeLyricsForFullTranslation()
        scope.launch {
            snapshotFlow { LyricDisplayPreferences.chineseConvertMode.value }
                .drop(1)
                .collect { onChineseConvertModeChanged() }
        }
    }

    fun release() = translationService.onCleared()

    fun setEnabled(enabled: Boolean) {
        _isTranslationEnabled.value = enabled
        if (enabled) {
            // Sync chineseForm with the current translation target
            syncChineseFormFromTarget(_targetTranslationLang.value)
            // Re-translate the current lyrics with the active target.
            val lines = parsedLyrics.value
            if (lines.isNotEmpty()) {
                _lineTranslations.value = emptyMap()
                translateLyricsInFull(lines)
            }
        } else {
            translationGeneration++
            fullTranslationJob?.cancel()
            _lineTranslations.value = emptyMap()
            _pendingTranslationIndices.value = emptySet()
            _isPreparingTranslation.value = false
            _translatedLine.value = null
            _detectedLyricsLang.value = null
            // Reset chinese form to original when translation is off
            LyricDisplayPreferences.setChineseForm("original")
        }
    }

    fun setTargetLang(lang: String) {
        _targetTranslationLang.value = lang
        TranslationPrefs.saveTargetLang(context, lang)
        syncChineseFormFromTarget(lang)
        // Re-translate in the new target language.
        if (_isTranslationEnabled.value) {
            _lineTranslations.value = emptyMap()
            _translatedLine.value = null
            val lines = parsedLyrics.value
            if (lines.isNotEmpty()) {
                translateLyricsInFull(lines)
            }
        }
    }

    private fun syncChineseFormFromTarget(lang: String) {
        if (!_isTranslationEnabled.value) return
        // "below" keeps the lyrics as-is; the converted text goes in the translation line.
        if (LyricDisplayPreferences.chineseConvertMode.value == "below") {
            LyricDisplayPreferences.setChineseForm("original")
            return
        }
        when (lang) {
            "zh-TW" -> LyricDisplayPreferences.setChineseForm("traditional")
            "zh" -> LyricDisplayPreferences.setChineseForm("simplified")
            else -> LyricDisplayPreferences.setChineseForm("original")
        }
    }

    private fun currentLineIndex(lines: List<LrcLine>, line: LrcLine?): Int {
        if (line == null || lines.isEmpty()) return -1
        val refIdx = lines.indexOfFirst { it === line }
        return if (refIdx >= 0) refIdx else lines.indexOf(line)
    }

    private fun publishTranslations(lines: List<LrcLine>, map: Map<Int, String>) {
        val snapshot = map.toMap()
        _lineTranslations.value = snapshot
        val cur = currentLine.value
        val idx = currentLineIndex(lines, cur)
        _translatedLine.value = (if (idx >= 0) snapshot[idx] else null) ?: cur?.let { shippedTranslation(it) }
    }

    private fun observeCurrentLineForTranslation() {
        scope.launch {
            currentLine.collect { line ->
                if (line == null || !_isTranslationEnabled.value) {
                    _translatedLine.value = null
                    return@collect
                }
                val lines = parsedLyrics.value
                val idx = currentLineIndex(lines, line)
                val mapped = if (idx >= 0) _lineTranslations.value[idx] else null
                _translatedLine.value = mapped ?: shippedTranslation(line)
            }
        }
    }

    /** Translate the entire lyrics block in one call so context is preserved. */
    private fun observeLyricsForFullTranslation() {
        scope.launch {
            parsedLyrics.collect { lines ->
                if (lines.isNotEmpty() && _isTranslationEnabled.value) {
                    translateLyricsInFull(lines)
                }
            }
        }
    }

    /**
     * Whether a translation pass is meaningful for [detected] -> [target].
     * zh -> zh-TW still needs work (simplified -> traditional conversion),
     * but nothing to do when the lyrics are already traditional.
     */
    private fun needsTranslation(detected: String, target: String): Boolean {
        val d = translationService.normalizeLang(detected)
        val t = translationService.normalizeLang(target)
        if (d != t) return true
        val tradTarget = target == "zh-TW" || target == "zh-Hant" || target == "zh-HK"
        val detectedAlreadyTrad =
            detected == "zh-TW" || detected == "zh-Hant" || detected == "zh-HK"
        return tradTarget && !detectedAlreadyTrad
    }

    /**
     * Language ID only says "zh", never which script, so Chinese lyrics with a
     * Chinese target skip the translator and are converted by script instead.
     */
    private fun isChineseToChinese(detected: String, target: String): Boolean =
        translationService.normalizeLang(detected) == "zh" && (target == "zh" || target == "zh-TW")

    private fun applyChineseConversion(
        lines: List<LrcLine>,
        target: String
    ) {
        val form = if (target == "zh-TW") "traditional" else "simplified"
        if (LyricDisplayPreferences.chineseConvertMode.value == "below") {
            LyricDisplayPreferences.setChineseForm("original")
            val convertedMap = lines.mapIndexedNotNull { idx, l ->
                val converted = convertChineseForm(l.text, form)
                if (converted != l.text) idx to converted else null
            }.toMap()
            publishTranslations(lines, convertedMap)
        } else {
            LyricDisplayPreferences.setChineseForm(form)
            _lineTranslations.value = emptyMap()
            _translatedLine.value = null
        }
    }

    /** Re-apply after the user switches between "replace" and "below". */
    private fun onChineseConvertModeChanged() {
        syncChineseFormFromTarget(_targetTranslationLang.value)
        val lines = parsedLyrics.value
        if (_isTranslationEnabled.value && lines.isNotEmpty()) translateLyricsInFull(lines)
    }

    /** Translate all lines (supporting mixed-language lyrics, shipped translations, online batch, and ML Kit fallback). */
    private fun translateLyricsInFull(lines: List<LrcLine>) {
        fullTranslationJob?.cancel()
        val gen = ++translationGeneration
        _pendingTranslationIndices.value = emptySet()
        _isPreparingTranslation.value = false
        fullTranslationJob = scope.launch {
            try {
                translateLyricsInFullInner(lines, gen)
            } finally {
                if (translationGeneration == gen) {
                    _isPreparingTranslation.value = false
                    _pendingTranslationIndices.value = emptySet()
                }
            }
        }
    }

    private data class PendingTranslationLine(val index: Int, val text: String, val sourceLang: String)

    private suspend fun translateLyricsInFullInner(
        lines: List<LrcLine>,
        gen: Long
    ) {
        val target = _targetTranslationLang.value
        val resultMap = mutableMapOf<Int, String>()

        lines.forEachIndexed { idx, line ->
            shippedTranslation(line)?.let { resultMap[idx] = it }
        }

        val nonBlankLines = lines.withIndex().filter { it.value.text.isNotBlank() }
        if (nonBlankLines.isEmpty()) {
            if (translationGeneration == gen) {
                _lineTranslations.value = emptyMap()
                _translatedLine.value = null
            }
            return
        }

        val translatableLines = nonBlankLines.filter { !LyricsTranslationHelper.isNonTranslatable(it.value.text) }
        val shippedOnTranslatable = translatableLines.count { it.index in resultMap }
        if (translatableLines.isEmpty() ||
            shippedOnTranslatable == translatableLines.size ||
            (resultMap.size.toFloat() / nonBlankLines.size >= 0.85f &&
                translatableLines.all { it.index in resultMap })
        ) {
            if (translationGeneration == gen) publishTranslations(lines, resultMap)
            return
        }

        try {
            val sampleText = translatableLines.take(15).joinToString("\n") { it.value.text }
            val scriptFirstPass = LyricsTranslationHelper.detectSongDominantScript(sampleText)
            val songDominant = scriptFirstPass ?: translationService.detectLanguage(sampleText)
            if (translationGeneration != gen) return
            _detectedLyricsLang.value = songDominant

            val pending = mutableListOf<PendingTranslationLine>()
            var hasForeignTranslatable = false

            for ((idx, line) in translatableLines) {
                if (idx in resultMap) continue
                val scriptLang = LyricsTranslationHelper.detectScriptLang(line.text, songDominant)
                val srcLang = scriptLang
                    ?: if (LyricsTranslationHelper.isLatinScriptLang(songDominant)) songDominant!!
                    else (translationService.detectLanguage(line.text) ?: "en")
                if (translationGeneration != gen) return

                if (isChineseToChinese(srcLang, target)) {
                    if (LyricDisplayPreferences.chineseConvertMode.value == "below") {
                        val form = if (target == "zh-TW") "traditional" else "simplified"
                        val converted = convertChineseForm(line.text, form)
                        if (converted != line.text) resultMap[idx] = converted
                    }
                } else if (needsTranslation(srcLang, target)) {
                    hasForeignTranslatable = true
                    pending.add(PendingTranslationLine(idx, line.text, srcLang))
                }
            }

            if (songDominant != null && isChineseToChinese(songDominant, target) && !hasForeignTranslatable) {
                applyChineseConversion(lines, target)
                return
            }

            publishTranslations(lines, resultMap)
            if (pending.isEmpty()) return

            val pendingSet = pending.mapTo(mutableSetOf()) { it.index }
            _pendingTranslationIndices.value = pendingSet.toSet()
            _isPreparingTranslation.value = true

            val groupedByKey = linkedMapOf<Pair<String, String>, MutableList<Int>>()
            for (item in pending) {
                groupedByKey.getOrPut(item.sourceLang to item.text) { mutableListOf() }.add(item.index)
            }
            val translatedKeys = mutableSetOf<Pair<String, String>>()

            if (isOnline()) {
                val bySource = groupedByKey.keys.groupBy { it.first }
                for ((srcLang, keys) in bySource) {
                    val indexed = keys.mapIndexed { kIdx, (_, text) -> kIdx to text }
                    val batches = LyricsTranslationHelper.splitIntoBatches(indexed)
                    for (batch in batches) {
                        if (translationGeneration != gen) return
                        val batchTexts = batch.map { it.second }
                        val batchResult = translationService.translateBatchOnline(batchTexts, srcLang, target)
                        if (translationGeneration != gen) return
                        if (batchResult != null && batchResult.size == batch.size) {
                            batch.forEachIndexed { bIdx, (_, origText) ->
                                val key = srcLang to origText
                                val cleaned = LyricsTranslationHelper.postprocessTranslation(
                                    origText,
                                    batchResult[bIdx],
                                    target
                                )
                                groupedByKey[key]?.forEach { lineIdx ->
                                    if (cleaned != null) resultMap[lineIdx] = cleaned
                                    pendingSet.remove(lineIdx)
                                }
                                translatedKeys.add(key)
                            }
                            _pendingTranslationIndices.value = pendingSet.toSet()
                            publishTranslations(lines, resultMap)
                        }
                    }
                }
            }

            for ((key, lineIndices) in groupedByKey) {
                if (translationGeneration != gen) return
                if (key in translatedKeys) continue
                val (srcLang, origText) = key
                val translated = translationService.translate(origText, srcLang, target)
                if (translationGeneration != gen) return
                lineIndices.forEach { lineIdx ->
                    if (translated != null) resultMap[lineIdx] = translated
                    pendingSet.remove(lineIdx)
                }
                _pendingTranslationIndices.value = pendingSet.toSet()
                if (translated != null) publishTranslations(lines, resultMap)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Full translation failed", e)
            if (translationGeneration == gen) publishTranslations(lines, resultMap)
        }
    }
}
