package com.example.spotifylyricsproxy.ui.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring

/**
 * Material 3 Expressive spring physics tokens:
 * - Spatial springs animate position, scale, size, and corner morphs (can overshoot).
 * - Effects springs animate opacity, color, and elevation (critically damped, no overshoot).
 */
object AppMotion {
    fun <T> spatialFast(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 800f)
    fun <T> spatialDefault(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 380f)
    fun <T> spatialExpressive(): SpringSpec<T> = spring(dampingRatio = 0.65f, stiffness = 350f)

    fun <T> effectsFast(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 800f)
    fun <T> effectsDefault(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 380f)
}
