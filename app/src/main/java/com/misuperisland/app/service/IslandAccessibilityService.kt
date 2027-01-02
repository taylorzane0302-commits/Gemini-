package com.misuperisland.app.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.misuperisland.app.core.FreeformLauncher
import com.misuperisland.app.core.IslandEventBus
import com.misuperisland.app.core.LrcFetcher
import com.misuperisland.app.core.StatusBarBoundsDetector
import com.misuperisland.app.model.IslandConfig
import com.misuperisland.app.model.IslandState
import com.misuperisland.app.model.IslandType
import com.misuperisland.app.ui.SuperIslandView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 无障碍悬浮层服务（v5）：
 * - 单一居中 WindowManager 悬浮窗，内部动态切分主副岛，彻底杜绝遮挡状态栏 Wi-Fi / 信号 / 电量；
 * - 倒计时/通知/充电到期时精准调用 removeSlot(slotKey)，自动晋升下一个活跃岛或彻底隐藏，杜绝孤儿残留。
 */
class IslandAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private var islandView: SuperIslandView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var config: IslandConfig = IslandConfig()
    private var lastTrackKey: String = ""
    private var wasCharging = false

    private val IDLE_COLLAPSE_MS = 4000L
    private val IDLE_HIDE_AFTER_COLLAPSE_MS = 3200L
    private val SECONDARY_DWELL_MS = 6500L
    private var lastSecondaryKey: String = ""

    private val secondaryExpireRunnable = Runnable {
        val sec = IslandEventBus.secondaryState.value ?: return@Runnable
        val canAutoExpire = when (sec.type) {
            IslandType.CALL_OR_SYSTEM, IslandType.RECORDER -> false
            IslandType.TIMER -> !sec.isAlarmRinging
            else -> true
        }
        if (canAutoExpire) {
            IslandEventBus.removeSlot(sec.slotKey)
        }
    }

    private val autoCollapseRunnable = Runnable {
        val view = islandView ?: return@Runnable
        if (view.isExpanded) {
            view.setExpanded(false)
            scheduleHideIfNotEssential()
        }
    }

    private val autoHideRunnable = Runnable {
        val cur = IslandEventBus.state.value
        if (shouldAutoHideState(cur)) {
            IslandEventBus.removeSlot(cur.slotKey)
        }
    }

    private val statusBarScanRunnable = object : Runnable {
        override fun run() {
            val view = islandView
            if (config.enableAutoAvoidStatusBar && view != null && view.visibility == View.VISIBLE && !view.isExpanded) {
                triggerStatusBarScan(force = false)
                mainHandler.postDelayed(this, 10_000L)
            }
        }
    }

    private fun triggerStatusBarScan(force: Boolean) {
        if (!config.enableAutoAvoidStatusBar) return
        val res = StatusBarBoundsDetector.detectIfDue(this, force = force) ?: return
        islandView?.updateMeasuredSafeWidth(res.safeWidthPx, res.isLiveMeasured)
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            val view = islandView
            val st = IslandEventBus.state.value
            if (view != null && view.visibility == View.VISIBLE && view.isExpanded && st.type == IslandType.MUSIC && st.isPlaying) {
                val elapsed = (System.currentTimeMillis() - st.timestamp).coerceAtLeast(0L)
                val curr = (st.positionMs + elapsed).coerceAtMost(st.durationMs)
                view.updateProgressUi(curr, st.durationMs)
                // 若当前没有蓝牙实时歌词，使用 LRCLIB 时间轴精准同步每一句 .lrc 歌词
                if (!st.isLiveBtLyric) {
                    val (lrcKey, cues) = IslandEventBus.syncedLyrics.value
                    if (lrcKey == st.lrcKey && cues.isNotEmpty()) {
                        val active = LrcFetcher.findActiveCue(cues, curr)
                        if (active != null) {
                            view.updateSyncedLyric(active.text, active.durationMs)
                        }
                    }
                }
                mainHandler.postDelayed(this, 500L)
            }
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!config.enableCharging) return
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val pct = if (scale > 0) (level * 100 / scale) else level
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val isFast = plugged == BatteryManager.BATTERY_PLUGGED_AC

            var estWatts = 0
            try {
                val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
                val currentUa = abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4000)
                estWatts = ((currentUa / 1_000_000.0) * (voltageMv / 1000.0)).toInt().coerceIn(5, 90)
            } catch (_: Throwable) {
            }

            if (isCharging && !wasCharging) {
                val watts = if (estWatts > 0) estWatts else if (isFast) 33 else 10
                IslandEventBus.updateState(
                    IslandState(
                        slotKey = "charging",
                        type = IslandType.CHARGING,
                        title = "${watts}W",
                        subtitle = "$pct%",
                        batteryLevel = pct,
                        chargingWatts = watts,
                        isFastCharging = isFast
                    )
                )
            } else if (!isCharging && wasCharging) {
                IslandEventBus.removeSlot("charging")
            }
            wasCharging = isCharging
        }
    }

    private fun shouldAutoHideState(st: IslandState): Boolean {
        if (!config.autoHideWhenIdle) return false
        return when (st.type) {
            IslandType.MUSIC -> !st.isPlaying
            IslandType.TIMER -> !st.isAlarmRinging // 即将响铃/非响铃提醒超时自动收起，不再无限驻留遮挡
            IslandType.CALL_OR_SYSTEM, IslandType.RECORDER -> false
            IslandType.CHARGING, IslandType.NOTIFICATION, IslandType.IDLE -> true
        }
    }

    private fun scheduleCollapseTimer() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.removeCallbacks(autoHideRunnable)
        val delay = if (IslandEventBus.state.value.type == IslandType.MUSIC) config.musicAutoExpandMs else IDLE_COLLAPSE_MS
        mainHandler.postDelayed(autoCollapseRunnable, delay)
    }

    private fun scheduleHideIfNotEssential() {
        mainHandler.removeCallbacks(autoHideRunnable)
        if (shouldAutoHideState(IslandEventBus.state.value)) {
            mainHandler.postDelayed(autoHideRunnable, IDLE_HIDE_AFTER_COLLAPSE_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        config = IslandConfig.load(this)
        IslandKeepAliveService.start(this)
        createOverlay()

        try {
            registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
        }

        serviceScope.launch {
            IslandEventBus.configChanged.collectLatest { newCfg ->
                config = newCfg
                islandView?.applyConfig(newCfg)
                updateWindowPosition()
            }
        }
        serviceScope.launch {
            IslandEventBus.state.collectLatest { state ->
                handleStateUpdate(state)
            }
        }
        serviceScope.launch {
            IslandEventBus.secondaryState.collectLatest { sec ->
                islandView?.bindSecondary(sec)
                val newKey = if (sec != null && sec.type != IslandType.IDLE) "${sec.slotKey}|${sec.title}" else ""
                if (newKey != lastSecondaryKey) {
                    lastSecondaryKey = newKey
                    mainHandler.removeCallbacks(secondaryExpireRunnable)
                    if (sec != null && sec.type != IslandType.IDLE) {
                        val canExpire = when (sec.type) {
                            IslandType.CALL_OR_SYSTEM, IslandType.RECORDER -> false
                            IslandType.TIMER -> !sec.isAlarmRinging
                            else -> true
                        }
                        if (canExpire) {
                            mainHandler.postDelayed(secondaryExpireRunnable, SECONDARY_DWELL_MS)
                        }
                    }
                }
            }
        }
        serviceScope.launch {
            IslandEventBus.previewTrigger.collectLatest { preview ->
                handleStateUpdate(preview, isPreview = true)
            }
        }
        serviceScope.launch {
            IslandEventBus.syncedLyrics.collectLatest { (key, cues) ->
                val st = IslandEventBus.state.value
                val view = islandView ?: return@collectLatest
                if (st.type == IslandType.MUSIC && !st.isLiveBtLyric && key == st.lrcKey && cues.isNotEmpty()) {
                    val elapsed = (System.currentTimeMillis() - st.timestamp).coerceAtLeast(0L)
                    val curr = (st.positionMs + elapsed).coerceAtMost(st.durationMs)
                    val active = LrcFetcher.findActiveCue(cues, curr)
                    if (active != null) {
                        view.updateSyncedLyric(active.text, active.durationMs)
                    }
                }
            }
        }
    }

    private fun createOverlay() {
        val view = SuperIslandView(
            context = this,
            onWindowBoundsNeeded = { w, h ->
                val lp = layoutParams ?: return@SuperIslandView
                val targetX = dp(config.offsetXDp)
                val targetY = dp(config.topMarginDp)
                if (lp.width != w || lp.height != h || lp.x != targetX || lp.y != targetY ||
                    lp.gravity != (Gravity.TOP or Gravity.CENTER_HORIZONTAL)) {
                    lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    lp.width = w
                    lp.height = h
                    lp.x = targetX
                    lp.y = targetY
                    safeUpdateLayout()
                }
            },
            onPullDownFreeform = { state ->
                // 先瞬间收起释放窗口与动画资源，避免 HyperOS 1.0 双动画叠加卡顿
                islandView?.collapseInstant()
                FreeformLauncher.openInFreeform(this, state.packageName, state.contentIntent)
                scheduleHideIfNotEssential()
            },
            onDismissRequested = { state ->
                try {
                    state.dismissIntent?.send()
                } catch (_: Throwable) {}
                IslandEventBus.removeSlot(state.slotKey)
            },
            onOpenContent = { state ->
                // 先立即拉起目标应用（零等待），再收起/移除超级岛
                FreeformLauncher.openDirectly(this, state.packageName, state.contentIntent)
                if (state.type == IslandType.NOTIFICATION) {
                    IslandEventBus.removeSlot(state.slotKey)
                } else {
                    islandView?.collapseInstant()
                }
            },
            onSwapSecondary = {
                IslandEventBus.swapPrimaryAndSecondary()
            },
            onUserInteracted = { expandedNow ->
                if (expandedNow) {
                    scheduleCollapseTimer()
                    mainHandler.removeCallbacks(progressTicker)
                    if (IslandEventBus.state.value.type == IslandType.MUSIC && IslandEventBus.state.value.isPlaying) {
                        mainHandler.post(progressTicker)
                    }
                } else {
                    mainHandler.removeCallbacks(autoCollapseRunnable)
                    mainHandler.removeCallbacks(progressTicker)
                    triggerStatusBarScan(force = false)
                    mainHandler.removeCallbacks(statusBarScanRunnable)
                    mainHandler.postDelayed(statusBarScanRunnable, 10_000L)
                    scheduleHideIfNotEssential()
                }
            }
        )

        val lp = WindowManager.LayoutParams(
            dp(config.collapsedWidthDp),
            dp(config.collapsedHeightDp),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = dp(config.offsetXDp)
            y = dp(config.topMarginDp)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        islandView = view
        layoutParams = lp
        view.visibility = View.GONE
        view.alpha = 0f
        try {
            windowManager.addView(view, lp)
        } catch (_: Throwable) {
        }
    }

    private fun handleStateUpdate(state: IslandState, isPreview: Boolean = false) {
        val view = islandView ?: return
        mainHandler.removeCallbacks(autoHideRunnable)
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.removeCallbacks(progressTicker)

        if (state.type == IslandType.IDLE) {
            hideIslandSmoothly()
            return
        }

        view.bindState(state)
        view.bindSecondary(IslandEventBus.secondaryState.value)
        if (!view.isExpanded && config.enableAutoAvoidStatusBar) {
            triggerStatusBarScan(force = true)
        }
        showIslandSmoothly()

        when (state.type) {
            IslandType.MUSIC -> {
                val trackKey = "${state.title}|${state.subtitle}"
                lastTrackKey = trackKey
                if (isPreview) {
                    mainHandler.postDelayed({
                        view.setExpanded(true)
                        mainHandler.post(progressTicker)
                        scheduleCollapseTimer()
                    }, 100L)
                } else if (view.isExpanded && state.isPlaying) {
                    // 已展开时切歌：保持展开态优雅原地交叉淡变，不收回不重弹！
                    mainHandler.post(progressTicker)
                    scheduleCollapseTimer()
                } else if (!state.isPlaying) {
                    // 收起且暂停时按空闲计时处理；切歌播放中保持收起不自动展开
                    scheduleHideIfNotEssential()
                }
            }
            IslandType.CHARGING -> {
                mainHandler.postDelayed(autoHideRunnable, 4000L)
            }
            IslandType.CALL_OR_SYSTEM, IslandType.TIMER, IslandType.RECORDER, IslandType.NOTIFICATION -> {
                mainHandler.postDelayed({
                    view.setExpanded(true)
                    scheduleCollapseTimer()
                }, 100L)
            }
            IslandType.IDLE -> Unit
        }
    }

    private fun showIslandSmoothly() {
        val view = islandView ?: return
        if (view.visibility != View.VISIBLE) {
            layoutParams?.let { lp ->
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                safeUpdateLayout()
            }
            view.visibility = View.VISIBLE
            view.translationY = -dp(24).toFloat()
            view.scaleX = 0.72f
            view.scaleY = 0.72f
            view.alpha = 0f
            view.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(260L)
                .start()
        }
    }

    private fun hideIslandSmoothly() {
        val view = islandView ?: return
        if (view.visibility == View.GONE) return
        mainHandler.removeCallbacks(progressTicker)
        mainHandler.removeCallbacks(autoCollapseRunnable)
        mainHandler.removeCallbacks(autoHideRunnable)
        view.setExpanded(false)
        view.animate()
            .translationY(-dp(20).toFloat())
            .scaleX(0.68f)
            .scaleY(0.68f)
            .alpha(0f)
            .setDuration(210L)
            .withEndAction {
                view.visibility = View.GONE
                val lp = layoutParams
                if (lp != null) {
                    lp.width = dp(config.collapsedWidthDp)
                    lp.height = dp(config.collapsedHeightDp)
                    lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    safeUpdateLayout()
                }
            }
            .start()
    }

    private fun updateWindowPosition() {
        val lp = layoutParams ?: return
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.x = dp(config.offsetXDp)
        lp.y = dp(config.topMarginDp)
        safeUpdateLayout()
    }

    private fun safeUpdateLayout() {
        val v = islandView ?: return
        val lp = layoutParams ?: return
        if (v.isAttachedToWindow) {
            try {
                windowManager.updateViewLayout(v, lp)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val view = islandView
            if (config.enableAutoAvoidStatusBar && view != null && view.visibility == View.VISIBLE && !view.isExpanded) {
                triggerStatusBarScan(force = false)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (config.enableAutoAvoidStatusBar) {
            mainHandler.postDelayed({ triggerStatusBarScan(force = true) }, 160L)
        }
    }
    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Throwable) {
        }
        islandView?.let {
            if (it.isAttachedToWindow) {
                try {
                    windowManager.removeView(it)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()
}
