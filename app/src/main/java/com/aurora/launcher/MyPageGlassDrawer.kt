package com.aurora.launcher

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible

class MyPageGlassDrawer(
    private val host: ViewGroup,
    private val onAction: (String) -> Unit
) {
    private val panel = LinearLayout(host.context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(28), dp(24), dp(28), dp(24))
        background = glassBackground()
        elevation = 24f
        visibility = View.GONE
    }

    init {
        panel.addView(TextView(host.context).apply {
            text = "MY PAGE"
            textSize = 16f
            letterSpacing = 0.12f
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(4), dp(8), dp(14))
        })
        listOf("HDMI / AV Inputs", "Recent Apps", "Picture Presets", "Wallpaper Categories")
            .forEach { label ->
                panel.addView(TextView(host.context).apply {
                    text = label
                    textSize = 16f
                    gravity = Gravity.CENTER_VERTICAL
                    setTextColor(Color.WHITE)
                    isFocusable = true
                    isClickable = true
                    setPadding(dp(14), 0, dp(14), 0)
                    background = glassBackground()
                    setOnClickListener { onAction(label) }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)).apply {
                    topMargin = dp(7)
                })
            }
        host.addView(panel, FrameLayout.LayoutParams(dp(320), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            marginStart = dp(42)
        })
    }

    fun show() {
        panel.isVisible = true
        panel.alpha = 0f
        panel.translationX = -18f
        panel.animate().alpha(1f).translationX(0f).setDuration(200L).start()
        panel.getChildAt(1)?.requestFocus()
    }

    fun hide() {
        if (!panel.isVisible) return
        panel.animate().alpha(0f).translationX(-18f).setDuration(160L).withEndAction {
            panel.visibility = View.GONE
            panel.alpha = 1f
            panel.translationX = 0f
        }.start()
    }

    fun isOpen(): Boolean = panel.isVisible

    private fun glassBackground() = GradientDrawable().apply {
        cornerRadius = dp(22).toFloat()
        setColor(0xD0181A20.toInt())
        setStroke(1, 0x55FFFFFF)
    }

    private fun dp(value: Int): Int =
        (value * host.resources.displayMetrics.density).toInt()
}
