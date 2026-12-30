package com.aurora.launcher

import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.TextView

fun View.applyTvOSFocus(hasFocus: Boolean, scaleAmount: Float = 1.12f) {
    val scale = if (hasFocus) scaleAmount else 1.0f
    val density = resources.displayMetrics.density
    cameraDistance = 8_000 * density
    val elevation = if (hasFocus) 18f * density else 0f
    val alpha = if (hasFocus) 1.0f else 0.86f

    animate()
        .scaleX(scale)
        .scaleY(scale)
        .rotationX(if (hasFocus) 2.5f else 0f)
        .rotationY(if (hasFocus) -3.5f else 0f)
        .translationZ(elevation)
        .alpha(alpha)
        .setDuration(if (hasFocus) 180 else 150)
        .setInterpolator(OvershootInterpolator(1.1f))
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
