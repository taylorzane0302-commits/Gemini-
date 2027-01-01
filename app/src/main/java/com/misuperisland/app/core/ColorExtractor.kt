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
 * 小米澎湃 OS 通透主题色提取引擎（v10）：
 * - 摒弃死板纯黑边角：底座提升至丰富柔和的同色相深色（L=0.16~0.20）；
 * - 黑白灰专辑（如阿黛尔《21》）自动保持「钛银雾灰」通透冷调，绝不误取红色。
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
                if (chroma > 26 && hsv[2] > 0.14f) chromaticCount++
            }

            val chromaticRatio = chromaticCount.toFloat() / total
            val avgSat = satSum / total
            val avgLum = lumSum / total

            if (chromaticRatio < 0.10f || avgSat < 0.11f) {
                return neutralSlatePalette(brightBias = avgLum)
            }

            val palette = Palette.from(bitmap)
                .maximumColorCount(16)
                .clearFilters()
                .generate()

            val candidates = listOfNotNull(
                palette.vibrantSwatch,
                palette.dominantSwatch,
                palette.mutedSwatch,
                palette.darkVibrantSwatch,
                palette.lightMutedSwatch
            ).filter { swatch ->
                val hsl = swatch.hsl
                hsl[1] >= 0.14f && hsl[2] in 0.14f..0.82f
            }

            val bestSwatch = candidates.maxByOrNull { sw ->
                val satScore = 1f - abs(sw.hsl[1] - 0.56f)
                val popScore = (sw.population.toFloat() / 600f).coerceAtMost(1.2f)
                satScore * 0.55f + popScore * 0.45f
            } ?: return neutralSlatePalette(brightBias = avgLum)

            val hue = bestSwatch.hsl[0]
            val rawSat = bestSwatch.hsl[1]
            val glowSat = rawSat.coerceIn(0.62f, 0.92f)

            // 严格复刻官方 Chill / Night：上半部深邃浓郁天鹅绒暗底（L=0.125），确保白字与封面对比度鲜明！
            val baseColor = ColorUtils.HSLToColor(floatArrayOf(hue, (glowSat * 0.40f).coerceAtMost(0.34f), 0.125f))
            // 底部正中向上打出的高饱和通透手电筒光束（L=0.56）
            val spotlightGlow = ColorUtils.HSLToColor(floatArrayOf(hue, glowSat, 0.56f))
            // 左下/底边次层冷暖过渡氛围
            val ambientWash = ColorUtils.HSLToColor(floatArrayOf((hue - 14f + 360f) % 360f, glowSat * 0.62f, 0.24f))
            // 音律条 / 进度高亮 / 下拉横条
            val accentColor = ColorUtils.HSLToColor(floatArrayOf(hue, (glowSat * 0.88f).coerceAtMost(0.84f), 0.78f))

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

    fun neutralSlatePalette(brightBias: Float = 0.4f): IslandPalette {
        val glowLum = if (brightBias > 0.5f) 0.48f else 0.40f
        return IslandPalette(
            baseColor = Color.parseColor("#262830"),
            spotlightGlow = ColorUtils.HSLToColor(floatArrayOf(220f, 0.08f, glowLum)),
            ambientWash = Color.parseColor("#353842"),
            accentColor = Color.parseColor("#ECEEF4"),
            isMonochrome = true
        )
    }
}
