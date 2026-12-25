package com.example.spotifylyricsproxy.lyrics.kugou

import com.example.spotifylyricsproxy.util.sharedHttpClient
import android.util.Log
import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.LyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import com.example.spotifylyricsproxy.util.awaitResponse
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Kugou word-timed lyrics (KRC → YRC).
 *
 * Reference: Lyricify-Lyrics-Helper (Apache-2.0), `Providers/Web/Kugou/Api.cs`
 *   https://github.com/WXRIW/Lyricify-Lyrics-Helper
 */
class KugouLyricsSource : LyricsSource {

    override val name: String = NAME

    private val client = sharedHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    companion object {
        const val NAME = "kugou"
        private const val TAG = "Kugou"
        private const val SEARCH_URL = "https://songsearch.kugou.com/song_search_v2"
        private const val CANDIDATES_URL = "https://lyrics.kugou.com/search"
        private const val DOWNLOAD_URL = "https://lyrics.kugou.com/download"
        private const val MAX_SONGS = 6
        private const val MAX_LYRIC_FETCHES = 8
        private const val SEARCH_ATTEMPTS = 4
        private const val RETRY_DELAY_MS = 600L
        private val TAGS = Regex("<[^>]+>")
        private val FEAT = Regex("""\s*[(\[（]\s*(?:feat|ft|with)\b[^)\]）]*[)\]）]""", RegexOption.IGNORE_CASE)
    }

    override suspend fun search(request: LyricsSearchRequest): List<LyricCandidate> {
        val bare = request.searchTitle.replace(FEAT, "").trim()
        val simpTitle = ChineseConverter.toSimplified(bare)
        val simpArtist = ChineseConverter.toSimplified(request.artistName)
        val keywords = buildList {
            for (t in listOf(simpTitle, bare, request.searchTitle)) {
                if (t.isBlank()) continue
                add("$t $simpArtist".trim())
                if (simpArtist != request.artistName) {
                    add("$t ${request.artistName}".trim())
                }
            }
        }.distinct()

        return coroutineScope {
            val songSearchDeferred = async(Dispatchers.IO) {
                val songs = keywords.map { kw -> async { searchSongsRetrying(kw) } }.awaitAll()
                    .flatten()
                    .distinctBy { it.optStr("FileHash") ?: "" }
                    .filter { !it.optStr("FileHash").isNullOrBlank() }

                songs.take(MAX_LYRIC_FETCHES).map { song ->
                    async {
                        try {
                            fetchCandidate(song)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Lyric fetch failed: ${e.message}")
                            null
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            val directDeferred = async(Dispatchers.IO) {
                searchDirectLyrics(simpTitle, simpArtist, request.durationMs)
            }
            (songSearchDeferred.await() + directDeferred.await()).distinctBy { it.id }
        }
    }

    private suspend fun searchDirectLyrics(
        simpTitle: String,
        simpArtist: String,
        durationMs: Long
    ): List<LyricCandidate> {
        if (simpTitle.isBlank() || durationMs <= 0L) return emptyList()
        // song_search_v2 now often answers an empty list for everything, so this endpoint is
        // the main way in. "artist - title" misses when the artist is spelled differently
        // (English vs Chinese), so the bare title is tried as well; scoring weeds out wrong songs.
        val keywords = listOfNotNull(
            if (simpArtist.isBlank()) null else "$simpArtist - $simpTitle",
            simpTitle
        )
        val items = keywords.flatMap { kw ->
            val url = "$CANDIDATES_URL?ver=1&man=yes&client=mobi&keyword=${URLEncoder.encode(kw, "UTF-8")}&duration=$durationMs"
            try {
                getJson(url)?.optArr("candidates")
                    ?.mapNotNull { el -> if (el.isJsonObject) el.asJsonObject else null }
                    .orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Direct lyric search failed: ${e.message}")
                emptyList()
            }
        }.distinctBy { it.optStr("id") }
        if (items.isEmpty()) return emptyList()
        return coroutineScope {
            items.take(3).map { item ->
                async(Dispatchers.IO) {
                    try {
                        val id = item.optStr("id") ?: return@async null
                        val accessKey = item.optStr("accesskey") ?: return@async null
                        val content = getJson("$DOWNLOAD_URL?ver=1&client=pc&id=$id&accesskey=$accessKey&fmt=krc&charset=utf8")
                            ?.optStr("content")?.takeIf { it.isNotBlank() } ?: return@async null
                        val yrc = KrcDecoder.krcToYrc(KrcDecoder.decrypt(content)).takeIf { it.isNotBlank() } ?: return@async null
                        LyricCandidate(
                            id = id.toLongOrNull() ?: 0L,
                            trackName = item.optStr("song").orEmpty(),
                            artistName = item.optStr("singer").orEmpty(),
                            albumName = "",
                            durationMs = item.optLong("duration") ?: durationMs,
                            syncedLyrics = yrc,
                            source = name,
                            score = 0
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Direct lyric download failed: ${e.message}")
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    private suspend fun getJson(url: String): JsonObject? {
        client.newCall(Request.Builder().url(url).build()).awaitResponse().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "HTTP ${response.code}")
                return null
            }
            val body = response.body?.string() ?: return null
            val parsed = JsonParser.parseString(body)
            return if (parsed.isJsonObject) parsed.asJsonObject else null
        }
    }

    private suspend fun searchSongsRetrying(keyword: String): List<JsonObject> {
        repeat(SEARCH_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_DELAY_MS * attempt)
            val songs = try {
                searchSongs(keyword)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Search failed: ${e.message}")
                emptyList()
            }
            if (songs.isNotEmpty()) return songs
            Log.i(TAG, "Empty search (attempt ${attempt + 1}) for '$keyword'")
        }
        return emptyList()
    }

    private suspend fun searchSongs(keyword: String): List<JsonObject> {
        val url = "$SEARCH_URL?keyword=${URLEncoder.encode(keyword, "UTF-8")}" +
            "&page=1&pagesize=$MAX_SONGS&platform=WebFilter"
        val lists = getJson(url)?.optObj("data")?.optArr("lists") ?: return emptyList()
        return lists.mapNotNull { el -> if (el.isJsonObject) el.asJsonObject else null }
    }

    private suspend fun fetchCandidate(song: JsonObject): LyricCandidate? {
        val hash = song.optStr("FileHash") ?: return null
        val durationMs = (song.optLong("Duration") ?: 0L) * 1000
        val best = getJson("$CANDIDATES_URL?ver=1&man=yes&client=mobi&hash=$hash&duration=$durationMs")
            ?.optArr("candidates")?.firstOrNull()
            ?.let { if (it.isJsonObject) it.asJsonObject else null }
            ?: return null
        val id = best.optStr("id") ?: return null
        val accessKey = best.optStr("accesskey") ?: return null
        val content = getJson("$DOWNLOAD_URL?ver=1&client=pc&id=$id&accesskey=$accessKey&fmt=krc&charset=utf8")
            ?.optStr("content")?.takeIf { it.isNotBlank() } ?: return null
        val yrc = KrcDecoder.krcToYrc(KrcDecoder.decrypt(content)).takeIf { it.isNotBlank() } ?: return null

        fun text(key: String) = song.optStr(key)?.replace(TAGS, "").orEmpty()
        return LyricCandidate(
            id = id.toLongOrNull() ?: 0L,
            trackName = text("SongName"),
            artistName = text("SingerName"),
            albumName = text("AlbumName"),
            durationMs = durationMs,
            syncedLyrics = yrc,
            source = name,
            score = 0
        )
    }

    private fun JsonObject.optStr(key: String): String? {
        val el = get(key) ?: return null
        return if (!el.isJsonNull && el.isJsonPrimitive) el.asString else null
    }

    private fun JsonObject.optLong(key: String): Long? {
        val el = get(key) ?: return null
        return if (!el.isJsonNull && el.isJsonPrimitive) runCatching { el.asLong }.getOrNull() else null
    }

    private fun JsonObject.optObj(key: String): JsonObject? {
        val el = get(key) ?: return null
        return if (!el.isJsonNull && el.isJsonObject) el.asJsonObject else null
    }

    private fun JsonObject.optArr(key: String): JsonArray? {
        val el = get(key) ?: return null
        return if (!el.isJsonNull && el.isJsonArray) el.asJsonArray else null
    }
}
