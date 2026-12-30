package com.aurora.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

class AdaptiveGlowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var accent = AdaptiveColorExtractor.currentColor(context)

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setAccentColor(color: Int) {
        accent = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = minOf(width, height) * 0.28f
        val color = (0x66 shl 24) or (accent and 0x00FFFFFF)
        paint.color = color
        paint.setShadowLayer(18f * resources.displayMetrics.density, 0f, 0f, color)
        canvas.drawCircle(width / 2f, height / 2f, radius, paint)
    }
}
