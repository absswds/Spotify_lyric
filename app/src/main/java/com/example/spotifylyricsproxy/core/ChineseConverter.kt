package com.example.spotifylyricsproxy.core

import android.os.Build

/**
 * Thread-safe Simplified <-> Traditional Chinese converter backed by Android's ICU Transliterator
 * (API 29+). Safely returns input unchanged on API < 29 or pure JVM unit tests.
 */
object ChineseConverter {

    @Volatile
    internal var jvmOverride: ((text: String, toTraditional: Boolean) -> String)? = null

    private val lock = Any()

    private val toTraditional: android.icu.text.Transliterator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { android.icu.text.Transliterator.getInstance("Simplified-Traditional") }.getOrNull()
        } else null
    }

    private val toSimplified: android.icu.text.Transliterator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { android.icu.text.Transliterator.getInstance("Traditional-Simplified") }.getOrNull()
        } else null
    }

    fun toTraditional(text: String): String {
        if (text.isEmpty()) return text
        jvmOverride?.let { return it(text, true) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return text
        return synchronized(lock) {
            try {
                toTraditional?.transliterate(text) ?: text
            } catch (_: Throwable) {
                text
            }
        }
    }

    fun toSimplified(text: String): String {
        if (text.isEmpty()) return text
        jvmOverride?.let { return it(text, false) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return text
        return synchronized(lock) {
            try {
                toSimplified?.transliterate(text) ?: text
            } catch (_: Throwable) {
                text
            }
        }
    }
}
