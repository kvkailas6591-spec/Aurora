package com.aurora.launcher

import android.content.Context

data class PictureAdjustments(
    val brightness: Float = 1f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val sharpness: Float = 0f,
    val blur: Float = 0f
)

object PictureSettingsStore {
    private const val PREFS = "aurora_picture_settings"
    private const val KEY_PRESET = "picture_preset"
    private const val KEY_BRIGHTNESS = "brightness"
    private const val KEY_CONTRAST = "contrast"
    private const val KEY_SATURATION = "saturation"
    private const val KEY_SHARPNESS = "sharpness"
    private const val KEY_BLUR = "blur"

    val presets = listOf("Original", "Vivid 4K", "Deep Contrast", "Cinema")

    fun load(context: Context): PictureAdjustments {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return PictureAdjustments(
            preferences.getFloat(KEY_BRIGHTNESS, 1f),
            preferences.getFloat(KEY_CONTRAST, 1f),
            preferences.getFloat(KEY_SATURATION, 1f),
            preferences.getFloat(KEY_SHARPNESS, 0f),
            preferences.getFloat(KEY_BLUR, 0f)
        )
    }

    fun save(context: Context, key: String, value: Float) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(key, value)
            .apply()
    }

    fun applyPreset(context: Context, preset: String): PictureAdjustments {
        val adjustments = adjustmentsForPreset(preset)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PRESET, preset)
            .putFloat(KEY_BRIGHTNESS, adjustments.brightness)
            .putFloat(KEY_CONTRAST, adjustments.contrast)
            .putFloat(KEY_SATURATION, adjustments.saturation)
            .putFloat(KEY_SHARPNESS, adjustments.sharpness)
            .putFloat(KEY_BLUR, adjustments.blur)
            .apply()
        return adjustments
    }

    fun adjustmentsForPreset(preset: String): PictureAdjustments =
        when (preset) {
            "Vivid 4K" -> PictureAdjustments(1.03f, 1.12f, 1.24f, 0.42f, 0f)
            "Deep Contrast" -> PictureAdjustments(1f, 1.28f, 1.08f, 0.25f, 0f)
            "Cinema" -> PictureAdjustments(0.98f, 0.96f, 0.91f, 0.08f, 0.08f)
            else -> PictureAdjustments()
        }

    fun preset(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PRESET, "Original") ?: "Original"

    fun preferenceKey(label: String): String = when (label) {
        "Brightness" -> KEY_BRIGHTNESS
        "Contrast" -> KEY_CONTRAST
        "Saturation" -> KEY_SATURATION
        "Sharpness" -> KEY_SHARPNESS
        else -> KEY_BLUR
    }
}
