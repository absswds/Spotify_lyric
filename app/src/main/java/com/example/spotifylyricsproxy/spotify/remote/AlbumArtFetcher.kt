package com.example.spotifylyricsproxy.spotify.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.spotifylyricsproxy.spotify.auth.SpotifyAuth
import com.example.spotifylyricsproxy.spotify.auth.authorizedBody
import com.example.spotifylyricsproxy.spotify.webapi.SpotifyWebApiClient
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.types.Image
import com.spotify.protocol.types.ImageUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import kotlin.coroutines.resume

/** Gets a track's cover: from the disk cache, else from the best source that has it. */
class AlbumArtFetcher(
    private val cache: AlbumArtCache,
    private val remote: () -> SpotifyAppRemote?,
    private val dimension: Image.Dimension = Image.Dimension.LARGE
) {
    private companion object {
        const val TAG = "AlbumArtFetcher"
        const val ART_TIMEOUT_MS = 8_000L
    }

    suspend fun cached(trackId: String): Bitmap? = withContext(Dispatchers.IO) { cache.get(trackId) }

    suspend fun load(trackId: String, imageUri: ImageUri?, directImageUrl: String? = null): Bitmap? =
        cached(trackId) ?: store(
            trackId,
            directImageUrl?.let { download(it) }
                ?: fromWebApi(trackId)
                ?: fromImageCdn(imageUri)
                ?: fromAppRemote(imageUri)
        )

    /** The cached cover or the Web API's high-resolution one. */
    suspend fun loadHighRes(trackId: String): Bitmap? = cached(trackId) ?: store(trackId, fromWebApi(trackId))

    private suspend fun store(trackId: String, bitmap: Bitmap?): Bitmap? =
        bitmap?.let { withContext(Dispatchers.IO) { cache.put(trackId, it) } }

    private suspend fun download(imageUrl: String): Bitmap? {
        if (imageUrl.isBlank()) return null
        return runCatching {
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(imageUrl).build()
                SpotifyWebApiClient.httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "download: HTTP ${response.code}")
                        return@withContext null
                    }
                    response.body?.byteStream()?.use(BitmapFactory::decodeStream)
                }
            }
        }.onFailure {
            Log.w(TAG, "Unable to download album art", it)
        }.getOrNull()
    }

    private suspend fun fromImageCdn(imageUri: ImageUri?): Bitmap? {
        val raw = imageUri?.raw?.takeIf { it.isNotBlank() } ?: return null
        val hash = raw.substringAfterLast(":")
        if (hash.isBlank() || hash == raw) return null
        return download("https://i.scdn.co/image/$hash")
    }

    private suspend fun fromWebApi(trackId: String): Bitmap? {
        if (trackId.isBlank()) return null

        val imageUrl = runCatching {
            withContext(Dispatchers.IO) {
                SpotifyAuth.session.authorizedBody { SpotifyWebApiClient.api.getTrack(it, trackId) }
            }?.album?.images
                ?.filter { it.url.isNotBlank() }
                ?.maxByOrNull { it.width ?: 0 }
                ?.url
        }.onFailure {
            Log.w(TAG, "Unable to query Spotify Web API album art", it)
        }.getOrNull() ?: return null

        return download(imageUrl)
    }

    private suspend fun fromAppRemote(imageUri: ImageUri?): Bitmap? {
        if (imageUri == null) return null
        return withTimeoutOrNull(ART_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val call = remote()?.imagesApi?.getImage(imageUri, dimension)
                if (call == null) {
                    if (continuation.isActive) continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                continuation.invokeOnCancellation { runCatching { call.cancel() } }
                call.setResultCallback { bitmap ->
                    if (continuation.isActive) continuation.resume(bitmap)
                }.setErrorCallback { error ->
                    Log.w(TAG, "Unable to fetch App Remote album art", error)
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }
}
