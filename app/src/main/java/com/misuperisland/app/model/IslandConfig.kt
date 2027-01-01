package com.misuperisland.app.model

import android.content.Context
import android.content.SharedPreferences

/**
 * 超级岛外观与交互配置（v2：默认 100% 纯色不透明，完全复刻小米澎湃 OS 超级岛质感）
 */
data class IslandConfig(
    val collapsedWidthDp: Int = 132,
    val collapsedHeightDp: Int = 32,
    val expandedWidthDp: Int = 356,
    val expandedHeightDp: Int = 188,
    val cornerRadiusDp: Int = 30,
    val topMarginDp: Int = 5,
    val offsetXDp: Int = 0,
    val glowIntensity: Float = 0.72f,    // 底部手电筒打光渐变强度
    val springSpeed: Float = 1.0f,
    val musicAutoExpandMs: Long = 3800L,
    val autoHideWhenIdle: Boolean = true,
    val enableMusic: Boolean = true,
    val enableCharging: Boolean = true,
    val enableNotification: Boolean = true,
    val enablePullDownFreeform: Boolean = true,
    val enableThemeGradient: Boolean = true,
    val enableCrossWindowBlur: Boolean = false,
    val enableAutoAvoidStatusBar: Boolean = true
) {
    companion object {
        private const val PREF_NAME = "mi_super_island_prefs_v11_1"

        fun load(context: Context): IslandConfig {
            val sp: SharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return IslandConfig(
                collapsedWidthDp = sp.getInt("collapsed_w", 132),
                collapsedHeightDp = sp.getInt("collapsed_h", 32),
                expandedWidthDp = sp.getInt("expanded_w", 356),
                expandedHeightDp = sp.getInt("expanded_h", 188),
                cornerRadiusDp = sp.getInt("corner_r", 30),
                topMarginDp = sp.getInt("top_margin", 5),
                offsetXDp = sp.getInt("offset_x", 0),
                glowIntensity = sp.getFloat("glow_intensity", 0.72f),
                springSpeed = sp.getFloat("spring_speed", 1.0f),
                musicAutoExpandMs = sp.getLong("music_expand_ms", 3800L),
                autoHideWhenIdle = sp.getBoolean("auto_hide", true),
                enableMusic = sp.getBoolean("enable_music", true),
                enableCharging = sp.getBoolean("enable_charging", true),
                enableNotification = sp.getBoolean("enable_notif", true),
                enablePullDownFreeform = sp.getBoolean("enable_freeform", true),
                enableThemeGradient = sp.getBoolean("enable_gradient", true),
                enableCrossWindowBlur = sp.getBoolean("enable_blur", false),
                enableAutoAvoidStatusBar = sp.getBoolean("enable_auto_avoid", true)
            )
        }

        fun save(context: Context, cfg: IslandConfig) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().apply {
                putInt("collapsed_w", cfg.collapsedWidthDp)
                putInt("collapsed_h", cfg.collapsedHeightDp)
                putInt("expanded_w", cfg.expandedWidthDp)
                putInt("expanded_h", cfg.expandedHeightDp)
                putInt("corner_r", cfg.cornerRadiusDp)
                putInt("top_margin", cfg.topMarginDp)
                putInt("offset_x", cfg.offsetXDp)
                putFloat("glow_intensity", cfg.glowIntensity)
                putFloat("spring_speed", cfg.springSpeed)
                putLong("music_expand_ms", cfg.musicAutoExpandMs)
                putBoolean("auto_hide", cfg.autoHideWhenIdle)
                putBoolean("enable_music", cfg.enableMusic)
                putBoolean("enable_charging", cfg.enableCharging)
                putBoolean("enable_notif", cfg.enableNotification)
                putBoolean("enable_freeform", cfg.enablePullDownFreeform)
                putBoolean("enable_gradient", cfg.enableThemeGradient)
                putBoolean("enable_blur", cfg.enableCrossWindowBlur)
                putBoolean("enable_auto_avoid", cfg.enableAutoAvoidStatusBar)
                apply()
            }
        }
    }
}
