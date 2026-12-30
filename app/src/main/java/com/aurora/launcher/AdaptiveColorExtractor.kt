package com.aurora.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

object AdaptiveColorExtractor {
    private const val TAG = "AuroraAccent"
    private const val PREFS = "aurora_wallpaper_accent"
    private const val KEY_COLOR = "active_color"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val requestVersion = AtomicLong()

    fun currentColor(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_COLOR, Color.rgb(72, 198, 255))

    fun extract(context: Context, uri: Uri, onColor: (Int) -> Unit) {
        val appContext = context.applicationContext
        val version = requestVersion.incrementAndGet()
        scope.launch {
            val color = withContext(Dispatchers.IO) {
                val retriever = MediaMetadataRetriever()
                var frame: Bitmap? = null
                try {
                    retriever.setDataSource(appContext, uri)
                    frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    frame?.let(::dominantColor)
                } catch (exception: Exception) {
                    Log.w(TAG, "Unable to extract wallpaper accent", exception)
                    null
                } finally {
                    frame?.recycle()
                    try {
                        retriever.release()
                    } catch (exception: RuntimeException) {
                        Log.w(TAG, "Unable to release wallpaper metadata retriever", exception)
                    }
                }
            } ?: return@launch
            if (version != requestVersion.get()) return@launch
            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_COLOR, color)
                .apply()
            onColor(color)
        }
    }

    private fun dominantColor(bitmap: Bitmap): Int {
        val sample = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        val histogram = HashMap<Int, Int>()
        val accentHistogram = HashMap<Int, Int>()
        for (y in 0 until sample.height) {
            for (x in 0 until sample.width) {
                val pixel = sample.getPixel(x, y)
                val red = Color.red(pixel) shr 4
                val green = Color.green(pixel) shr 4
                val blue = Color.blue(pixel) shr 4
                val key = (red shl 8) or (green shl 4) or blue
                histogram[key] = (histogram[key] ?: 0) + 1
                val saturation = (maxOf(red, green, blue) - minOf(red, green, blue)) / 15f
                if (Color.valueOf(pixel).alpha() > 0.5f && saturation > 0.22f &&
                    maxOf(red, green, blue) > 4
                ) {
                    accentHistogram[key] = (accentHistogram[key] ?: 0) + 1
                }
            }
        }
        if (sample !== bitmap) sample.recycle()
        val key = (accentHistogram.takeIf { it.isNotEmpty() } ?: histogram)
            .maxByOrNull { it.value }?.key ?: return Color.CYAN
        return Color.rgb(
            (((key shr 8) and 15) shl 4) + 8,
            (((key shr 4) and 15) shl 4) + 8,
            ((key and 15) shl 4) + 8
        )
    }
}
