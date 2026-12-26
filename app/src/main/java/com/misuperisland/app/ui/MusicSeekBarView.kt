package com.misuperisland.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View

/**
 * 复刻小米超级岛底部细圆角音乐进度条（支持拖拽跳转）
 */
class MusicSeekBarView(
    context: Context,
    private val onSeekFinished: (Float) -> Unit
) : View(context) {

    var progress: Float = 0.42f
        set(value) {
            if (!isDragging) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }
        }

    private var isDragging = false

    private val trackH = dp(4f)
    private val thumbR = dp(5.5f)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(66, 255, 255, 255)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 255, 255, 255)
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cy = height / 2f
        val startX = thumbR
        val endX = width - thumbR
        val usable = (endX - startX).coerceAtLeast(1f)
        val currX = startX + usable * progress

        // 背景细轨道
        rect.set(startX, cy - trackH / 2f, endX, cy + trackH / 2f)
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackPaint)

        // 已播放部分
        rect.set(startX, cy - trackH / 2f, currX, cy + trackH / 2f)
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, fillPaint)

        // 圆点滑块
        canvas.drawCircle(currX, cy, if (isDragging) thumbR * 1.25f else thumbR, thumbPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val startX = thumbR
        val endX = width - thumbR
        val usable = (endX - startX).coerceAtLeast(1f)
        val ratio = ((event.x - startX) / usable).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                progress = ratio
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val p = ratio
                // 手动刷新内部进度
                isDragging = false
                progress = p
                isDragging = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                progress = ratio
                onSeekFinished(ratio)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dp(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics
    )
}
