package com.misuperisland.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * 同步滚词视图：
 * - 当打开超级岛「词」功能后，在歌曲标题位置显示当前歌词；
 * - 若歌词宽度超出显示区域，自动按该句歌词的实际/估算时长 Linear 匀速滚动，
 *   在该句歌词唱完时刚好滚到句尾；两侧带有柔和渐隐边缘。
 */
class ScrollingLyricView(context: Context) : View(context) {

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16.5f, resources.displayMetrics)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private var text: String = ""
    private var textWidth: Float = 0f
    private var scrollXOffset: Float = 0f
    private var animator: ValueAnimator? = null
    private var fadeShader: LinearGradient? = null

    fun setLyric(newText: String, durationMs: Long = 3500L) {
        if (newText == text && animator?.isRunning == true) return
        text = newText
        textWidth = textPaint.measureText(text)
        scrollXOffset = 0f
        animator?.cancel()

        post {
            val viewW = width.toFloat()
            val overflow = (textWidth - viewW).coerceAtLeast(0f)
            if (overflow > 6f && viewW > 0f) {
                // 留出 200ms 起唱停顿 + 250ms 句尾定格，确保唱完时刚好滚动完
                val scrollDur = (durationMs - 450L).coerceIn(1400L, 12000L)
                animator = ValueAnimator.ofFloat(0f, overflow).apply {
                    startDelay = 200L
                    duration = scrollDur
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        scrollXOffset = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
            invalidate()
        }
    }

    fun stop() {
        animator?.cancel()
        scrollXOffset = 0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            fadeShader = LinearGradient(
                0f, 0f, w.toFloat(), 0f,
                intArrayOf(
                    Color.argb(60, 255, 255, 255),
                    Color.WHITE,
                    Color.WHITE,
                    Color.argb(60, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.06f, 0.92f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (text.isEmpty()) return
        val fm = textPaint.fontMetrics
        val baseline = height / 2f - (fm.ascent + fm.descent) / 2f
        val overflow = (textWidth - width).coerceAtLeast(0f)
        textPaint.shader = if (overflow > 6f) fadeShader else null
        canvas.save()
        canvas.clipRect(0, 0, width, height)
        canvas.drawText(text, -scrollXOffset, baseline, textPaint)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
    }
}
