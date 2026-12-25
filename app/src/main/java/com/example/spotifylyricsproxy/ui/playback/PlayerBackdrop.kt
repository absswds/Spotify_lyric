package com.example.spotifylyricsproxy.ui.playback

import android.graphics.Bitmap
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.cos
import kotlin.math.sin

// ---------------------------------------------------------------------------
// Background: mesh gradient sampled from the cover (no blurred image)
// ---------------------------------------------------------------------------

private const val MESH_GRID = 5
private const val MESH_SRC = 24
private const val MESH_W = 64
private const val MESH_H = 40

private fun meshSourceBitmap(bitmap: Bitmap, size: Int): Bitmap? {
    if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
    var softCopy: Bitmap? = null
    return try {
        val soft = if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { softCopy = it } ?: return null
        } else bitmap
        Bitmap.createScaledBitmap(soft, size, size, true)
    } catch (_: Exception) {
        null
    } finally {
        softCopy?.recycle()
    }
}

private class MeshPoint(val u: Float, val v: Float, val phase: Float, val speed: Float, val radius: Float)

/** Cover shrunk to MESH_SRC², read once per bitmap. Hardware bitmaps are copied first. */
private fun meshSourcePixels(bitmap: Bitmap): IntArray? {
    val small = meshSourceBitmap(bitmap, MESH_SRC) ?: return null
    return try {
        IntArray(MESH_SRC * MESH_SRC).also { small.getPixels(it, 0, MESH_SRC, 0, 0, MESH_SRC, MESH_SRC) }
    } catch (_: Exception) {
        null
    } finally {
        if (small !== bitmap) small.recycle()
    }
}

/** Bilinear read from the shrunk cover, then boosted saturation and darkened so white lyrics stay legible. */
private fun meshSample(src: IntArray, u: Float, v: Float, out: FloatArray) {
    val x = (u * (MESH_SRC - 1)).coerceIn(0f, MESH_SRC - 1.001f)
    val y = (v * (MESH_SRC - 1)).coerceIn(0f, MESH_SRC - 1.001f)
    val x0 = x.toInt(); val y0 = y.toInt(); val fx = x - x0; val fy = y - y0
    val a = src[y0 * MESH_SRC + x0]; val b = src[y0 * MESH_SRC + x0 + 1]
    val c = src[(y0 + 1) * MESH_SRC + x0]; val d = src[(y0 + 1) * MESH_SRC + x0 + 1]
    for (ch in 0..2) {
        val shift = 16 - ch * 8
        val va = (a shr shift and 0xFF).toFloat(); val vb = (b shr shift and 0xFF).toFloat()
        val vc = (c shr shift and 0xFF).toFloat(); val vd = (d shr shift and 0xFF).toFloat()
        out[ch] = (va * (1 - fx) + vb * fx) * (1 - fy) + (vc * (1 - fx) + vd * fx) * fy
    }
    val mean = (out[0] + out[1] + out[2]) / 3f
    for (ch in 0..2) out[ch] = ((mean + (out[ch] - mean) * 1.35f) * 0.72f).coerceIn(0f, 255f)
}

private fun renderMesh(src: IntArray, points: List<MeshPoint>, time: Float, grid: Array<FloatArray>, pixels: IntArray) {
    points.forEachIndexed { i, p ->
        meshSample(
            src,
            0.5f + (p.u - 0.5f) * 0.8f + sin(time * p.speed + p.phase) * p.radius,
            0.5f + (p.v - 0.5f) * 0.8f + cos(time * p.speed * 0.9f + p.phase * 1.3f) * p.radius,
            grid[i]
        )
    }
    fun smooth(t: Float) = t * t * (3 - 2 * t)
    for (y in 0 until MESH_H) {
        val gy = y.toFloat() / (MESH_H - 1) * (MESH_GRID - 1)
        val j = gy.toInt().coerceAtMost(MESH_GRID - 2); val ty = smooth(gy - j)
        for (x in 0 until MESH_W) {
            val gx = x.toFloat() / (MESH_W - 1) * (MESH_GRID - 1)
            val i = gx.toInt().coerceAtMost(MESH_GRID - 2); val tx = smooth(gx - i)
            val a = grid[j * MESH_GRID + i]; val b = grid[j * MESH_GRID + i + 1]
            val c = grid[(j + 1) * MESH_GRID + i]; val d = grid[(j + 1) * MESH_GRID + i + 1]
            var argb = 0xFF shl 24
            for (ch in 0..2) {
                val v = (a[ch] * (1 - tx) + b[ch] * tx) * (1 - ty) + (c[ch] * (1 - tx) + d[ch] * tx) * ty
                argb = argb or (v.toInt().coerceIn(0, 255) shl (16 - ch * 8))
            }
            pixels[y * MESH_W + x] = argb
        }
    }
}

/**
 * Apple-Music-style flowing background: a 5×5 grid of colour points wanders across the cover,
 * each picking up the colour beneath it; the grid is interpolated smoothly and scaled up.
 * Runs at ~30 fps while [animate] is true and freezes in place otherwise.
 */
@Composable
internal fun MeshGradientBackground(
    albumArt: Bitmap?,
    palette: AlbumPalette,
    animate: Boolean,
    modifier: Modifier = Modifier
) {
    val source = remember(albumArt) { albumArt?.let(::meshSourcePixels) }
    val target = remember { Bitmap.createBitmap(MESH_W, MESH_H, Bitmap.Config.ARGB_8888) }
    DisposableEffect(target) {
        onDispose { target.recycle() }
    }
    val image = remember(target) { target.asImageBitmap() }
    val pixels = remember { IntArray(MESH_W * MESH_H) }
    val grid = remember { Array(MESH_GRID * MESH_GRID) { FloatArray(3) } }
    val points = remember {
        val rnd = java.util.Random(7)
        List(MESH_GRID * MESH_GRID) { k ->
            MeshPoint(
                u = (k % MESH_GRID) / (MESH_GRID - 1f),
                v = (k / MESH_GRID) / (MESH_GRID - 1f),
                phase = rnd.nextFloat() * 6.28f,
                speed = 0.06f + rnd.nextFloat() * 0.08f,
                radius = 0.18f + rnd.nextFloat() * 0.14f
            )
        }
    }
    var time by remember { mutableFloatStateOf(0f) }
    var lastRenderedTime by remember { mutableFloatStateOf(-1f) }
    var lastRenderedSrc by remember { mutableStateOf<IntArray?>(null) }
    LaunchedEffect(animate, source) {
        if (!animate || source == null) return@LaunchedEffect
        var last = 0L
        var pending = 0f
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) pending += (now - last) / 1_000_000_000f
                last = now
            }
            if (pending >= 1f / 30f) {
                time += pending
                pending = 0f
            }
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val src = source
        if (src == null) {
            drawRect(Brush.verticalGradient(listOf(palette.mid, palette.deep)))
            return@Canvas
        }
        if (src !== lastRenderedSrc || time != lastRenderedTime) {
            renderMesh(src, points, time, grid, pixels)
            target.setPixels(pixels, 0, MESH_W, 0, 0, MESH_W, MESH_H)
            lastRenderedSrc = src
            lastRenderedTime = time
        }
        drawImage(
            image = image,
            srcSize = IntSize(MESH_W, MESH_H),
            dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1),
            filterQuality = FilterQuality.High
        )
    }
}

/**
 * Full-screen ambient layer behind the portrait art stage: the flowing mesh plus a
 * veil that deepens toward the bottom so lyrics always sit on a calm field.
 */
@Composable
internal fun AmbientAlbumBackdrop(
    albumArt: Bitmap?,
    palette: AlbumPalette,
    animate: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        MeshGradientBackground(albumArt = albumArt, palette = palette, animate = animate)
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.00f to Color.Transparent,
                        0.40f to Color.Black.copy(alpha = 0.06f),
                        0.75f to Color.Black.copy(alpha = 0.22f),
                        1.00f to Color.Black.copy(alpha = 0.36f)
                    )
                )
            )
        )
    }
}
