package com.example.spotifylyricsproxy.ui.playback

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object LyricDisplayPreferences {

    private const val PREFS_NAME = "lyric_display"
    private const val KEY_DIM = "dim_level"
    private const val KEY_ALIGN = "alignment"
    private const val KEY_BLUR = "blur_enabled"
    private const val KEY_WORD_BY_WORD = "word_by_word"
    private const val KEY_FONT_SIZE_CURRENT = "font_size_current"
    private const val KEY_MOBILE_STRATEGY = "mobile_data_strategy"
    private const val KEY_CHINESE_FORM = "chinese_form"
    private const val KEY_CHINESE_MODE = "chinese_convert_mode"
    private const val KEY_COVER_SIZE_LEGACY = "cover_size"
    private const val KEY_COVER_SCALE = "cover_scale"
    private const val KEY_LINE_SPACING = "line_spacing"
    private const val KEY_SHOW_NEXT_UP = "show_next_up"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _dimLevel = mutableStateOf("medium")
    private val _alignment = mutableStateOf("center")
    private val _blurEnabled = mutableStateOf(true)
    private val _wordByWord = mutableStateOf(true)
    // Font sizes: stored as Float (sp), with min 12sp, max 36sp
    private val _fontSizeCurrent = mutableFloatStateOf(20f)
    private val _mobileDataStrategy = mutableStateOf("ask")  // "ask" | "allow" | "deny"
    private val _chineseForm = mutableStateOf("original")  // "original" | "simplified" | "traditional"

    val dimLevel: State<String> = _dimLevel
    val alignment: State<String> = _alignment
    val blurEnabled: State<Boolean> = _blurEnabled

    /** Word-by-word highlight for lyrics that carry real word timing. */
    val wordByWord: State<Boolean> = _wordByWord
    val fontSizeCurrent: State<Float> = _fontSizeCurrent
    val mobileDataStrategy: State<String> = _mobileDataStrategy
    val chineseForm: State<String> = _chineseForm

    /**
     * Album cover size slider in [0f, 1f]: each layout maps 0 to its smallest cover,
     * 0.5 to its default and 1 to the largest that still leaves room for the rest.
     */
    private val _coverScale = mutableFloatStateOf(0.5f)
    val coverScale: State<Float> = _coverScale

    /** Extra gap between lyric lines in dp, [0f, 30f]. */
    private val _lineSpacing = mutableFloatStateOf(10f)
    val lineSpacing: State<Float> = _lineSpacing

    /**
     * How Chinese lyrics meet a Chinese translation target: "replace" converts the
     * lyrics themselves to the target script, "below" keeps them and shows the
     * converted text as the translation line.
     */
    private val _chineseConvertMode = mutableStateOf("replace")
    val chineseConvertMode: State<String> = _chineseConvertMode


    /** The "Next: title · artist" line on the player. */
    private val _showNextUp = mutableStateOf(true)
    val showNextUp: State<Boolean> = _showNextUp

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _dimLevel.value = p.getString(KEY_DIM, "medium") ?: "medium"
            _alignment.value = p.getString(KEY_ALIGN, "center") ?: "center"
            _blurEnabled.value = p.getBoolean(KEY_BLUR, true)
            _wordByWord.value = p.getBoolean(KEY_WORD_BY_WORD, true)
            _fontSizeCurrent.value = p.getFloat(KEY_FONT_SIZE_CURRENT, 20f)
            _mobileDataStrategy.value = p.getString(KEY_MOBILE_STRATEGY, "ask") ?: "ask"
            _chineseForm.value = p.getString(KEY_CHINESE_FORM, "original") ?: "original"
            _chineseConvertMode.value = p.getString(KEY_CHINESE_MODE, "replace") ?: "replace"
            // Older versions stored three steps; keep roughly the size people picked.
            val legacyCover = when (p.getString(KEY_COVER_SIZE_LEGACY, null)) {
                "small" -> 0.15f
                "large" -> 0.85f
                else -> 0.5f
            }
            _coverScale.value = p.getFloat(KEY_COVER_SCALE, legacyCover).coerceIn(0f, 1f)
            _lineSpacing.value = p.getFloat(KEY_LINE_SPACING, 10f)
            _showNextUp.value = p.getBoolean(KEY_SHOW_NEXT_UP, true)
            prefs = p
        }
    }

    fun setDimLevel(value: String) {
        if (value !in listOf("low", "medium", "high")) return
        prefs?.edit()?.putString(KEY_DIM, value)?.apply()
        _dimLevel.value = value
    }

    fun setCoverScale(value: Float, persist: Boolean = true) {
        val clamped = value.coerceIn(0f, 1f)
        if (persist) prefs?.edit()?.putFloat(KEY_COVER_SCALE, clamped)?.apply()
        _coverScale.value = clamped
    }

    fun setLineSpacing(valueDp: Float, persist: Boolean = true) {
        val clamped = valueDp.coerceIn(0f, 30f)
        if (persist) prefs?.edit()?.putFloat(KEY_LINE_SPACING, clamped)?.apply()
        _lineSpacing.value = clamped
    }

    fun setShowNextUp(value: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SHOW_NEXT_UP, value)?.apply()
        _showNextUp.value = value
    }

    fun setAlignment(value: String) {
        if (value !in listOf("center", "start")) return
        prefs?.edit()?.putString(KEY_ALIGN, value)?.apply()
        _alignment.value = value
    }

    fun setWordByWord(value: Boolean) {
        prefs?.edit()?.putBoolean(KEY_WORD_BY_WORD, value)?.apply()
        _wordByWord.value = value
    }

    fun setBlurEnabled(value: Boolean) {
        prefs?.edit()?.putBoolean(KEY_BLUR, value)?.apply()
        _blurEnabled.value = value
    }

    /** Set current-line font size in sp, clamped to [12f, 36f]. */
    fun setFontSizeCurrent(valueSp: Float, persist: Boolean = true) {
        val clamped = valueSp.coerceIn(12f, 36f)
        if (persist) prefs?.edit()?.putFloat(KEY_FONT_SIZE_CURRENT, clamped)?.apply()
        _fontSizeCurrent.value = clamped
    }

    /** Set other-line font size in sp, clamped to [12f, 36f]. */
    /** Mobile data choice that persists for the current day: "allow" or "deny". */
    private const val KEY_MOBILE_TODAY_CHOICE = "mobile_today_choice"
    private const val KEY_MOBILE_TODAY_DATE = "mobile_today_date"

    /** Get today's stored mobile data decision, or null if not set today. */
    fun getTodayMobileDataChoice(): String? {
        val date = prefs?.getString(KEY_MOBILE_TODAY_DATE, null) ?: return null
        if (date != java.time.LocalDate.now().toString()) {
            prefs?.edit()?.remove(KEY_MOBILE_TODAY_CHOICE)?.remove(KEY_MOBILE_TODAY_DATE)?.apply()
            return null
        }
        val choice = prefs?.getString(KEY_MOBILE_TODAY_CHOICE, null)
        return if (choice in listOf("allow", "deny")) choice else null
    }

    /** Store today's mobile data decision. */
    fun setTodayMobileDataChoice(value: String) {
        if (value !in listOf("allow", "deny")) return
        prefs?.edit()
            ?.putString(KEY_MOBILE_TODAY_CHOICE, value)
            ?.putString(KEY_MOBILE_TODAY_DATE, java.time.LocalDate.now().toString())
            ?.apply()
    }

    /**
     * Decision used when a metered network is detected: today's one-off answer wins,
     * otherwise the standing strategy from Settings ("allow" / "deny"); null means ask.
     */
    fun effectiveMobileDataChoice(): String? =
        getTodayMobileDataChoice() ?: _mobileDataStrategy.value.takeIf { it == "allow" || it == "deny" }

    /** Strategy for mobile data: "ask" (default) | "allow" | "deny" */
    fun setMobileDataStrategy(value: String) {
        if (value !in listOf("ask", "allow", "deny")) return
        prefs?.edit()?.putString(KEY_MOBILE_STRATEGY, value)?.apply()
        _mobileDataStrategy.value = value
    }

    fun setChineseConvertMode(value: String) {
        if (value !in listOf("replace", "below")) return
        prefs?.edit()?.putString(KEY_CHINESE_MODE, value)?.apply()
        _chineseConvertMode.value = value
    }

    /** Set Chinese form: "original", "simplified" or "traditional". */
    fun setChineseForm(value: String) {
        if (value !in listOf("original", "simplified", "traditional")) return
        prefs?.edit()?.putString(KEY_CHINESE_FORM, value)?.apply()
        _chineseForm.value = value
    }

    @Composable
    fun resolvedConfig(): LyricDisplayConfig {
        val dim = _dimLevel.value
        val align = _alignment.value
        val (pastAlpha, futureAlpha) = when (dim) {
            "low" -> 0.75f to 0.60f
            "high" -> 0.20f to 0.08f
            else -> 0.48f to 0.30f
        }
        return LyricDisplayConfig(
            currentLineSp = _fontSizeCurrent.value.sp,
            // Every line uses one size (Lyricify / Apple Music); the current one is bold.
            otherLineSp = _fontSizeCurrent.value.sp,
            currentLineWeight = FontWeight.ExtraBold,
            pastLineAlpha = pastAlpha,
            futureLineAlpha = futureAlpha,
            textAlign = if (align == "start") TextAlign.Start else TextAlign.Center,
            blurEnabled = _blurEnabled.value,
            chineseForm = _chineseForm.value,
            lineSpacing = _lineSpacing.value.dp
        )
    }
}


data class LyricDisplayConfig(
    val currentLineSp: TextUnit,
    val otherLineSp: TextUnit,
    val currentLineWeight: FontWeight,
    val pastLineAlpha: Float,
    val futureLineAlpha: Float,
    val textAlign: TextAlign,
    val blurEnabled: Boolean = true,
    val chineseForm: String = "original",
    val lineSpacing: Dp = 10.dp
)
