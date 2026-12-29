package com.aurora.launcher

import android.content.Context
import android.net.Uri

object WallpaperManagerHelper {
    private const val PREFS = "aurora_wallpaper_prefs"
    private const val KEY_MODE = "wallpaper_mode"
    private const val KEY_URI = "wallpaper_uri"
    private const val KEY_STATIC_URI = "static_wallpaper_uri"

    const val MODE_VIDEO = "video"
    const val MODE_ANIMATED = "animated"
    const val MODE_STATIC = "static"

    fun mode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, MODE_VIDEO) ?: MODE_VIDEO

    fun setMode(context: Context, mode: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, mode)
            .apply()
    }

    fun saveStaticWallpaper(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, MODE_STATIC)
            .putString(KEY_STATIC_URI, uri.toString())
            .apply()
    }

    fun saveLiveWallpaper(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, MODE_VIDEO)
            .putString(KEY_URI, uri.toString())
            .apply()
    }

    fun staticWallpaperUri(context: Context): Uri? {
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_STATIC_URI, null) ?: return null
        return Uri.parse(value)
    }

    fun savedVideoUri(context: Context): Uri? {
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_URI, null) ?: return null
        return Uri.parse(value)
    }
}
