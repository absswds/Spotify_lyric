package com.example.spotifylyricsproxy.lyrics.netease

import com.example.spotifylyricsproxy.util.sharedHttpClient
import android.util.Log
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.LyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import com.example.spotifylyricsproxy.util.awaitResponse
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Netease Cloud Music lyrics provider.
 *
 * Uses the undocumented but public music.163.com search and lyric endpoints.
 * No API key, no encryption needed for basic LRC+translation.
 * Translation (tlyric) is returned alongside the main lyric when available.
 *
 * Reference: Lyricify-Lyrics-Helper (Apache-2.0)
 *   https://github.com/WXRIW/Lyricify-Lyrics-Helper
 */
class NeteaseLyricsSource : LyricsSource {

    override val name: String = "netease"

    private val client = sharedHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val gson = Gson()

    companion object {
        private const val TAG = "Netease"
        private const val MAX_SONGS = 3
        private const val SEARCH_URL = "https://music.163.com/api/cloudsearch/pc"
        private const val LYRIC_URL = "https://music.163.com/api/song/lyric/v1"
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
    }

    override suspend fun search(request: LyricsSearchRequest): List<LyricCandidate> {
        val songs = try {
            searchSongs("${request.searchTitle} ${request.artistName}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Search failed: ${e.message}")
            return emptyList()
        }

        if (songs.isEmpty()) {
            Log.i(TAG, "No search results for '${request.trackName}'")
            return emptyList()
        }

        return coroutineScope {
            songs.take(MAX_SONGS).map { song ->
                async(Dispatchers.IO) {
                    val lrcText = try {
                        fetchLrc(song.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Lyric fetch failed for ${song.id}: ${e.message}")
                        null
                    }
                    LyricCandidate(
                        id = song.id,
                        trackName = song.name,
                        artistName = song.resolvedArtists.joinToString(", ") { it.name },
                        albumName = song.resolvedAlbum?.name ?: "",
                        durationMs = song.resolvedDuration,
                        syncedLyrics = lrcText?.lyric,
                        plainLyrics = null,
                        translation = lrcText?.translation,
                        source = name,
                        score = 0,
                        artistAliases = song.resolvedArtists
                            .flatMap { it.alias.orEmpty() + it.alia.orEmpty() + it.tns.orEmpty() }
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                    )
                }
            }.awaitAll().filter { !it.syncedLyrics.isNullOrBlank() }
        }
    }

    private suspend fun searchSongs(keyword: String): List<NeteaseSong> {
        val url = "$SEARCH_URL?csrf_token=&hlpretag=&hlposttag=&s=${
            java.net.URLEncoder.encode(keyword, "UTF-8")
        }&type=1&offset=0&total=true&limit=10"

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://music.163.com/")
            .build()

        val body = client.newCall(request).awaitResponse().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "Search HTTP ${response.code}")
                return emptyList()
            }
            response.body?.string() ?: return emptyList()
        }

        val parsed = try {
            gson.fromJson(body, NeteaseSearchResponse::class.java)
        } catch (e: Exception) {
            Log.w(TAG, "Search JSON parse error: ${e.message}")
            return emptyList()
        } ?: return emptyList()

        if (parsed.code != 200L) {
            Log.w(TAG, "Netease search code=${parsed.code}")
            return emptyList()
        }

        return parsed.result?.songs ?: emptyList()
    }

    private suspend fun fetchLrc(songId: Long): LrcResult? {
        val url = "$LYRIC_URL?id=$songId&lv=-1&kv=-1&tv=-1&rv=-1&yv=-1"

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://music.163.com/")
            .build()

        val body = client.newCall(request).awaitResponse().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "Lyric HTTP ${response.code} for id=$songId")
                return null
            }
            response.body?.string() ?: return null
        }

        val parsed = try {
            gson.fromJson(body, NeteaseLyricResponse::class.java)
        } catch (e: Exception) {
            Log.w(TAG, "Lyric JSON parse error: ${e.message}")
            return null
        } ?: return null

        if (parsed.code != 200L) return null

        val yrc = parsed.yrc?.lyric?.takeIf { it.isNotBlank() }
        val lrc = yrc ?: parsed.lrc?.lyric
        val translation = parsed.tlyric?.lyric
        if (lrc.isNullOrBlank()) return null

        return LrcResult(
            lyric = lrc,
            translation = if (translation.isNullOrBlank()) null else translation
        )
    }
}

/** Internal container for lyric + optional translation */
data class LrcResult(
    val lyric: String,
    val translation: String? = null
)
