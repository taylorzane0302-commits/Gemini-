package com.misuperisland.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

class AudioBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6E8EE")
        style = Paint.Style.FILL
    }
    private val rect = RectF()
    private val barCount = 4
    private var playing = false
    private var phase = 0f
    private var lastFrameMs = 0L

    fun setAccentColor(color: Int) {
        barPaint.color = color
        invalidate()
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        if (playing) {
            lastFrameMs = System.nanoTime() / 1_000_000L
            postInvalidateOnAnimation()
        } else {
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = System.nanoTime() / 1_000_000L
        val dt = ((now - lastFrameMs).coerceIn(0, 32)) / 1000f
        lastFrameMs = now
        if (playing) phase += dt * 7.6f

        val gap = w * 0.16f
        val barW = (w - gap * (barCount - 1)) / barCount
        val radius = barW / 2f

        for (i in 0 until barCount) {
            val factor = if (playing) {
                val wave = sin((phase + i * 1.18f).toDouble()).toFloat()
                0.30f + 0.65f * ((wave + 1f) * 0.5f)
            } else {
                0.28f
            }
            val barH = (h * factor).coerceAtLeast(barW)
            val left = i * (barW + gap)
            val top = (h - barH) / 2f
            rect.set(left, top, left + barW, top + barH)
            canvas.drawRoundRect(rect, radius, radius, barPaint)
        }

        if (playing && windowVisibility == VISIBLE && isAttachedToWindow) {
            postInvalidateOnAnimation()
        }
    }
}
