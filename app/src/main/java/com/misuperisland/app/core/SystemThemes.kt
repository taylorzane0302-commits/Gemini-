package com.misuperisland.app.core

import android.graphics.Color
import com.misuperisland.app.model.IslandPalette

/**
 * 借鉴小米澎湃 OS / ColorOS / HarmonyOS 美学，为系统应用与常用 App 定制高级暗调光晕配色，
 * 告别死板纯黑/纯灰，始终保持精致的微光氛围感。
 */
object SystemThemes {

    fun timerAmber(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#1C160F"),
        spotlightGlow = Color.parseColor("#D98A1E"),
        ambientWash = Color.parseColor("#4D310D"),
        accentColor = Color.parseColor("#FFBE4F"),
        isMonochrome = false
    )

    fun recorderCrimson(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#1E1215"),
        spotlightGlow = Color.parseColor("#D93E52"),
        ambientWash = Color.parseColor("#4A1922"),
        accentColor = Color.parseColor("#FF6B7D"),
        isMonochrome = false
    )

    fun callEmerald(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#101D18"),
        spotlightGlow = Color.parseColor("#1DB878"),
        ambientWash = Color.parseColor("#133D2C"),
        accentColor = Color.parseColor("#54EBA8"),
        isMonochrome = false
    )

    fun chargingAurora(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#0A1511"),
        spotlightGlow = Color.parseColor("#2BE085"),
        ambientWash = Color.parseColor("#0D2E1F"),
        accentColor = Color.parseColor("#66F5A8"),
        isMonochrome = false
    )

    fun forAppPackage(pkg: String?, fallback: IslandPalette): IslandPalette {
        val p = pkg?.lowercase().orEmpty()
        return when {
            p.contains("tencent.mm") -> IslandPalette( // 微信 · 翡翠青绿
                baseColor = Color.parseColor("#121D17"),
                spotlightGlow = Color.parseColor("#1EA85B"),
                ambientWash = Color.parseColor("#143B25"),
                accentColor = Color.parseColor("#4ADE80"),
                isMonochrome = false
            )
            p.contains("tencent.mobileqq") -> IslandPalette( // QQ · 晴空湛蓝
                baseColor = Color.parseColor("#101A24"),
                spotlightGlow = Color.parseColor("#2294E6"),
                ambientWash = Color.parseColor("#12304A"),
                accentColor = Color.parseColor("#60BFFF"),
                isMonochrome = false
            )
            p.contains("alipay") || p.contains("eg.android.alipay") -> IslandPalette( // 支付宝 · 科技蔚蓝
                baseColor = Color.parseColor("#101925"),
                spotlightGlow = Color.parseColor("#1677FF"),
                ambientWash = Color.parseColor("#122B4D"),
                accentColor = Color.parseColor("#69A7FF"),
                isMonochrome = false
            )
            p.contains("meituan") || p.contains("sankuai") -> IslandPalette( // 美团 · 暖阳金黄
                baseColor = Color.parseColor("#1D190F"),
                spotlightGlow = Color.parseColor("#E6A800"),
                ambientWash = Color.parseColor("#4A380B"),
                accentColor = Color.parseColor("#FFD24D"),
                isMonochrome = false
            )
            p.contains("ele") -> IslandPalette( // 饿了么 · 清爽冰蓝
                baseColor = Color.parseColor("#0F1B24"),
                spotlightGlow = Color.parseColor("#009DFF"),
                ambientWash = Color.parseColor("#0D334D"),
                accentColor = Color.parseColor("#66C7FF"),
                isMonochrome = false
            )
            p.contains("taobao") || p.contains("tmall") -> IslandPalette( // 淘宝 · 珊瑚橙
                baseColor = Color.parseColor("#1F1510"),
                spotlightGlow = Color.parseColor("#E65A1E"),
                ambientWash = Color.parseColor("#4D2010"),
                accentColor = Color.parseColor("#FF8A54"),
                isMonochrome = false
            )
            p.contains("deskclock") || p.contains("clock") -> timerAmber()
            p.contains("soundrecorder") || p.contains("recorder") -> recorderCrimson()
            p.contains("incallui") || p.contains("telecom") || p.contains("dialer") -> callEmerald()
            else -> fallback
        }
    }
}
