package com.misuperisland.app.core

import android.graphics.Color
import com.misuperisland.app.model.IslandPalette

/**
 * 完整收录并复刻小米澎湃 OS 超级岛官方各场景配色（v18）：
 * 统一遵循「深暗天鹅绒顶底 + 底部高饱和椭圆手电筒向上辉光」法则，
 * 兼顾高对比度文字可读性与官方质感。
 */
object SystemThemes {

    // 倒计时（官方沉稳深蓝灰 + 柔和钴蓝环）
    fun timerBlue(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#141923"),
        spotlightGlow = Color.parseColor("#3B82F6"),
        ambientWash = Color.parseColor("#1D2C44"),
        accentColor = Color.parseColor("#7AB3FF"),
        isMonochrome = false
    )

    // 闹钟响铃（官方暖琥珀暗顶 + 底部亮琥珀金光）
    fun timerAmber(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#1C140A"),
        spotlightGlow = Color.parseColor("#F59E0B"),
        ambientWash = Color.parseColor("#4A2F08"),
        accentColor = Color.parseColor("#FFD066"),
        isMonochrome = false
    )

    // 录音（官方暗绯红底 + 橙红光束）
    fun recorderCrimson(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#1A1012"),
        spotlightGlow = Color.parseColor("#E63946"),
        ambientWash = Color.parseColor("#4A161D"),
        accentColor = Color.parseColor("#FF6B78"),
        isMonochrome = false
    )

    // 通话（官方深翠黑底 + 翡翠绿光束）
    fun callEmerald(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#0D1914"),
        spotlightGlow = Color.parseColor("#1FD17D"),
        ambientWash = Color.parseColor("#103B28"),
        accentColor = Color.parseColor("#5AF0A8"),
        isMonochrome = false
    )

    // 快充（官方纯黑曜石 #0D0E11 + #3DF58C 亮绿）
    fun chargingAurora(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#0D0E11"),
        spotlightGlow = Color.parseColor("#3DF58C"),
        ambientWash = Color.parseColor("#0D2E1F"),
        accentColor = Color.parseColor("#3DF58C"),
        isMonochrome = false
    )

    // 打车 / 行程（滴滴/高德打车：深炭底 + 底部暖橙棕微光）
    fun rideHailingAmber(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#151417"),
        spotlightGlow = Color.parseColor("#F27A24"),
        ambientWash = Color.parseColor("#3B2212"),
        accentColor = Color.parseColor("#FFA65C"),
        isMonochrome = false
    )

    // 航旅 / 航班 / 高铁（深墨绿曜石 + 亮绿登机光束）
    fun flightEmerald(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#0E1711"),
        spotlightGlow = Color.parseColor("#31C457"),
        ambientWash = Color.parseColor("#133820"),
        accentColor = Color.parseColor("#6EE88E"),
        isMonochrome = false
    )

    // 导航（深蓝灰曜石 + 亮蓝/红转弯强调）
    fun navigationSlate(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#13171F"),
        spotlightGlow = Color.parseColor("#3E7BFA"),
        ambientWash = Color.parseColor("#1C2C4A"),
        accentColor = Color.parseColor("#7AA7FF"),
        isMonochrome = false
    )

    // 手电筒 / 系统轻量工具（银灰冷白光晕）
    fun systemSilver(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#17191F"),
        spotlightGlow = Color.parseColor("#9BA6B8"),
        ambientWash = Color.parseColor("#2A2F3A"),
        accentColor = Color.parseColor("#E6ECF5"),
        isMonochrome = true
    )

    // 菜鸟 / 快递取件（深蓝黑 + 科技钴蓝）
    fun expressCobalt(): IslandPalette = IslandPalette(
        baseColor = Color.parseColor("#0D1524"),
        spotlightGlow = Color.parseColor("#1A73FF"),
        ambientWash = Color.parseColor("#102B5C"),
        accentColor = Color.parseColor("#6FA8FF"),
        isMonochrome = false
    )

    fun forAppPackage(pkg: String?, fallback: IslandPalette): IslandPalette {
        val p = pkg?.lowercase().orEmpty()
        return when {
            // 社交
            p.contains("tencent.mm") -> IslandPalette( // 微信 · 翡翠青绿
                baseColor = Color.parseColor("#0E1B14"),
                spotlightGlow = Color.parseColor("#1FB560"),
                ambientWash = Color.parseColor("#123B24"),
                accentColor = Color.parseColor("#54E892"),
                isMonochrome = false
            )
            p.contains("tencent.mobileqq") -> IslandPalette( // QQ · 晴空湛蓝
                baseColor = Color.parseColor("#0E1724"),
                spotlightGlow = Color.parseColor("#2698F0"),
                ambientWash = Color.parseColor("#113152"),
                accentColor = Color.parseColor("#6EC2FF"),
                isMonochrome = false
            )
            p.contains("dingtalk") || p.contains("lark") || p.contains("feishu") -> IslandPalette( // 钉钉/飞书 · 靛青蓝
                baseColor = Color.parseColor("#0D1626"),
                spotlightGlow = Color.parseColor("#2979FF"),
                ambientWash = Color.parseColor("#112C59"),
                accentColor = Color.parseColor("#73A8FF"),
                isMonochrome = false
            )
            // 支付与出行
            p.contains("alipay") || p.contains("eg.android.alipay") -> IslandPalette( // 支付宝 · 科技蔚蓝
                baseColor = Color.parseColor("#0D1624"),
                spotlightGlow = Color.parseColor("#1677FF"),
                ambientWash = Color.parseColor("#112A52"),
                accentColor = Color.parseColor("#69A7FF"),
                isMonochrome = false
            )
            p.contains("didi") || p.contains("sdu.didi") || p.contains("t3go") || p.contains("caocao") -> rideHailingAmber()
            p.contains("autonavi") || p.contains("minimap") || p.contains("baidu.baidumap") || p.contains("tencent.map") -> navigationSlate()
            p.contains("umetrip") || p.contains("variflight") || p.contains("ctrip") || p.contains("qunar") || p.contains("12306") || p.contains("railway") -> flightEmerald()
            // 外卖与快递
            p.contains("meituan") || p.contains("sankuai") -> IslandPalette( // 美团 · 暖阳金黄
                baseColor = Color.parseColor("#1B150A"),
                spotlightGlow = Color.parseColor("#F5B000"),
                ambientWash = Color.parseColor("#4A3608"),
                accentColor = Color.parseColor("#FFD65C"),
                isMonochrome = false
            )
            p.contains("ele") -> IslandPalette( // 饿了么 · 冰川蔚蓝
                baseColor = Color.parseColor("#0C1824"),
                spotlightGlow = Color.parseColor("#009EFF"),
                ambientWash = Color.parseColor("#0B3252"),
                accentColor = Color.parseColor("#66C7FF"),
                isMonochrome = false
            )
            p.contains("cainiao") || p.contains("sfexpress") || p.contains("jtexpress") -> expressCobalt()
            p.contains("taobao") || p.contains("tmall") -> IslandPalette( // 淘宝 · 珊瑚橙
                baseColor = Color.parseColor("#1D120C"),
                spotlightGlow = Color.parseColor("#F26022"),
                ambientWash = Color.parseColor("#4D200E"),
                accentColor = Color.parseColor("#FF9261"),
                isMonochrome = false
            )
            p.contains("jingdong") || p.contains("jd.com") -> IslandPalette( // 京东 · 绯红
                baseColor = Color.parseColor("#1C1012"),
                spotlightGlow = Color.parseColor("#E62E3D"),
                ambientWash = Color.parseColor("#4A141A"),
                accentColor = Color.parseColor("#FF6E7A"),
                isMonochrome = false
            )
            // 系统核心场景
            p.contains("deskclock") || p.contains("clock") -> timerAmber()
            p.contains("soundrecorder") || p.contains("recorder") -> recorderCrimson()
            p.contains("incallui") || p.contains("telecom") || p.contains("dialer") -> callEmerald()
            p.contains("flashlight") || p.contains("torch") -> systemSilver()
            else -> fallback
        }
    }
}
