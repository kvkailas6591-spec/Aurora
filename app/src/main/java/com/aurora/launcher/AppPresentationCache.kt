package com.aurora.launcher

import android.content.Context
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.LruCache

data class AppPresentation(val label: String, val icon: Bitmap)

class AppPresentationCache {
    private val cache = object : LruCache<String, AppPresentation>(cacheLimit()) {
        override fun sizeOf(key: String, value: AppPresentation): Int =
            value.icon.allocationByteCount.coerceAtLeast(1)
    }

    fun get(packageName: String): AppPresentation? = cache.get(packageName)

    fun label(context: Context, info: ResolveInfo): String {
        val packageName = info.activityInfo.packageName
        return cache.get(packageName)?.label
            ?: context.getSharedPreferences("aurora_app_preferences", Context.MODE_PRIVATE)
                .getString("name_$packageName", null)
                ?.takeIf(String::isNotBlank)
            ?: try {
                info.loadLabel(context.packageManager).toString()
            } catch (error: RuntimeException) {
                Log.w("AppPresentationCache", "Unable to load label for $packageName", error)
                packageName
            }
    }

    fun load(context: Context, info: ResolveInfo): AppPresentation {
        val packageName = info.activityInfo.packageName
        return cache.get(packageName) ?: run {
            val label = label(context, info)
            val icon = try {
                rasterize(
                    info.loadIcon(context.packageManager),
                    (30f * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
                )
            } catch (error: RuntimeException) {
                Log.w("AppPresentationCache", "Unable to load icon for $packageName", error)
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            }
            AppPresentation(label, icon).also { cache.put(packageName, it) }
        }
    }

    fun remove(packageName: String) {
        cache.remove(packageName)
    }

    fun clear() {
        cache.evictAll()
    }

    private fun rasterize(drawable: Drawable, size: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap.width <= size && drawable.bitmap.height <= size) {
            return Bitmap.createScaledBitmap(drawable.bitmap, size, size, true)
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val previous = Rect(drawable.bounds)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        drawable.bounds = previous
        return bitmap
    }

    private companion object {
        fun cacheLimit(): Int {
            val heapBytes = Runtime.getRuntime().maxMemory().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            return (heapBytes / 8).coerceAtMost(8 * 1024 * 1024).coerceAtLeast(1)
        }
    }
}
