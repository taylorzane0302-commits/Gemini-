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
                    supportsFreeform = true,
                    lyricLine = "阳光穿过树梢的午后",
                    isPlaying = true,
                    positionMs = 105_000L,
                    durationMs = 236_000L,
                    palette = IslandPalette(
                        baseColor = Color.parseColor("#1E110B"),
                        spotlightGlow = Color.parseColor("#EB931E"),
                        ambientWash = Color.parseColor("#4D2410"),
                        accentColor = Color.parseColor("#FFD27D"),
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
                    supportsFreeform = true,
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
                    supportsFreeform = true,
                    lyricLine = "阳光穿过树梢的午后",
                    isPlaying = true,
                    positionMs = 105_000L,
                    durationMs = 236_000L,
                    palette = IslandPalette(
                        baseColor = Color.parseColor("#1E110B"),
                        spotlightGlow = Color.parseColor("#EB931E"),
                        ambientWash = Color.parseColor("#4D2410"),
                        accentColor = Color.parseColor("#FFD27D"),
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

        // 官方打车行程预览（距上车点 3.2公里 | 8分钟）
        binding.btnPreviewRide.setOnClickListener {
            IslandEventBus.triggerPreview(
                IslandState(
                    slotKey = "notif",
                    type = IslandType.NOTIFICATION,
                    title = "距上车点 3.2公里 | 8分钟",
                    subtitle = "京AXM2025 · 黑色SUV",
                    badgeText = "行程",
                    supportsFreeform = true,
                    palette = SystemThemes.rideHailingAmber()
                )
            )
        }

        // 官方航班值机预览（16:00 → 18:55）
        binding.btnPreviewFlight.setOnClickListener {
            IslandEventBus.triggerPreview(
                IslandState(
                    slotKey = "notif",
                    type = IslandType.NOTIFICATION,
                    title = "16:00 → 18:55  CA4186",
                    subtitle = "北京首都T3 · 登机口 A24",
                    badgeText = "航旅",
                    supportsFreeform = true,
                    palette = SystemThemes.flightEmerald()
                )
            )
        }

        // 官方冷光蓝色音乐预览（复刻 Night / Bella Lee）
        binding.btnPreviewBlueMusic.setOnClickListener {
            IslandEventBus.triggerPreview(
                IslandState(
                    type = IslandType.MUSIC,
                    title = "Night",
                    subtitle = "Bella Lee",
                    lyricLine = "In the quiet indigo glow",
                    supportsFreeform = true,
                    isPlaying = true,
                    positionMs = 105_000L,
                    durationMs = 236_000L,
                    palette = IslandPalette(
                        baseColor = Color.parseColor("#1D2030"),
                        spotlightGlow = Color.parseColor("#5468FF"),
                        ambientWash = Color.parseColor("#2A335C"),
                        accentColor = Color.parseColor("#98A8FF"),
                        isMonochrome = false
                    )
                )
            )
        }

        // 官方录音波形预览
        binding.btnPreviewRecord.setOnClickListener {
            IslandEventBus.triggerPreview(
                IslandState(
                    slotKey = "recorder",
                    type = IslandType.RECORDER,
                    title = "00:42",
                    subtitle = "正在录音",
                    badgeText = "录音",
                    isPlaying = true,
                    ringProgress = 0.72f,
                    supportsFreeform = false,
                    palette = SystemThemes.recorderCrimson()
                )
            )
        }
    }

    private fun bindConfigToUi() {
        syncSlidersFromConfig()

        binding.btnResetDefaults.setOnClickListener {
            config = IslandConfig()
            syncSlidersFromConfig()
            syncSwitchesFromConfig()
            saveAndBroadcast()
            Toast.makeText(this, "已恢复默认居中参数", Toast.LENGTH_SHORT).show()
        }

        val l = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                config = config.copy(
                    offsetXDp = binding.seekOffsetX.progress - 120,
                    topMarginDp = binding.seekTopMargin.progress,
                    collapsedWidthDp = 88 + binding.seekCollapsedW.progress,
                    collapsedHeightDp = 24 + binding.seekCollapsedH.progress,
                    expandedWidthDp = 260 + binding.seekExpandedW.progress,
                    expandedHeightDp = 140 + binding.seekExpandedH.progress,
                    cornerRadiusDp = 12 + binding.seekCornerR.progress,
                    splitGapDp = 2 + binding.seekSplitGap.progress,
                    glowIntensity = binding.seekGlow.progress / 100f,
                    springSpeed = 0.5f + binding.seekSpringSpeed.progress * 0.1f,
                    musicAutoExpandMs = (1500L + binding.seekAutoExpandMs.progress * 500L)
                )
                refreshLabels()
                saveAndBroadcast()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        listOf(
            binding.seekOffsetX, binding.seekTopMargin,
            binding.seekCollapsedW, binding.seekCollapsedH,
            binding.seekExpandedW, binding.seekExpandedH,
            binding.seekCornerR, binding.seekSplitGap,
            binding.seekGlow, binding.seekSpringSpeed, binding.seekAutoExpandMs
        ).forEach { it.setOnSeekBarChangeListener(l) }

        syncSwitchesFromConfig()
        binding.swAutoHide.setOnCheckedChangeListener { _, v -> config = config.copy(autoHideWhenIdle = v); saveAndBroadcast() }
        binding.swMusic.setOnCheckedChangeListener { _, v -> config = config.copy(enableMusic = v); saveAndBroadcast() }
        binding.swGradient.setOnCheckedChangeListener { _, v -> config = config.copy(enableThemeGradient = v); saveAndBroadcast() }
        binding.swAutoAvoid.setOnCheckedChangeListener { _, v -> config = config.copy(enableAutoAvoidStatusBar = v); saveAndBroadcast() }
        binding.swCharging.setOnCheckedChangeListener { _, v -> config = config.copy(enableCharging = v); saveAndBroadcast() }
        binding.swNotif.setOnCheckedChangeListener { _, v -> config = config.copy(enableNotification = v); saveAndBroadcast() }
        binding.swFreeform.setOnCheckedChangeListener { _, v -> config = config.copy(enablePullDownFreeform = v); saveAndBroadcast() }
    }

    private fun syncSlidersFromConfig() {
        binding.seekOffsetX.progress = (config.offsetXDp + 120).coerceIn(0, 240)
        binding.seekTopMargin.progress = config.topMarginDp.coerceIn(0, 48)
        binding.seekCollapsedW.progress = (config.collapsedWidthDp - 88).coerceIn(0, 172)
        binding.seekCollapsedH.progress = (config.collapsedHeightDp - 24).coerceIn(0, 24)
        binding.seekExpandedW.progress = (config.expandedWidthDp - 260).coerceIn(0, 124)
        binding.seekExpandedH.progress = (config.expandedHeightDp - 140).coerceIn(0, 100)
        binding.seekCornerR.progress = (config.cornerRadiusDp - 12).coerceIn(0, 32)
        binding.seekSplitGap.progress = (config.splitGapDp - 2).coerceIn(0, 14)
        binding.seekGlow.progress = (config.glowIntensity * 100).toInt().coerceIn(0, 100)
        binding.seekSpringSpeed.progress = ((config.springSpeed - 0.5f) / 0.1f).toInt().coerceIn(0, 15)
        binding.seekAutoExpandMs.progress = ((config.musicAutoExpandMs - 1500L) / 500L).toInt().coerceIn(0, 13)
        refreshLabels()
    }

    private fun syncSwitchesFromConfig() {
        binding.swAutoHide.isChecked = config.autoHideWhenIdle
        binding.swMusic.isChecked = config.enableMusic
        binding.swGradient.isChecked = config.enableThemeGradient
        binding.swAutoAvoid.isChecked = config.enableAutoAvoidStatusBar
        binding.swCharging.isChecked = config.enableCharging
        binding.swNotif.isChecked = config.enableNotification
        binding.swFreeform.isChecked = config.enablePullDownFreeform
    }

    private fun refreshLabels() {
        val xHint = when {
            config.offsetXDp == 0 -> "居中"
            config.offsetXDp < 0 -> "偏左"
            else -> "偏右"
        }
        binding.tvOffsetX.text = "横向位置 X 偏移: ${config.offsetXDp} dp（$xHint）"
        binding.tvTopMargin.text = "纵向位置 Y 距离: ${config.topMarginDp} dp"
        binding.tvCollapsedW.text = "收起宽度: ${config.collapsedWidthDp} dp"
        binding.tvCollapsedH.text = "收起高度: ${config.collapsedHeightDp} dp"
        binding.tvExpandedW.text = "展开宽度: ${config.expandedWidthDp} dp"
        binding.tvExpandedH.text = "展开高度: ${config.expandedHeightDp} dp"
        binding.tvCornerR.text = "圆角半径: ${config.cornerRadiusDp} dp"
        binding.tvSplitGap.text = "主副岛断开间距: ${config.splitGapDp} dp"
        binding.tvGlow.text = "底部弥散光晕强度: ${(config.glowIntensity * 100).toInt()}%"
        binding.tvSpringSpeed.text = "弹簧动画速度: ${String.format("%.1f", config.springSpeed)}x"
        binding.tvAutoExpandMs.text = "音乐自动展开时长: ${String.format("%.1f", config.musicAutoExpandMs / 1000f)} 秒"
    }

    private fun saveAndBroadcast() {
        IslandConfig.save(this, config)
        IslandEventBus.notifyConfigChanged(config)
    }
}
