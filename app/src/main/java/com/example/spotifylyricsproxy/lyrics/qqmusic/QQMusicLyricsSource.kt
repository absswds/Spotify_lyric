package com.example.spotifylyricsproxy.lyrics.qqmusic

import com.example.spotifylyricsproxy.util.sharedHttpClient
import com.example.spotifylyricsproxy.core.ChineseConverter
import com.example.spotifylyricsproxy.core.model.LyricCandidate
import com.example.spotifylyricsproxy.lyrics.LyricsSource
import com.example.spotifylyricsproxy.lyrics.lrclib.LyricsSearchRequest
import com.example.spotifylyricsproxy.util.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit

private const val MAX_SONGS = 3

class QQMusicLyricsSource : LyricsSource {

    override val name: String = "qqmusic"

    private val client = sharedHttpClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private data class QqSong(
        val id: Long,
        val name: String,
        val singer: String,
        val album: String,
        val durationMs: Long
    )

    private companion object {
        const val TAG = "QQMusic"
        const val MOBILE_VERSION = "20080508"
        const val MOBILE_METHOD_KEY = "music.search.SearchCgiService.DoSearchForQQMusicMobile"
        val HIGHLIGHT = Regex("</?em>")
    }

    override suspend fun search(request: LyricsSearchRequest): List<LyricCandidate> =
        withContext(Dispatchers.IO) {
            try {
                val simpTitle = ChineseConverter.toSimplified(request.searchTitle)
                val simpArtist = ChineseConverter.toSimplified(request.artistName)
                // The Android search endpoint answers where the old web one times out. A
                // title-only retry finds songs whose artist is spelled differently on QQ
                // (English vs Chinese); LyricMatcher rejects wrong-artist hits afterwards.
                // Both queries always run: with an English artist name the top hits can all be
                // covers, while the bare title lists the original first (and vice versa).
                var songs = (searchMobile("$simpTitle $simpArtist".trim()) + searchMobile(simpTitle))
                    .distinctBy { it.id }
                if (songs.isEmpty()) songs = searchLegacy("$simpTitle $simpArtist".trim())
                // Closest in length first: the right recording is rarely the one a fixed cap keeps.
                if (request.durationMs > 0) songs = songs.sortedBy { kotlin.math.abs(it.durationMs - request.durationMs) }
                android.util.Log.i(TAG, "Found ${songs.size} songs for ${request.trackName}")
                if (songs.isEmpty()) return@withContext emptyList()

                coroutineScope {
                    songs.take(MAX_SONGS).map { song -> async { fetchCandidate(song) } }.awaitAll()
                }.filterNotNull()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "Search failed: ${e.message}")
                emptyList()
            }
        }

    /** The endpoint now and then answers an empty list for a query that works a moment later. */
    private suspend fun searchMobile(keyword: String): List<QqSong> {
        repeat(2) { attempt ->
            if (attempt > 0) kotlinx.coroutines.delay(500)
            val songs = searchMobileOnce(keyword)
            if (songs.isNotEmpty()) return songs
        }
        return emptyList()
    }

    private suspend fun searchMobileOnce(keyword: String): List<QqSong> {
        if (keyword.isBlank()) return emptyList()
        return try {
            val param = JSONObject()
                .put("query", keyword).put("highlight", 1).put("searchid", "").put("sub_searchid", 0)
                .put("search_type", 0).put("nqc_flag", 0).put("sin", 0).put("ein", 30)
                .put("page_num", 1).put("num_per_page", 10).put("cat", 2).put("grp", 1)
                .put("remoteplace", "").put("from", "").put("multi_zhida", 1).put("sem", 0)
                .put("related_data", "").put("ambi_data", "")
            val body = JSONObject()
                .put("comm", JSONObject().put("ct", "11").put("v", MOBILE_VERSION)
                    .put("tmeLoginType", "0").put("tmeLoginMethod", "0"))
                .put(MOBILE_METHOD_KEY, JSONObject()
                    .put("module", "music.search.SearchCgiService")
                    .put("method", "DoSearchForQQMusicMobile")
                    .put("param", param))
            val req = Request.Builder()
                .url("https://u6.y.qq.com/cgi-bin/musicu.fcg")
                .header("User-Agent", "QQMusic $MOBILE_VERSION(android)")
                .post(body.toString().toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            val text = client.newCall(req).awaitResponse().use { if (it.isSuccessful) it.body?.string() else null }
                ?: return emptyList()
            val list = JSONObject(text).optJSONObject(MOBILE_METHOD_KEY)
                ?.optJSONObject("data")?.optJSONObject("body")?.optJSONArray("item_song")
                ?: return emptyList()
            (0 until list.length()).mapNotNull { i ->
                val s = list.optJSONObject(i) ?: return@mapNotNull null
                val id = s.optLong("id", 0L)
                if (id <= 0L) return@mapNotNull null
                QqSong(
                    id = id,
                    name = s.optString("name").replace(HIGHLIGHT, ""),
                    singer = s.optJSONArray("singer")?.optJSONObject(0)?.optString("name").orEmpty().replace(HIGHLIGHT, ""),
                    album = s.optJSONObject("album")?.optString("name").orEmpty(),
                    durationMs = s.optInt("interval", 0) * 1000L
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(TAG, "Mobile search failed: ${e.message}")
            emptyList()
        }
    }

    /** The old web endpoint: kept as a last resort in case the Android one changes. */
    private suspend fun searchLegacy(keyword: String): List<QqSong> {
        if (keyword.isBlank()) return emptyList()
        return try {
            val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=${URLEncoder.encode(keyword, "UTF-8")}" +
                "&format=json&p=1&n=3&cr=1&aggr=1"
            val text = client.newCall(Request.Builder().url(url).header("Referer", "https://y.qq.com/").build())
                .awaitResponse().use { if (it.isSuccessful) it.body?.string() else null } ?: return emptyList()
            val list = JSONObject(unwrapJsonp(text)).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
                ?: return emptyList()
            (0 until list.length()).mapNotNull { i ->
                val s = list.optJSONObject(i) ?: return@mapNotNull null
                val id = s.optLong("songid", 0L)
                if (id <= 0L) return@mapNotNull null
                QqSong(
                    id = id,
                    name = s.optString("songname"),
                    singer = s.optJSONArray("singer")?.optJSONObject(0)?.optString("name").orEmpty(),
                    album = s.optJSONObject("album")?.optString("name").orEmpty(),
                    durationMs = s.optInt("interval", 0) * 1000L
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(TAG, "Legacy search failed: ${e.message}")
            emptyList()
        }
    }

    private suspend fun fetchCandidate(song: QqSong): LyricCandidate? {
        return try {
            val lyricUrl = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?musicid=${song.id}&g_tk=5381&format=json"
            val lyricBody = client.newCall(Request.Builder().url(lyricUrl).header("Referer", "https://y.qq.com/").build())
                .awaitResponse().use { if (it.isSuccessful) it.body?.string() else null }
            val lyricJson = lyricBody?.let { JSONObject(unwrapJsonp(it)) }
                ?.takeIf { it.optInt("retcode", -1) == 0 }
            val lrc = lyricJson?.optString("lyric", "").orEmpty().takeIf { it.isNotEmpty() }?.let {
                runCatching { Base64.getDecoder().decode(it).decodeToString() }.getOrNull()
            }
            val lyrics = fetchQrcAsYrc(song.id) ?: lrc ?: return null
            val trans = lyricJson?.optString("trans", "").orEmpty().takeIf { it.isNotEmpty() }?.let {
                runCatching { Base64.getDecoder().decode(it).decodeToString() }.getOrNull()?.takeIf { t -> t.isNotBlank() }
            }
            LyricCandidate(
                id = song.id,
                trackName = song.name,
                artistName = song.singer,
                albumName = song.album,
                durationMs = song.durationMs,
                syncedLyrics = lyrics,
                plainLyrics = null,
                translation = trans,
                source = name,
                score = 0
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w(TAG, "Lyric fetch failed for ${song.id}: ${e.message}")
            null
        }
    }

    private fun unwrapJsonp(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length >= 2 && trimmed.startsWith("(") && trimmed.endsWith(")")) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
    }

    /**
     * Word-timed QRC via lyric_download.fcg, converted to YRC; null when absent or on any failure.
     * Request parameters from Lyricify Lyrics Helper (Apache-2.0), `Providers/Web/QQMusic/Api.cs`.
     */
    private suspend fun fetchQrcAsYrc(songid: Long): String? = try {
        val body = FormBody.Builder()
            .add("version", "15")
            .add("miniversion", "82")
            .add("lrctype", "4")
            .add("musicid", songid.toString())
            .build()
        val response = client.newCall(
            Request.Builder().url("https://c.y.qq.com/qqmusic/fcgi-bin/lyric_download.fcg")
                .header("Referer", "https://y.qq.com/")
                .post(body)
                .build()
        ).awaitResponse().use { if (it.isSuccessful) it.body?.string() else null }
        response?.let(QrcConverter::extractEncrypted)
            ?.let { QrcConverter.decryptedToYrc(QrcDecrypter.decrypt(it)) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w(TAG, "QRC fetch failed: ${e.message}")
        null
    }
}
