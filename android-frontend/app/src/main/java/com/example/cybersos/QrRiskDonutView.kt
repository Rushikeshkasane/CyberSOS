package com.example.cybersos

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

internal class QrRiskDonutView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.qr_text_primary)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.qr_text_secondary)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private var lowCount = 0
    private var mediumCount = 0
    private var highCount = 0

    fun setCounts(low: Int, medium: Int, high: Int) {
        lowCount = low.coerceAtLeast(0)
        mediumCount = medium.coerceAtLeast(0)
        highCount = high.coerceAtLeast(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val density = resources.displayMetrics.density
        val strokeWidth = 22f * density
        val centerX = width / 2f
        val centerY = height / 2f
        val radius = min(width, height) / 2f - strokeWidth / 2f - 2f * density
        if (radius <= 0f) return

        arcPaint.strokeWidth = strokeWidth
        val total = lowCount + mediumCount + highCount
        if (total == 0) {
            arcPaint.color = context.getColor(R.color.qr_border)
            canvas.drawCircle(centerX, centerY, radius, arcPaint)
        } else {
            val bounds = RectF(
                centerX - radius,
                centerY - radius,
                centerX + radius,
                centerY + radius
            )
            val segments = listOf(
                lowCount to R.color.qr_safe,
                mediumCount to R.color.qr_warning,
                highCount to R.color.qr_danger
            )
            var startAngle = -90f
            segments.forEach { (count, colorResource) ->
                if (count > 0) {
                    val sweepAngle = count * 360f / total
                    val gap = min(1.2f, sweepAngle / 4f)
                    arcPaint.color = context.getColor(colorResource)
                    canvas.drawArc(
                        bounds,
                        startAngle + gap,
                        sweepAngle - 2f * gap,
                        false,
                        arcPaint
                    )
                    startAngle += sweepAngle
                }
            }
        }

        scorePaint.textSize = 25f * density
        labelPaint.textSize = 9f * density
        val scoreBaseline = centerY - (scorePaint.ascent() + scorePaint.descent()) / 2f -
            5f * density
        val labelBaseline = centerY + 22f * density
        canvas.drawText(total.toString(), centerX, scoreBaseline, scorePaint)
        canvas.drawText(
            context.getString(R.string.qr_dashboard_chart_center),
            centerX,
            labelBaseline,
            labelPaint
        )
    }
}
