package com.aurora.launcher

import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.TextView
import java.util.WeakHashMap

object AppTileAnimator {
    private class TileState(
        val originalForeground: android.graphics.drawable.Drawable?,
        val glow: LayerDrawable
    ) {
        var generation = 0
        var glowAnimator: ValueAnimator? = null
    }

    private val states = WeakHashMap<View, TileState>()

    fun focus(view: View, hasFocus: Boolean, scaleAmount: Float = 1.12f) {
        val density = view.resources.displayMetrics.density
        val focusedScale = if (hasFocus) scaleAmount else 1f
        val state = stateFor(view, density)
        val targetGlow = if (hasFocus) 255 else 0
        val token = ++state.generation
        state.glowAnimator?.cancel()
        view.animate().cancel()

        if (!ValueAnimator.areAnimatorsEnabled()) {
            applyTransform(view, hasFocus, focusedScale, density)
            state.glow.alpha = targetGlow
            view.foreground = if (hasFocus) state.glow else state.originalForeground
            view.setLayerType(View.LAYER_TYPE_NONE, null)
            return
        }

        view.foreground = state.glow
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.cameraDistance = 8_000f * density
        val parentWidth = (view.parent as? View)?.width ?: view.width
        val center = view.left + view.width / 2f
        val tiltY = if (parentWidth > 0) {
            ((center - parentWidth / 2f) / parentWidth * 6f).coerceIn(-3f, 3f)
        } else {
            0f
        }
        val animationDuration = if (hasFocus) 230L else 190L
        view.animate()
            .scaleX(focusedScale)
            .scaleY(focusedScale)
            .translationY(if (hasFocus) -8f * density else 0f)
            .translationZ(if (hasFocus) 16f * density else 0f)
            .rotationX(if (hasFocus) 2.5f else 0f)
            .rotationY(if (hasFocus) tiltY else 0f)
            .setDuration(animationDuration)
            .setInterpolator(if (hasFocus) OvershootInterpolator(0.65f) else PathInterpolator(0.4f, 0f, 0.2f, 1f))
            .withEndAction {
                if (state.generation == token) {
                    if (!hasFocus) view.foreground = state.originalForeground
                    view.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            }
            .start()

        ValueAnimator.ofInt(state.glow.alpha, targetGlow).apply {
            duration = animationDuration
            addUpdateListener { state.glow.alpha = it.animatedValue as Int }
            state.glowAnimator = this
            start()
        }
    }

    fun press(view: View, pressed: Boolean) {
        states[view]?.let { state ->
            state.generation++
            state.glowAnimator?.cancel()
        }
        view.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.setLayerType(View.LAYER_TYPE_NONE, null)
            if (!pressed) focus(view, view.hasFocus())
            else {
                view.scaleX = 0.96f
                view.scaleY = 0.96f
            }
            return
        }
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        val target = if (pressed) 0.96f else if (view.hasFocus()) 1.12f else 1f
        view.animate()
            .scaleX(target)
            .scaleY(target)
            .setDuration(if (pressed) 80L else 150L)
            .setInterpolator(if (pressed) PathInterpolator(0.4f, 0f, 0.2f, 1f) else OvershootInterpolator(0.55f))
            .withEndAction { view.setLayerType(View.LAYER_TYPE_NONE, null) }
            .start()
    }

    fun cancel(view: View) {
        states[view]?.let { state ->
            state.generation++
            state.glowAnimator?.cancel()
            state.glowAnimator = null
        }
        view.animate().cancel()
        view.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    fun launch(view: View, action: () -> Unit) {
        states[view]?.let { state ->
            state.generation++
            state.glowAnimator?.cancel()
        }
        view.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.setLayerType(View.LAYER_TYPE_NONE, null)
            action()
            return
        }
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.animate()
            .scaleX(0.96f)
            .scaleY(0.96f)
            .setDuration(80L)
            .setInterpolator(PathInterpolator(0.4f, 0f, 0.2f, 1f))
            .withEndAction {
                view.animate()
                    .scaleX(if (view.hasFocus()) 1.08f else 1f)
                    .scaleY(if (view.hasFocus()) 1.08f else 1f)
                    .translationY(if (view.hasFocus()) -8f * view.resources.displayMetrics.density else 0f)
                    .translationZ(if (view.hasFocus()) 16f * view.resources.displayMetrics.density else 0f)
                    .setDuration(165L)
                    .setInterpolator(OvershootInterpolator(0.6f))
                    .withEndAction {
                        view.setLayerType(View.LAYER_TYPE_NONE, null)
                        action()
                    }
                    .start()
            }
            .start()
    }

    fun settle(view: View) {
        states[view]?.let { state ->
            state.generation++
            state.glowAnimator?.cancel()
        }
        view.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            focus(view, view.hasFocus())
            return
        }
        view.scaleX = 0.97f
        view.scaleY = 0.97f
        view.alpha = 0.92f
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        val target = if (view.hasFocus()) 1.12f else 1f
        view.animate()
            .scaleX(target)
            .scaleY(target)
            .alpha(1f)
            .setDuration(260L)
            .setInterpolator(PathInterpolator(0.2f, 0f, 0f, 1f))
            .withEndAction {
                view.setLayerType(View.LAYER_TYPE_NONE, null)
                focus(view, view.hasFocus())
            }
            .start()
    }

    private fun applyTransform(view: View, hasFocus: Boolean, scale: Float, density: Float) {
        view.scaleX = scale
        view.scaleY = scale
        view.translationY = if (hasFocus) -8f * density else 0f
        view.translationZ = if (hasFocus) 16f * density else 0f
        view.rotationX = if (hasFocus) 2.5f else 0f
        view.rotationY = if (hasFocus) 2f else 0f
        view.cameraDistance = 8_000f * density
    }

    private fun stateFor(view: View, density: Float): TileState =
        states.getOrPut(view) {
            val sheen = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x22FFFFFF, 0x04FFFFFF)
            ).apply {
                cornerRadius = 13f * density
            }
            val border = GradientDrawable().apply {
                setColor(0x00FFFFFF)
                setStroke((density).toInt().coerceAtLeast(1), 0x88FFFFFF.toInt())
                cornerRadius = 13f * density
            }
            TileState(view.foreground, LayerDrawable(arrayOf(sheen, border)).apply { alpha = 0 })
        }
}

fun View.applyTvOSFocus(hasFocus: Boolean, scaleAmount: Float = 1.12f) {
    AppTileAnimator.focus(this, hasFocus, scaleAmount)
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
