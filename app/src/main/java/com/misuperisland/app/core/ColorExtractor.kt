package com.misuperisland.app.core

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import com.misuperisland.app.model.IslandPalette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 高级感专辑主题色提取引擎（v2）：
 * 1. 先做 32×32 像素级色度分析，精准识别黑白/灰度专辑（如阿黛尔《21》），
 *    杜绝低饱和灰像素被强行拉高饱和度变成脏红色。
 * 2. 黑白专辑自动匹配「钛银雾灰」高级冷调光影；
 * 3. 彩色专辑使用 Palette 主色 + 柔和 HSL 曲线压制过艳荧光感，还原小米超级岛的温暖/高级电影光效。
 */
object ColorExtractor {

    fun extract(bitmap: Bitmap?): IslandPalette {
        if (bitmap == null || bitmap.isRecycled) {
            return neutralSlatePalette()
        }

        return try {
            val scaled = Bitmap.createScaledBitmap(bitmap, 32, 32, true)
            val total = 32 * 32
            val pixels = IntArray(total)
            scaled.getPixels(pixels, 0, 32, 0, 0, 32, 32)
            if (scaled !== bitmap) scaled.recycle()

            var chromaticCount = 0
            var satSum = 0f
            var lumSum = 0f
            val hsv = FloatArray(3)

            for (px in pixels) {
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val chroma = max(r, max(g, b)) - min(r, min(g, b))
                Color.colorToHSV(px, hsv)
                satSum += hsv[1]
                lumSum += hsv[2]
                if (chroma > 26 && hsv[2] > 0.14f) {
                    chromaticCount++
                }
            }

            val chromaticRatio = chromaticCount.toFloat() / total
            val avgSat = satSum / total
            val avgLum = lumSum / total

            // 如果画面 90% 以上都是低彩度黑白灰，直接走高级钛灰银冷光
            if (chromaticRatio < 0.10f || avgSat < 0.11f) {
                return neutralSlatePalette(brightBias = avgLum)
            }

            val palette = Palette.from(bitmap)
                .maximumColorCount(16)
                .clearFilters()
                .generate()

            // 按「饱和度适中 × 占比高」评分挑选最具高级感的候选色
            val candidates = listOfNotNull(
                palette.vibrantSwatch,
                palette.dominantSwatch,
                palette.mutedSwatch,
                palette.darkVibrantSwatch,
                palette.lightMutedSwatch
            ).filter { swatch ->
                val hsl = swatch.hsl
                hsl[1] >= 0.14f && hsl[2] in 0.12f..0.82f
            }

            val bestSwatch = candidates.maxByOrNull { sw ->
                val satScore = 1f - abs(sw.hsl[1] - 0.56f)
                val popScore = (sw.population.toFloat() / 600f).coerceAtMost(1.2f)
                satScore * 0.55f + popScore * 0.45f
            } ?: return neutralSlatePalette(brightBias = avgLum)

            val rawHsl = bestSwatch.hsl.clone()
            val hue = rawHsl[0]
            // 抑制脏荧光色，控制在高级莫兰迪~电影琥珀区间
            val refinedSat = rawHsl[1].coerceIn(0.32f, 0.72f)

            // 100% 不透明深炭底（略微染上 6% 同色相，整体更融合）
            val baseColor = ColorUtils.HSLToColor(floatArrayOf(hue, (refinedSat * 0.28f).coerceAtMost(0.18f), 0.11f))
            // 底部「手电筒往上打光」的主光源色
            val spotlightGlow = ColorUtils.HSLToColor(floatArrayOf(hue, refinedSat, 0.46f))
            // 左上角专辑后方的柔和暗色氛围光
            val ambientWash = ColorUtils.HSLToColor(floatArrayOf((hue - 14f + 360f) % 360f, refinedSat * 0.78f, 0.24f))
            // 音律条 / 亮部点缀色
            val accentColor = ColorUtils.HSLToColor(floatArrayOf(hue, (refinedSat * 0.85f).coerceAtMost(0.76f), 0.72f))

            IslandPalette(
                baseColor = baseColor,
                spotlightGlow = spotlightGlow,
                ambientWash = ambientWash,
                accentColor = accentColor,
                isMonochrome = false
            )
        } catch (_: Throwable) {
            neutralSlatePalette()
        }
    }

    /**
     * 黑白/灰调专辑专属「钛银雾灰」高级配色（阿黛尔《21》等经典黑白封面）
     */
    fun neutralSlatePalette(brightBias: Float = 0.4f): IslandPalette {
        val glowLum = if (brightBias > 0.5f) 0.42f else 0.34f
        val spotlight = ColorUtils.HSLToColor(floatArrayOf(220f, 0.06f, glowLum))
        return IslandPalette(
            baseColor = Color.parseColor("#18191E"),
            spotlightGlow = spotlight,
            ambientWash = Color.parseColor("#2A2C33"),
            accentColor = Color.parseColor("#E6E8EE"),
            isMonochrome = true
        )
    }
}
