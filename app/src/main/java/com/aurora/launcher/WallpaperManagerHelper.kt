package com.aurora.launcher

import android.content.Context
import android.net.Uri

object WallpaperManagerHelper {
    private const val PREFS = "aurora_wallpaper_prefs"
    private const val KEY_MODE = "wallpaper_mode"
    private const val KEY_URI = "wallpaper_uri"
    private const val KEY_STATIC_URI = "static_wallpaper_uri"
    private const val KEY_LOCAL_INDEX = "local_wallpaper_index"

    const val MODE_VIDEO = "video"
    const val MODE_ANIMATED = "animated"
    const val MODE_STATIC = "static"

    fun mode(context: Context, profileId: String): String {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val legacyValue = if (profileId == "kailash") preferences.getString(KEY_MODE, null) else null
        return preferences.getString(key(KEY_MODE, profileId), legacyValue) ?: MODE_VIDEO
    }

    fun setMode(context: Context, mode: String, profileId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key(KEY_MODE, profileId), mode)
            .apply()
    }

    fun saveStaticWallpaper(context: Context, uri: Uri, profileId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key(KEY_MODE, profileId), MODE_STATIC)
            .putString(key(KEY_STATIC_URI, profileId), uri.toString())
            .apply()
    }

    fun saveLiveWallpaper(context: Context, uri: Uri, profileId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key(KEY_MODE, profileId), MODE_VIDEO)
            .putString(key(KEY_URI, profileId), uri.toString())
            .remove(key(KEY_LOCAL_INDEX, profileId))
            .apply()
    }

    fun saveLocalWallpaper(context: Context, uri: Uri, index: Int, profileId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key(KEY_MODE, profileId), MODE_VIDEO)
            .putString(key(KEY_URI, profileId), uri.toString())
            .putInt(key(KEY_LOCAL_INDEX, profileId), index)
            .apply()
    }

    fun localWallpaperIndex(context: Context, profileId: String): Int? {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = key(KEY_LOCAL_INDEX, profileId)
        return if (preferences.contains(key)) preferences.getInt(key, 0).takeIf { it in 1..3 } else null
    }

    fun staticWallpaperUri(context: Context, profileId: String): Uri? {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val legacyValue = if (profileId == "kailash") preferences.getString(KEY_STATIC_URI, null) else null
        val value = preferences.getString(key(KEY_STATIC_URI, profileId), legacyValue) ?: return null
        return Uri.parse(value)
    }

    fun savedVideoUri(context: Context, profileId: String): Uri? {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val legacyValue = if (profileId == "kailash") preferences.getString(KEY_URI, null) else null
        val value = preferences.getString(key(KEY_URI, profileId), legacyValue) ?: return null
        return Uri.parse(value)
    }

    private fun key(base: String, profileId: String): String = "${base}_$profileId"
}
