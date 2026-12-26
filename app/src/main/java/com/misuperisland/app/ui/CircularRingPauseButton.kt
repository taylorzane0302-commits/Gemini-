package com.misuperisland.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.View

/**
 * 复刻小米超级岛官方环形进度暂停按钮（参考用户图 3）
 */
class CircularRingPauseButton(context: Context) : View(context) {

    var progress: Float = 0.72f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var ringColor: Int = Color.parseColor("#5596FF")
        set(value) {
            field = value
            progressPaint.color = value
            barPaint.color = value
            invalidate()
        }

    private val strokeW = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3.2f, resources.displayMetrics)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeW
        color = Color.parseColor("#424652")
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeW
        strokeCap = Paint.Cap.ROUND
        color = ringColor
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ringColor
    }
    private val arcRect = RectF()
    private val barRect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = strokeW / 2f + 1f
        arcRect.set(pad, pad, width - pad, height - pad)
        canvas.drawOval(arcRect, trackPaint)
        canvas.drawArc(arcRect, -90f, 360f * progress, false, progressPaint)

        val cx = width / 2f
        val cy = height / 2f
        val bw = width * 0.11f
        val bh = height * 0.30f
        val gap = width * 0.12f
        barRect.set(cx - gap / 2f - bw, cy - bh / 2f, cx - gap / 2f, cy + bh / 2f)
        canvas.drawRoundRect(barRect, bw / 2f, bw / 2f, barPaint)
        barRect.set(cx + gap / 2f, cy - bh / 2f, cx + gap / 2f + bw, cy + bh / 2f)
        canvas.drawRoundRect(barRect, bw / 2f, bw / 2f, barPaint)
    }
}
