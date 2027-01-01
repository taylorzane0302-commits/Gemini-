package com.misuperisland.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.misuperisland.app.core.ColorExtractor
import com.misuperisland.app.core.IslandEventBus
import com.misuperisland.app.core.SystemThemes
import com.misuperisland.app.service.IslandKeepAliveService
import com.misuperisland.app.databinding.ActivityMainBinding
import com.misuperisland.app.model.IslandConfig
import com.misuperisland.app.model.IslandPalette
import com.misuperisland.app.model.IslandState
import com.misuperisland.app.model.IslandType

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var config: IslandConfig

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        config = IslandConfig.load(this)
        IslandKeepAliveService.start(this)
        setupButtons()
        bindConfigToUi()
    }

    @SuppressLint("BatteryLife")
    private fun setupButtons() {
        binding.btnAccessibility.setOnClickListener {
            Toast.makeText(this, "请在列表中开启【小米超级岛 · 悬浮层】", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnNotification.setOnClickListener {
            Toast.makeText(this, "请授予【小米超级岛 · 通知与音乐】通知读取权限", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        binding.btnBattery.setOnClickListener {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } else {
                Toast.makeText(this, "已开启无限制后台运行", Toast.LENGTH_SHORT).show()
            }
        }

        // 暖色专辑预览（复刻图 4）
        binding.btnPreviewWarm.setOnClickListener {
            IslandEventBus.triggerPreview(
                IslandState(
                    type = IslandType.MUSIC,
                    title = "Chill",
                    subtitle = "Baby Tree",
                    lyricLine = "阳光穿过树梢的午后",
                    isPlaying = true,
                    positionMs = 105_000L,
                    durationMs = 236_000L,
                    palette = IslandPalette(
                        baseColor = Color.parseColor("#1D1917"),
                        spotlightGlow = Color.parseColor("#C78926"),
                        ambientWash = Color.parseColor("#4D2314"),
                        accentColor = Color.parseColor("#F4CE86"),
                        isMonochrome = false
                    )
                )
            )
        }

        // 黑白专辑预览（如阿黛尔《21》，不再误取红色）
        binding.btnPreviewMono.setOnClickListener {
            IslandEventBus.triggerPreview(
                IslandState(
                    type = IslandType.MUSIC,
                    title = "One And Only",
                    subtitle = "Adele",
                    lyricLine = "I dare you to let me be your one and only",
                    isPlaying = true,
                    positionMs = 132_000L,
                    durationMs = 348_000L,
                    palette = ColorExtractor.neutralSlatePalette(brightBias = 0.45f)
                )
            )
        }

        // 纯黑快充岛预览（复刻图 5）
        binding.btnPreviewCharge.setOnClickListener {
            IslandEventBus.triggerPreview(
                IslandState(
                    type = IslandType.CHARGING,
                    title = "33W",
                    subtitle = "86%",
                    batteryLevel = 86,
                    chargingWatts = 33,
                    isFastCharging = true
                )
            )
        }

        // 一键预览「主岛 + 内切分副岛」（音乐 + 倒计时同时上岛）
        binding.btnPreviewCall.setOnClickListener {
            IslandEventBus.updateState(
                IslandState(
                    slotKey = "music",
                    type = IslandType.MUSIC,
                    title = "Chill",
                    subtitle = "Baby Tree",
                    lyricLine = "阳光穿过树梢的午后",
                    isPlaying = true,
                    positionMs = 105_000L,
                    durationMs = 236_000L,
                    palette = IslandPalette(
                        baseColor = Color.parseColor("#1D1917"),
                        spotlightGlow = Color.parseColor("#C78926"),
                        ambientWash = Color.parseColor("#4D2314"),
                        accentColor = Color.parseColor("#F4CE86"),
                        isMonochrome = false
                    )
                )
            )
            IslandEventBus.triggerPreview(
                IslandState(
                    slotKey = "timer",
                    type = IslandType.TIMER,
                    title = "04:58",
                    subtitle = "倒计时进行中 · 轻点右侧切回音乐",
                    badgeText = "计时",
                    ringProgress = 0.68f,
                    palette = SystemThemes.timerAmber()
                )
            )
        }
    }

    private fun bindConfigToUi() {
        binding.seekCollapsedW.progress = (config.collapsedWidthDp - 100).coerceIn(0, 160)
        binding.seekCollapsedH.progress = (config.collapsedHeightDp - 26).coerceIn(0, 20)
        binding.seekExpandedW.progress = (config.expandedWidthDp - 280).coerceIn(0, 110)
        binding.seekExpandedH.progress = (config.expandedHeightDp - 120).coerceIn(0, 90)
        binding.seekCornerR.progress = (config.cornerRadiusDp - 12).coerceIn(0, 30)
        binding.seekTopMargin.progress = config.topMarginDp.coerceIn(0, 40)
        binding.seekGlow.progress = (config.glowIntensity * 100).toInt().coerceIn(0, 100)
        refreshLabels()

        val l = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                config = config.copy(
                    collapsedWidthDp = 100 + binding.seekCollapsedW.progress,
                    collapsedHeightDp = 26 + binding.seekCollapsedH.progress,
                    expandedWidthDp = 280 + binding.seekExpandedW.progress,
                    expandedHeightDp = 120 + binding.seekExpandedH.progress,
                    cornerRadiusDp = 12 + binding.seekCornerR.progress,
                    topMarginDp = binding.seekTopMargin.progress,
                    glowIntensity = binding.seekGlow.progress / 100f
                )
                refreshLabels()
                saveAndBroadcast()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        listOf(
            binding.seekCollapsedW, binding.seekCollapsedH,
            binding.seekExpandedW, binding.seekExpandedH,
            binding.seekCornerR, binding.seekTopMargin, binding.seekGlow
        ).forEach { it.setOnSeekBarChangeListener(l) }

        binding.swAutoHide.isChecked = config.autoHideWhenIdle
        binding.swMusic.isChecked = config.enableMusic
        binding.swGradient.isChecked = config.enableThemeGradient
        binding.swBlur.isChecked = config.enableCrossWindowBlur
        binding.swAutoAvoid.isChecked = config.enableAutoAvoidStatusBar
        binding.swCharging.isChecked = config.enableCharging
        binding.swNotif.isChecked = config.enableNotification
        binding.swFreeform.isChecked = config.enablePullDownFreeform

        binding.swAutoHide.setOnCheckedChangeListener { _, v -> config = config.copy(autoHideWhenIdle = v); saveAndBroadcast() }
        binding.swMusic.setOnCheckedChangeListener { _, v -> config = config.copy(enableMusic = v); saveAndBroadcast() }
        binding.swGradient.setOnCheckedChangeListener { _, v -> config = config.copy(enableThemeGradient = v); saveAndBroadcast() }
        binding.swBlur.setOnCheckedChangeListener { _, v -> config = config.copy(enableCrossWindowBlur = v); saveAndBroadcast() }
        binding.swAutoAvoid.setOnCheckedChangeListener { _, v -> config = config.copy(enableAutoAvoidStatusBar = v); saveAndBroadcast() }
        binding.swCharging.setOnCheckedChangeListener { _, v -> config = config.copy(enableCharging = v); saveAndBroadcast() }
        binding.swNotif.setOnCheckedChangeListener { _, v -> config = config.copy(enableNotification = v); saveAndBroadcast() }
        binding.swFreeform.setOnCheckedChangeListener { _, v -> config = config.copy(enablePullDownFreeform = v); saveAndBroadcast() }
    }

    private fun refreshLabels() {
        binding.tvCollapsedW.text = "收起宽度: ${config.collapsedWidthDp} dp"
        binding.tvCollapsedH.text = "收起高度: ${config.collapsedHeightDp} dp"
        binding.tvExpandedW.text = "展开宽度: ${config.expandedWidthDp} dp"
        binding.tvExpandedH.text = "展开高度: ${config.expandedHeightDp} dp"
        binding.tvCornerR.text = "圆角半径: ${config.cornerRadiusDp} dp"
        binding.tvTopMargin.text = "顶部距离 Y: ${config.topMarginDp} dp"
        binding.tvGlow.text = "底部手电筒光晕强度: ${(config.glowIntensity * 100).toInt()}%"
    }

    private fun saveAndBroadcast() {
        IslandConfig.save(this, config)
        IslandEventBus.notifyConfigChanged(config)
    }
}
