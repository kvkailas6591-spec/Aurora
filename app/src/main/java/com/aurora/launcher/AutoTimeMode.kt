package com.aurora.launcher

import android.content.Context
import java.util.Calendar

object AutoTimeMode {
    private const val PREFS = "aurora_tv_preferences"
    private const val KEY_ENABLED = "auto_time_mode"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun currentMood(hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): Pair<String, String> =
        when (hour) {
            in 5..11 -> "Nature" to "Vivid 4K"
            in 12..17 -> "F1" to "Original"
            in 18..21 -> "Night City" to "Cinema"
            else -> "Anime" to "Deep Contrast"
        }
}
