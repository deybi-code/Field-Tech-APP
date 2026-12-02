package com.huertointeligente.app.ui.widgets

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import com.huertointeligente.app.util.themeColor

/** Barra horizontal que muestra el rango ideal y un marcador clamped con el valor actual. */
class RangeBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var value = -1f
    private var idealMin = 0f
    private var idealMax = 0f
    private var minScale = 0f
    private var maxScale = 100f

    var markerColor: Int = Color.parseColor("#2E7D32")
        set(v) {
            field = v
            invalidate()
        }

    private val rect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(
            context.themeColor(com.google.android.material.R.attr.colorOnSurface, Color.GRAY), 30
        )
    }
    private val zonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(
            context.themeColor(com.google.android.material.R.attr.colorPrimary, Color.parseColor("#00A3C4")), 100
        )
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        color = context.themeColor(com.google.android.material.R.attr.colorSurface, Color.WHITE)
    }

    fun set(value: Float, idealMin: Float, idealMax: Float, minScale: Float = 0f, maxScale: Float = 100f) {
        this.value = value.coerceIn(minScale, maxScale)
        this.idealMin = idealMin.coerceIn(minScale, maxScale)
        this.idealMax = idealMax.coerceIn(minScale, maxScale)
        this.minScale = minScale
        this.maxScale = maxScale
        invalidate()
    }

    fun clear() {
        value = -1f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = dp(12f)
        val left = pad
        val right = width - pad
        val cy = height / 2f
        val half = dp(5f)
        val w = right - left
        if (w <= 0f) return

        // Riel de la barra
        rect.set(left, cy - half, right, cy + half)
        canvas.drawRoundRect(rect, half, half, trackPaint)

        // Zona de rango ideal
        val span = (maxScale - minScale).coerceAtLeast(1f)
        if (idealMax > idealMin) {
            val zLeft = left + w * ((idealMin - minScale) / span).coerceIn(0f, 1f)
            val zRight = left + w * ((idealMax - minScale) / span).coerceIn(0f, 1f)
            rect.set(zLeft, cy - half, zRight, cy + half)
            canvas.drawRoundRect(rect, half, half, zonePaint)
        }

        // Marcador del valor actual (Estrictamente clamped dentro de [left, right] para evitar desbordamientos)
        if (value >= minScale) {
            val fraction = ((value - minScale) / span).coerceIn(0f, 1f)
            val x = (left + w * fraction).coerceIn(left, right)
            markerPaint.color = markerColor
            canvas.drawCircle(x, cy, dp(8f), markerPaint)
            canvas.drawCircle(x, cy, dp(8f), ringPaint)
        }
    }

    private fun dp(v: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
}
