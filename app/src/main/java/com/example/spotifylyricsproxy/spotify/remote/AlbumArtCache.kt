package com.example.spotifylyricsproxy.spotify.remote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.security.MessageDigest

/**
 * Two-tier album-art cache: an in-memory LRU keyed by trackId, backed by a
 * file cache in the app's cache directory. Avoids re-downloading artwork on
 * every track change and works offline once cached.
 *
 * File layout: <cacheDir>/album_art/<sha1(trackId)>.jpg (with legacy .png read fallback)
 */
class AlbumArtCache private constructor(context: Context) {

    private val cacheDir: File = File(context.cacheDir, "album_art").apply {
        if (!exists()) mkdirs()
    }
    private val fileLock = Any()

    // Reuse decoded bitmaps across track visits — keep up to ~12MB in memory.
    private val memory: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            if (value.isRecycled) 0 else value.byteCount
    }

    fun get(trackId: String): Bitmap? {
        if (trackId.isBlank()) return null
        memory[trackId]?.takeIf { !it.isRecycled }?.let { return it }
        val file = existingFileFor(trackId) ?: return null
        return synchronized(fileLock) {
            runCatching {
                decodeBounded(file.absolutePath)
                    ?.toSquare()
                    ?.downscaleIfNeeded()
                    ?.also { memory.put(trackId, it) }
            }.getOrNull()
        }
    }

    /** Stores the artwork and returns the (square, bounded) bitmap to show. */
    fun put(trackId: String, source: Bitmap): Bitmap {
        val bitmap = source.toSquare().downscaleIfNeeded()
        if (trackId.isBlank() || bitmap.isRecycled) return bitmap
        memory.put(trackId, bitmap)
        synchronized(fileLock) {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            val file = fileFor(trackId, "jpg")
            val tmp = File(cacheDir, "${file.name}.tmp")
            runCatching {
                tmp.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                if (file.exists()) file.delete()
                if (!tmp.renameTo(file)) tmp.delete()
                trimDiskCacheLocked()
            }.onFailure {
                tmp.delete()
            }
        }
        return bitmap
    }

    fun clear() {
        memory.evictAll()
        synchronized(fileLock) {
            cacheDir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun decodeBounded(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        if (maxSide <= 0) return null
        var sample = 1
        while (maxSide / (sample * 2) >= MAX_ART_PX) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(path, opts)
    }

    /** Some releases ship landscape/odd-sized art; cover slots everywhere expect a square. */
    private fun Bitmap.toSquare(): Bitmap {
        if (isRecycled || width <= 0 || height <= 0) return this
        val side = minOf(width, height)
        if (maxOf(width, height) - side <= side / 50) return this
        return Bitmap.createBitmap(this, (width - side) / 2, (height - side) / 2, side, side)
    }

    private fun Bitmap.downscaleIfNeeded(): Bitmap {
        if (isRecycled || width <= 0 || height <= 0) return this
        val maxDim = maxOf(width, height)
        if (maxDim <= MAX_ART_PX) return this
        val scale = MAX_ART_PX.toFloat() / maxDim
        val w = (width * scale).toInt().coerceAtLeast(1)
        val h = (height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(this, w, h, true)
    }

    private fun trimDiskCacheLocked() {
        val files = cacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        if (files.size <= MAX_DISK_FILES) return
        val sorted = files.sortedBy { it.lastModified() }
        val toDelete = sorted.size - MAX_DISK_FILES
        for (i in 0 until toDelete) {
            sorted[i].delete()
        }
    }

    private fun existingFileFor(trackId: String): File? {
        val jpg = fileFor(trackId, "jpg")
        if (jpg.exists()) return jpg
        val png = fileFor(trackId, "png")
        if (png.exists()) return png
        return null
    }

    private fun fileFor(trackId: String, ext: String): File {
        val sha = MessageDigest.getInstance("SHA-1")
            .digest(trackId.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(cacheDir, "$sha.$ext")
    }

    companion object {
        private const val MAX_ART_PX = 1024
        private const val MAX_DISK_FILES = 150

        @Volatile private var INSTANCE: AlbumArtCache? = null
        fun getInstance(context: Context): AlbumArtCache =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: AlbumArtCache(context.applicationContext).also { INSTANCE = it }
            }
    }
}
