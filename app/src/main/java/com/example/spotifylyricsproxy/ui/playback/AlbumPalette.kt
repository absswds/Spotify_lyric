package com.example.spotifylyricsproxy.ui.playback

import android.graphics.Bitmap
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color

internal data class AlbumPalette(
    val deep: Color,
    val mid: Color,
    val accent: Color
)

private val paletteCache = androidx.collection.LruCache<Int, AlbumPalette>(20)

internal fun albumPalette(bitmap: Bitmap?): AlbumPalette {
    val defaultPalette = AlbumPalette(
        deep = Color(0xFF111827),
        mid = Color(0xFF243B55),
        accent = Color(0xFF6D7DFF)
    )
    if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
        return defaultPalette
    }
    val key = System.identityHashCode(bitmap)
    paletteCache.get(key)?.let { return it }

    var softCopy: Bitmap? = null
    val readable = try {
        if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { softCopy = it } ?: return defaultPalette
        } else bitmap
    } catch (_: Exception) {
        return defaultPalette
    }

    return try {
        val stepX = (readable.width / 18).coerceAtLeast(1)
        val stepY = (readable.height / 18).coerceAtLeast(1)
        var r = 0L
        var g = 0L
        var b = 0L
        var count = 0L

        var y = 0
        while (y < readable.height) {
            var x = 0
            while (x < readable.width) {
                val pixel = readable.getPixel(x, y)
                r += android.graphics.Color.red(pixel)
                g += android.graphics.Color.green(pixel)
                b += android.graphics.Color.blue(pixel)
                count++
                x += stepX
            }
            y += stepY
        }

        if (count == 0L) return defaultPalette
        val avgR = (r / count).toInt()
        val avgG = (g / count).toInt()
        val avgB = (b / count).toInt()
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV(avgR, avgG, avgB, hsv)
        hsv[1] = hsv[1].coerceAtLeast(0.35f)
        hsv[2] = hsv[2].coerceIn(0.65f, 0.92f)
        val vibrantAccent = Color(android.graphics.Color.HSVToColor(hsv))
        val result = AlbumPalette(
            deep = Color(avgR / 255f * 0.52f, avgG / 255f * 0.52f, avgB / 255f * 0.52f),
            mid = Color(avgR / 255f * 0.72f, avgG / 255f * 0.72f, avgB / 255f * 0.72f),
            accent = vibrantAccent
        )
        paletteCache.put(key, result)
        result
    } catch (_: Exception) {
        defaultPalette
    } finally {
        softCopy?.recycle()
    }
}
