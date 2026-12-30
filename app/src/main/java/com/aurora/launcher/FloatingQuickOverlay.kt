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

class FloatingQuickOverlay(
    private val host: ViewGroup,
    private val onAction: (String) -> Unit
) {
    private val panel = LinearLayout(host.context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(20), dp(24), dp(20))
        background = GradientDrawable().apply {
            cornerRadius = 24f
            setColor(0xD0181A20.toInt())
            setStroke(1, 0x55FFFFFF)
        }
        elevation = 24f
        visibility = View.GONE
    }

    init {
        panel.addView(TextView(host.context).apply {
            text = "QUICK SEARCH"
            textSize = 14f
            letterSpacing = 0.1f
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(4), dp(8), dp(12))
        })
        listOf("Search Apps", "Wallpapers", "Control Center").forEach { label ->
            panel.addView(TextView(host.context).apply {
                text = label
                textSize = 15f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(Color.WHITE)
                isFocusable = true
                isClickable = true
                setPadding(dp(14), 0, dp(14), 0)
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    hide()
                    onAction(label)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        }
        host.addView(panel, FrameLayout.LayoutParams(dp(280), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            marginEnd = dp(42)
        })
    }

    fun show() {
        panel.isVisible = true
        panel.alpha = 0f
        panel.translationX = 18f
        panel.animate().alpha(1f).translationX(0f).setDuration(180L).start()
        panel.getChildAt(1)?.requestFocus()
    }

    fun hide() {
        if (!panel.isVisible) return
        panel.animate().alpha(0f).translationX(18f).setDuration(150L).withEndAction {
            panel.visibility = View.GONE
            panel.alpha = 1f
            panel.translationX = 0f
        }.start()
    }

    fun isOpen(): Boolean = panel.isVisible

    private fun dp(value: Int): Int =
        (value * host.resources.displayMetrics.density).toInt()
}
