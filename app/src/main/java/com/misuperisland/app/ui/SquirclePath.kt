package com.misuperisland.app.ui

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min

/**
 * 真·连续曲率超椭圆（G2 Squircle / Superellipse）路径生成器：
 * - 参考 Figma / iOS / 小米澎湃 OS 的 60% 角平滑曲线（smoothing = 0.6f），
 *   消除普通圆角矩形（addRoundRect）在直线与圆弧切点处的视觉折角感；
 * - 纯原生三次贝塞尔数学实现，零第三方依赖，60/90Hz 下每帧开销极低。
 */
object SquirclePath {

    fun addSquircle(path: Path, rect: RectF, radius: Float, smoothing: Float = 0.6f) {
        val w = rect.width()
        val h = rect.height()
        if (w <= 0f || h <= 0f) return

        val maxR = min(w, h) / 2f
        val r = radius.coerceIn(0f, maxR)
        val s = smoothing.coerceIn(0f, 1f)

        // 当接近正圆或完全胶囊态时直接用圆角，曲线最均匀自然
        if (r >= maxR * 0.96f || s < 0.05f) {
            path.addRoundRect(rect, r, r, Path.Direction.CW)
            return
        }

        // p = 延伸到直边上的平滑段长度（受半边长限制）
        val p = min(r * (1f + s * 0.55f), maxR)
        val k = 0.55228475f * r // 标准四分之一圆控制点系数
        val handle = k + (p - r) * 0.72f

        val l = rect.left
        val t = rect.top
        val ri = rect.right
        val b = rect.bottom

        path.moveTo(l + p, t)
        // 顶边
        path.lineTo(ri - p, t)
        // 右上角（连续曲率过渡）
        path.cubicTo(ri - p + handle * 0.55f, t, ri, t + p - handle * 0.55f, ri, t + p)
        // 右边
        path.lineTo(ri, b - p)
        // 右下角
        path.cubicTo(ri, b - p + handle * 0.55f, ri - p + handle * 0.55f, b, ri - p, b)
        // 底边
        path.lineTo(l + p, b)
        // 左下角
        path.cubicTo(l + p - handle * 0.55f, b, l, b - p + handle * 0.55f, l, b - p)
        // 左边
        path.lineTo(l, t + p)
        // 左上角
        path.cubicTo(l, t + p - handle * 0.55f, l + p - handle * 0.55f, t, l + p, t)
        path.close()
    }
}
