package com.aurora.launcher

import android.view.View
import android.view.animation.PathInterpolator
import android.widget.TextView

fun View.applyTvOSFocus(hasFocus: Boolean, scaleAmount: Float = 1.12f) {
    val scale = if (hasFocus) scaleAmount else 1.0f
    val density = resources.displayMetrics.density
    cameraDistance = 8_000 * density
    val elevation = if (hasFocus) 18f * density else 0f

    animate()
        .scaleX(scale)
        .scaleY(scale)
        .rotationX(0f)
        .rotationY(0f)
        .translationY(if (hasFocus) -4f * density else 0f)
        .translationZ(elevation)
        .alpha(1f)
        .setDuration(if (hasFocus) 200 else 180)
        .setInterpolator(PathInterpolator(0.4f, 0f, 0.2f, 1f))
        .start()
}

fun TextView.smoothTitleChange(newTitle: String) {
    if (text.toString() == newTitle) return
    animate()
        .alpha(0f)
        .translationY(10f)
        .setDuration(110)
        .withEndAction {
            text = newTitle
            translationY = -10f
            animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180)
                .start()
        }
        .start()
}
