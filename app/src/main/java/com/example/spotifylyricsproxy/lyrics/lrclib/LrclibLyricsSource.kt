package com.example.spotifylyricsproxy.lyrics.lrclib

import com.example.spotifylyricsproxy.util.sharedHttpClient
import android.util.Log
import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.LyricsSource
import com.example.spotifylyricsproxy.util.awaitResponse
import kotlinx.coroutines.CancellationException
import okhttp3.Request
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class LrclibLyricsSource : LyricsSource {

    override val name: String = "lrclib"

    private val client = sharedHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", BROWSER_UA)
                .build()
            chain.proceed(req)
        }
        .build()

    // Separate client without custom User-Agent for /api/get/{id} (mirrors working Python/curl).
    private val enrichClient = sharedHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val api: LrclibApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://lrclib.net/")
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(LrclibApi::class.java)
    }

    companion object {
        private val BROWSER_UA = "LyricsCard/${com.example.spotifylyricsproxy.BuildConfig.VERSION_NAME} (https://github.com/absswds/Spotify_lyric)"
        private fun toSimplified(s: String) = ChineseConverter.toSimplified(s)
    }

    private suspend fun enrichSynced(id: Long): LrclibSearchResult? {
        val body = try {
            val req = Request.Builder().url("https://lrclib.net/api/get/$id").build()
            enrichClient.newCall(req).awaitResponse().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        val json = try { JSONObject(body) } catch (_: Exception) { return null }
        fun optNullableStr(key: String): String =
            if (json.isNull(key)) "" else json.optString(key, "").takeIf { it != "null" }.orEmpty()
        val txt = optNullableStr("syncedLyrics").removePrefix("\uFEFF").trimStart()
        if (txt.isEmpty() || !txt.startsWith("[")) return null
        return LrclibSearchResult(
            id = id,
            trackName = optNullableStr("trackName"),
            artistName = optNullableStr("artistName"),
            albumName = optNullableStr("albumName"),
            duration = json.optDouble("duration", 0.0),
            syncedLyrics = txt,
            plainLyrics = optNullableStr("plainLyrics").takeIf { it.isNotEmpty() }
        )
    }

    override suspend fun search(request: LyricsSearchRequest): List<LyricCandidate> {
        val preciseResult: LrclibGetResult? = try {
            api.getByTrack(
                trackName = request.trackName,
                artistName = request.artistName,
                albumName = request.albumName.ifEmpty { null },
                durationSec = if (request.durationMs > 0) request.durationMs / 1000.0 else null
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Lrclib", "Precise: ${e.message}")
            null
        }
        if (preciseResult?.syncedLyrics != null) return listOf(preciseResult.toCandidate())

        val simplifiedTitle = toSimplified(request.trackName)
        val simplifiedArtist = toSimplified(request.artistName)
        var seen = emptySet<Long>()
        val queries = listOf(
            "${request.trackName} ${request.artistName}".trim(),
            "$simplifiedTitle $simplifiedArtist".trim(),
            request.trackName.trim(),
            simplifiedTitle.trim()
        ).filter { it.isNotEmpty() }.distinct()

        val found = mutableListOf<LyricCandidate>()
        for (attempt in queries) {
            val raw = try {
                api.search(attempt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Lrclib", "Search $attempt: ${e.message}")
                continue
            }
            Log.i("Lrclib", "Search '$attempt': ${raw.size} results")
            for (r in raw) {
                if (r.id in seen) continue
                seen = seen + r.id
                val enriched = enrichSynced(r.id) ?: continue
                found.add(enriched.toCandidate())
                if (found.size >= 3) return found
            }
            if (found.isNotEmpty()) return found
        }
        return if (preciseResult != null) listOf(preciseResult.toCandidate()) else emptyList()
    }

    private fun LrclibGetResult.toCandidate() = LyricCandidate(
        id = id, trackName = trackName, artistName = artistName,
        albumName = albumName, durationMs = (duration * 1000).toLong(),
        syncedLyrics = syncedLyrics, plainLyrics = plainLyrics, source = name
    )

    private fun LrclibSearchResult.toCandidate() = LyricCandidate(
        id = id, trackName = trackName, artistName = artistName,
        albumName = albumName, durationMs = (duration * 1000).toLong(),
        syncedLyrics = syncedLyrics, plainLyrics = plainLyrics, source = name
    )
}

data class LyricsSearchRequest(
    val trackName: String,
    val artistName: String,
    val albumName: String = "",
    val durationMs: Long = 0,
    /** Spotify track id, for sources indexed by it (AMLL TTML DB). */
    val trackId: String = ""
) {
    val searchTitle: String
        get() = trackName
            .replace(SEARCH_DOT_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    companion object {
        private val SEARCH_DOT_REGEX = Regex("[．·・•‧。]")
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
