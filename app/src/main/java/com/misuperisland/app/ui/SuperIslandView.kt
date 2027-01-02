package com.misuperisland.app.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.misuperisland.app.R
import com.misuperisland.app.core.IslandEventBus
import com.misuperisland.app.core.MediaCommand
import com.misuperisland.app.core.SystemThemes
import com.misuperisland.app.model.IslandConfig
import com.misuperisland.app.model.IslandPalette
import com.misuperisland.app.model.IslandState
import com.misuperisland.app.model.IslandType
import kotlin.math.abs
import kotlin.math.max

/**
 * 小米澎湃 OS 超级岛渲染引擎 v6（90Hz 零掉帧 + 不透明高光陶瓷玻璃质感）：
 * - 动画期间绝不逐帧调用 WindowManager.updateViewLayout()，仅在 GPU 内重绘居中胶囊裁切区域，
 *   收起完成后才一次性收缩窗口触控区域，连点展开/收起丝滑跟手不掉帧。
 * - 100% 不透明深色陶瓷基底 + 顶部柔亮高光反光层 + 上亮下暗精细镜面描边 + 底部主题色向上打光。
 * - 同一居中胶囊内切分「主岛 | 副岛微标」，绝不遮挡状态栏时钟/信号/Wi-Fi/电量。
 */
class SuperIslandView(
    context: Context,
    private val onWindowBoundsNeeded: (widthPx: Int, heightPx: Int) -> Unit,
    private val onPullDownFreeform: (IslandState) -> Unit,
    private val onDismissRequested: (IslandState) -> Unit,
    private val onOpenContent: (IslandState) -> Unit = {},
    private val onSwapSecondary: () -> Unit = {},
    private val onUserInteracted: (isExpanded: Boolean) -> Unit = {}
) : FrameLayout(context) {

    var config: IslandConfig = IslandConfig.load(context)
        private set

    private var currentState: IslandState = IslandState()
    private var secondaryState: IslandState? = null
    var isExpanded: Boolean = false
        private set

    private var animWidthPx: Float = dp(config.collapsedWidthDp).toFloat()
    private var animHeightPx: Float = dp(config.collapsedHeightDp).toFloat()
    private var animRadiusPx: Float = dp(config.collapsedHeightDp) / 2f

    private var curBaseColor = Color.parseColor("#18191E")
    private var curSpotColor = Color.parseColor("#4C515C")
    private var curAmbientColor = Color.parseColor("#2A2C33")
    private var curAccentColor = Color.parseColor("#E6E8EE")
    private var colorAnimator: ValueAnimator? = null
    private val argb = ArgbEvaluator()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(1.05f)
    }
    private val clipPath = Path()
    private val capsuleRect = RectF()
    private val contentWrap = FrameLayout(context)

    // 收起态布局（内部自带副岛切分）
    private val collapsedRow = LinearLayout(context)
    private val collapsedLeftIcon = ImageView(context)
    private val collapsedTitle = TextView(context)
    private val collapsedChargeRight = LinearLayout(context)
    private val collapsedChargePct = TextView(context)
    private val collapsedChargeBolt = ImageView(context)
    private val collapsedBars = AudioBarsView(context)
    private val splitDivider = View(context)
    private val secondaryMiniImg = ImageView(context)

    // 展开态 — 音乐官方样式
    private val expandedMusicRoot = LinearLayout(context)
    private val musicCoverWrap = FrameLayout(context)
    private val musicCoverImg = ImageView(context)
    private val musicAppBadge = ImageView(context)
    private val musicTitle = TextView(context)
    private val musicLyricScroll = ScrollingLyricView(context)
    private val pullHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pullHandleRect = RectF()
    private var pullOffsetY = 0f
    private val musicArtist = TextView(context)
    private val musicCastBtn = ImageButton(context)
    private val btnLyric = TextView(context)
    private val btnPrev = ImageButton(context)
    private val btnPlayPause = ImageButton(context)
    private val btnNext = ImageButton(context)
    private val btnLike = ImageButton(context)
    private val tvTimeCurr = TextView(context)
    private val tvTimeTotal = TextView(context)
    private val musicSeekBar = MusicSeekBarView(context) { ratio ->
        val dur = currentState.durationMs
        if (dur > 0) {
            val targetMs = (dur * ratio).toLong()
            currentState = currentState.copy(positionMs = targetMs)
            tvTimeCurr.text = formatTime(targetMs)
            IslandEventBus.sendSeekTo(targetMs)
        }
        onUserInteracted(isExpanded)
    }
    private var showLyrics = false
    private var lastBoundLrcKey: String = ""
    private var lastTrackVisualKey: String = ""
    private val glowMatrix = Matrix()
    private var syncedLrcLine: String = ""
    private var syncedLrcDurMs: Long = 3600L
    private var measuredSafeWidthPx: Float? = null
    private var isLiveAvoidMeasured: Boolean = false
    private var isLikedLocal = false
    private var optimisticPlaying = false

    // 展开态 — 系统/倒计时/录音/来电/通知样式
    private val expandedSystemRoot = LinearLayout(context)
    private val sysAvatarWrap = FrameLayout(context)
    private val sysAvatarImg = ImageView(context)
    private val sysAppBadge = ImageView(context)
    private val sysTitle = TextView(context)
    private val sysBadge = TextView(context)
    private val sysSubtitle = TextView(context)
    private val sysRingBtn = CircularRingPauseButton(context)
    private val sysCloseBtn = ImageButton(context)

    // 持久复用的 SpringAnimation（连点时直接 animateToFinalPosition，保留惯性绝不闪断）
    private val widthSpring: SpringAnimation
    private val heightSpring: SpringAnimation
    private val radiusSpring: SpringAnimation
    private var activeSpringCount = 0

    private var downY = 0f
    private var downX = 0f
    private var gestureHandled = false

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!isPointInCapsule(e.x, e.y)) return false
            if (currentState.type == IslandType.CHARGING) return true
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            // 如果当前是收起且有副岛，按真实绘制坐标判断是否点在右侧独立圆岛区域
            val sec = secondaryState
            if (!isExpanded && sec != null && sec.type != IslandType.IDLE) {
                val gapPx = dpF(config.splitGapDp.coerceIn(2, 16).toFloat())
                val capRight = (width + animWidthPx) / 2f
                val subLeft = capRight - animHeightPx - gapPx * 0.5f
                if (e.x >= subLeft) {
                    if (sec.type == IslandType.TIMER || sec.isAlarmRinging || sec.dismissIntent != null) {
                        // 闹钟/倒计时副岛：直接触发关闭动作，无需先展开
                        onDismissRequested(sec)
                    } else {
                        onSwapSecondary()
                    }
                    return true
                }
            }
            if (isExpanded && currentState.type != IslandType.MUSIC) {
                onOpenContent(currentState)
                return true
            }
            toggleExpanded()
            return true
        }
    })

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false

        buildCollapsedUi()
        buildExpandedMusicUi()
        buildExpandedSystemUi()

        contentWrap.addView(collapsedRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        contentWrap.addView(expandedMusicRoot, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        contentWrap.addView(expandedSystemRoot, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(contentWrap, LayoutParams(animWidthPx.toInt(), animHeightPx.toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        expandedMusicRoot.alpha = 0f
        expandedMusicRoot.visibility = View.INVISIBLE
        expandedSystemRoot.alpha = 0f
        expandedSystemRoot.visibility = View.INVISIBLE

        val endListener = androidx.dynamicanimation.animation.DynamicAnimation.OnAnimationEndListener { _, _, _, _ ->
            activeSpringCount = (activeSpringCount - 1).coerceAtLeast(0)
            val allStopped = !widthSpring.isRunning && !heightSpring.isRunning && !radiusSpring.isRunning
            if (activeSpringCount == 0 && allStopped && !isExpanded) {
                val (tw, th, _) = targetMetrics(false)
                // 二次确认胶囊实际尺寸已收回到目标尺寸内，彻底杜绝提前缩窗挤偏
                animWidthPx = tw
                animHeightPx = th
                animRadiusPx = (th / 2f)
                syncContentWrapSize()
                invalidate()
                onWindowBoundsNeeded(tw.toInt(), th.toInt())
            }
        }

        widthSpring = SpringAnimation(this, object : FloatPropertyCompat<SuperIslandView>("capW") {
            override fun getValue(v: SuperIslandView): Float = v.animWidthPx
            override fun setValue(v: SuperIslandView, value: Float) {
                v.animWidthPx = value
                v.syncContentWrapSize()
                v.invalidate()
            }
        }).apply { addEndListener(endListener) }

        heightSpring = SpringAnimation(this, object : FloatPropertyCompat<SuperIslandView>("capH") {
            override fun getValue(v: SuperIslandView): Float = v.animHeightPx
            override fun setValue(v: SuperIslandView, value: Float) {
                v.animHeightPx = value
                v.syncContentWrapSize()
                v.invalidate()
            }
        }).apply { addEndListener(endListener) }

        radiusSpring = SpringAnimation(this, object : FloatPropertyCompat<SuperIslandView>("capR") {
            override fun getValue(v: SuperIslandView): Float = v.animRadiusPx
            override fun setValue(v: SuperIslandView, value: Float) {
                v.animRadiusPx = value
                v.invalidate()
            }
        }).apply { addEndListener(endListener) }
    }

    private fun syncContentWrapSize() {
        val lp = contentWrap.layoutParams as LayoutParams
        val iw = animWidthPx.toInt().coerceAtLeast(1)
        val ih = animHeightPx.toInt().coerceAtLeast(1)
        if (lp.width != iw || lp.height != ih) {
            lp.width = iw
            lp.height = ih
            contentWrap.layoutParams = lp
        }
    }

    private fun applyRoundedOutline(view: View, radiusDp: Float) {
        val r = dpF(radiusDp)
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, r)
            }
        }
        view.clipToOutline = true
    }

    private fun bounceClick(v: View) {
        v.animate().cancel()
        v.scaleX = 0.86f
        v.scaleY = 0.86f
        v.animate().scaleX(1f).scaleY(1f).setDuration(170L).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun buildCollapsedUi() {
        collapsedRow.orientation = LinearLayout.HORIZONTAL
        collapsedRow.gravity = Gravity.CENTER_VERTICAL
        collapsedRow.setPadding(dp(10), 0, dp(10), 0)

        collapsedLeftIcon.scaleType = ImageView.ScaleType.CENTER_CROP
        applyRoundedOutline(collapsedLeftIcon, 5.5f)
        collapsedRow.addView(collapsedLeftIcon, LinearLayout.LayoutParams(dp(22), dp(22)).apply {
            marginEnd = dp(7)
        })

        collapsedTitle.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        collapsedRow.addView(collapsedTitle, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        collapsedChargeRight.orientation = LinearLayout.HORIZONTAL
        collapsedChargeRight.gravity = Gravity.CENTER_VERTICAL
        collapsedChargePct.apply {
            setTextColor(Color.parseColor("#3DF58C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            fontFeatureSettings = "tnum"
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        collapsedChargeBolt.setImageResource(R.drawable.ic_bolt_rounded)
        collapsedChargeRight.addView(collapsedChargePct)
        collapsedChargeRight.addView(collapsedChargeBolt, LinearLayout.LayoutParams(dp(16), dp(16)).apply {
            marginStart = dp(3)
        })
        collapsedChargeRight.visibility = View.GONE
        collapsedRow.addView(collapsedChargeRight)

        collapsedBars.layoutParams = LinearLayout.LayoutParams(dp(16), dp(13)).apply {
            marginStart = dp(4)
        }
        collapsedRow.addView(collapsedBars)

        // 原超级岛内切分竖线 + 副岛发光微标
        splitDivider.apply {
            background = GradientDrawable().apply {
                cornerRadius = dpF(1f)
                setColor(Color.argb(95, 255, 255, 255))
            }
            visibility = View.GONE
        }
        collapsedRow.addView(splitDivider, LinearLayout.LayoutParams(dp(1), dp(16)).apply {
            marginStart = dp(7)
            marginEnd = dp(7)
        })

        secondaryMiniImg.apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setPadding(0, 0, 0, 0)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setOval(0, 0, v.width, v.height)
                }
            }
            clipToOutline = true
            visibility = View.GONE
        }
        collapsedRow.addView(secondaryMiniImg, LinearLayout.LayoutParams(dp(22), dp(22)).apply {
            marginEnd = dp(3)
        })
    }

    private fun buildExpandedMusicUi() {
        expandedMusicRoot.orientation = LinearLayout.VERTICAL
        expandedMusicRoot.gravity = Gravity.CENTER_VERTICAL
        expandedMusicRoot.setPadding(dp(20), dp(16), dp(20), dp(14))

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        musicCoverImg.scaleType = ImageView.ScaleType.CENTER_CROP
        applyRoundedOutline(musicCoverImg, 13.5f)
        musicCoverWrap.addView(musicCoverImg, LayoutParams(dp(54), dp(54)))

        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#1ED760"))
            setStroke(dp(1), Color.parseColor("#1C1D22"))
        }
        musicAppBadge.background = badgeBg
        musicAppBadge.scaleType = ImageView.ScaleType.CENTER_CROP
        applyRoundedOutline(musicAppBadge, 9f)
        musicCoverWrap.addView(
            musicAppBadge,
            LayoutParams(dp(18), dp(18), Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, dp(2), dp(2))
            }
        )
        topRow.addView(musicCoverWrap, LinearLayout.LayoutParams(dp(56), dp(56)).apply {
            marginEnd = dp(14)
        })

        val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        musicTitle.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        musicArtist.apply {
            setTextColor(Color.argb(204, 232, 230, 236))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        textCol.addView(musicTitle)
        musicLyricScroll.visibility = View.GONE
        textCol.addView(musicLyricScroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))
        textCol.addView(musicArtist)
        topRow.addView(textCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        musicCastBtn.apply {
            setImageResource(R.drawable.ic_cast_rounded)
            background = null
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                bounceClick(it)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                IslandEventBus.sendMediaCommand(MediaCommand.OPEN_OUTPUT_SWITCHER)
                onUserInteracted(isExpanded)
            }
        }
        topRow.addView(musicCastBtn, LinearLayout.LayoutParams(dp(38), dp(38)))
        expandedMusicRoot.addView(topRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val ctrlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(6))
        }

        btnLyric.apply {
            text = "词"
            gravity = Gravity.CENTER
            setTextColor(Color.argb(235, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setOnClickListener {
                bounceClick(it)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                showLyrics = !showLyrics
                updateLyricStyle()
                refreshMusicText()
                onUserInteracted(isExpanded)
            }
        }

        fun iconBtn(btn: ImageButton, res: Int, sizeDp: Int, action: () -> Unit): View {
            btn.setImageResource(res)
            btn.background = null
            btn.scaleType = ImageView.ScaleType.FIT_CENTER
            btn.setPadding(dp(6), dp(6), dp(6), dp(6))
            btn.setOnClickListener {
                bounceClick(btn)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                action()
                onUserInteracted(isExpanded)
            }
            return FrameLayout(context).apply {
                addView(btn, LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER))
            }
        }

        val slotLyric = FrameLayout(context).apply {
            addView(btnLyric, LayoutParams(dp(36), dp(32), Gravity.CENTER))
        }
        ctrlRow.addView(slotLyric, LinearLayout.LayoutParams(0, dp(42), 1f))
        ctrlRow.addView(iconBtn(btnPrev, R.drawable.ic_prev_rounded, 36) {
            IslandEventBus.sendMediaCommand(MediaCommand.PREVIOUS)
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        ctrlRow.addView(iconBtn(btnPlayPause, R.drawable.ic_pause_rounded, 42) {
            optimisticPlaying = !optimisticPlaying
            btnPlayPause.setImageResource(if (optimisticPlaying) R.drawable.ic_pause_rounded else R.drawable.ic_play_rounded)
            collapsedBars.setPlaying(optimisticPlaying)
            IslandEventBus.sendMediaCommand(MediaCommand.PLAY_PAUSE)
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        ctrlRow.addView(iconBtn(btnNext, R.drawable.ic_next_rounded, 36) {
            IslandEventBus.sendMediaCommand(MediaCommand.NEXT)
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        ctrlRow.addView(iconBtn(btnLike, R.drawable.ic_heart_outline, 34) {
            isLikedLocal = !isLikedLocal
            btnLike.setImageResource(if (isLikedLocal) R.drawable.ic_heart_filled else R.drawable.ic_heart_outline)
            IslandEventBus.sendMediaCommand(MediaCommand.LIKE)
        }, LinearLayout.LayoutParams(0, dp(42), 1f))

        expandedMusicRoot.addView(ctrlRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val progRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, 0)
        }
        fun timeText(tv: TextView): TextView = tv.apply {
            text = "0:00"
            setTextColor(Color.argb(180, 228, 224, 232))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            fontFeatureSettings = "tnum"
        }
        progRow.addView(timeText(tvTimeCurr), LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(8)
        })
        progRow.addView(musicSeekBar, LinearLayout.LayoutParams(0, dp(24), 1f))
        progRow.addView(timeText(tvTimeTotal), LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })
        expandedMusicRoot.addView(progRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun buildExpandedSystemUi() {
        expandedSystemRoot.orientation = LinearLayout.HORIZONTAL
        expandedSystemRoot.gravity = Gravity.CENTER_VERTICAL
        expandedSystemRoot.setPadding(dp(16), dp(12), dp(16), dp(12))

        sysAvatarImg.scaleType = ImageView.ScaleType.CENTER_CROP
        applyRoundedOutline(sysAvatarImg, 12f)
        sysAvatarWrap.addView(sysAvatarImg, LayoutParams(dp(48), dp(48)))

        val badgeRing = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#2A2B31"))
            setStroke(dp(1), Color.parseColor("#2A2B31"))
        }
        sysAppBadge.background = badgeRing
        sysAppBadge.scaleType = ImageView.ScaleType.CENTER_CROP
        applyRoundedOutline(sysAppBadge, 9f)
        sysAvatarWrap.addView(sysAppBadge, LayoutParams(dp(18), dp(18), Gravity.BOTTOM or Gravity.END))
        expandedSystemRoot.addView(sysAvatarWrap, LinearLayout.LayoutParams(dp(50), dp(50)).apply {
            marginEnd = dp(12)
        })

        val leftCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        sysTitle.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        sysBadge.apply {
            setBackgroundResource(R.drawable.bg_pill_badge)
            setTextColor(Color.parseColor("#E6E8EE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(dp(5), dp(1), dp(5), dp(1))
        }
        sysSubtitle.apply {
            setTextColor(Color.parseColor("#C2C5D0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), 0, 0, 0)
        }
        subRow.addView(sysBadge)
        subRow.addView(sysSubtitle)
        leftCol.addView(sysTitle)
        leftCol.addView(subRow)
        expandedSystemRoot.addView(leftCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        sysRingBtn.setOnClickListener {
            bounceClick(it)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val snooze = currentState.snoozeIntent
            if (snooze != null) {
                try {
                    snooze.send()
                } catch (_: Throwable) {}
                onDismissRequested(currentState)
            } else {
                toggleExpanded()
            }
        }
        expandedSystemRoot.addView(sysRingBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply {
            marginEnd = dp(10)
        })

        sysCloseBtn.apply {
            setImageResource(R.drawable.ic_close_rounded)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(42, 255, 255, 255))
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                bounceClick(it)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onDismissRequested(currentState)
            }
        }
        expandedSystemRoot.addView(sysCloseBtn, LinearLayout.LayoutParams(dp(36), dp(36)))
    }

    private fun updateLyricStyle() {
        if (showLyrics) {
            btnLyric.setTextColor(Color.WHITE)
            btnLyric.background = GradientDrawable().apply {
                cornerRadius = dpF(8f)
                setColor(Color.argb(66, 255, 255, 255))
            }
        } else {
            btnLyric.setTextColor(Color.argb(228, 255, 255, 255))
            btnLyric.background = null
        }
    }

    fun updateSyncedLyric(line: String, durationMs: Long) {
        val clean = line.trim()
        if (clean == syncedLrcLine && showLyrics) return
        syncedLrcLine = clean
        syncedLrcDurMs = durationMs.coerceIn(1400L, 12000L)
        if (showLyrics && currentState.type == IslandType.MUSIC) {
            refreshMusicText()
        }
    }

    fun updateMeasuredSafeWidth(safeWidthPx: Float, isLive: Boolean) {
        val prev = measuredSafeWidthPx
        measuredSafeWidthPx = safeWidthPx
        isLiveAvoidMeasured = isLive
        if (!isExpanded && config.enableAutoAvoidStatusBar && currentState.type != IslandType.IDLE) {
            if (prev == null || abs(prev - safeWidthPx) > dpF(3f)) {
                val (tw, th, tr) = targetMetrics(false)
                onWindowBoundsNeeded(tw.toInt(), th.toInt())
                animateCapsuleTo(tw, th, tr, 360f, 0.84f)
            }
        }
    }

    private fun refreshMusicText() {
        if (showLyrics) {
            musicTitle.visibility = View.GONE
            musicLyricScroll.visibility = View.VISIBLE
            val btLine = currentState.lyricLine.trim()
            val hasBt = currentState.isLiveBtLyric && btLine.isNotEmpty() && btLine != currentState.subtitle && btLine != currentState.title
            val hasSynced = syncedLrcLine.isNotEmpty() && syncedLrcLine != currentState.subtitle && syncedLrcLine != currentState.title
            val (lyricText, durMs) = when {
                hasBt -> btLine to currentState.lyricDurationMs
                hasSynced -> syncedLrcLine to syncedLrcDurMs
                btLine.isNotEmpty() && btLine != currentState.subtitle && btLine != currentState.title -> btLine to currentState.lyricDurationMs
                else -> "暂无歌词 · ${currentState.title}" to 4000L
            }
            musicLyricScroll.setLyric(lyricText, durMs)
            musicArtist.text = "${currentState.title} · ${currentState.subtitle}".trimEnd(' ', '·')
        } else {
            musicLyricScroll.stop()
            musicLyricScroll.visibility = View.GONE
            musicTitle.visibility = View.VISIBLE
            musicTitle.text = currentState.title.ifBlank { "正在播放" }
            musicArtist.text = currentState.subtitle.ifBlank { "正在播放音乐" }
        }
    }

    fun applyConfig(newConfig: IslandConfig) {
        config = newConfig
        val (tw, th, tr) = targetMetrics(isExpanded)
        widthSpring.cancel()
        heightSpring.cancel()
        radiusSpring.cancel()
        activeSpringCount = 0
        animWidthPx = tw
        animHeightPx = th
        animRadiusPx = tr.coerceAtMost(th / 2f)
        onWindowBoundsNeeded(tw.toInt(), th.toInt())
        syncContentWrapSize()
        invalidate()
    }

    /**
     * 智能计算状态栏中央「不遮挡时间与信号图标」的安全宽度：
     * - 综合当前屏幕方向（竖屏/横屏）、系统网络/VPN/充电图标拥挤度估算，
     *   避免在无 Root 修改 SystemUI 的前提下盖住时间、VPN、Wi-Fi、信号或电量。
     */
    private fun computeSafeCollapsedWidthPx(hasSplit: Boolean): Float {
        val dm = resources.displayMetrics
        val screenWdp = dm.widthPixels / dm.density
        val isLandscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

        // 检测 VPN 是否开启（会让右侧状态栏图标更拥挤）
        var hasVpn = false
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            hasVpn = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
        } catch (_: Throwable) {}

        // 优先使用 StatusBarBoundsDetector 实时扫描 SystemUI 状态栏图标获得的真实可用宽度（已排除 VPN！）
        val measured = measuredSafeWidthPx
        val safeCorridorPx = if (measured != null && isLiveAvoidMeasured) {
            measured
        } else {
            // 仅当系统尚未暴露状态栏节点（如锁屏/全屏瞬时）时使用保守安全值
            val leftReservedDp = if (isLandscape) 86f else 96f
            val rightReservedDp = if (isLandscape) 110f else 108f
            dpF((screenWdp - leftReservedDp - rightReservedDp).coerceAtLeast(if (hasSplit) 128f else 96f))
        }
        val userWantedPx = dpF((config.collapsedWidthDp + if (hasSplit) 38 else 0).toFloat())
        return userWantedPx.coerceAtMost(safeCorridorPx)
    }

    private fun targetMetrics(expand: Boolean): Triple<Float, Float, Float> {
        val hasSplit = !expand && secondaryState != null && currentState.type != IslandType.IDLE
        val screenMaxW = (resources.displayMetrics.widthPixels - dp(20)).toFloat()
        return when {
            currentState.type == IslandType.CHARGING -> {
                val baseW = if (hasSplit) 216 else 182
                val h = dp(config.collapsedHeightDp.coerceIn(28, 44)).toFloat()
                Triple(dp(baseW).toFloat().coerceAtMost(screenMaxW), h, h / 2f)
            }
            expand && currentState.type == IslandType.MUSIC -> {
                val h = dp(config.expandedHeightDp).toFloat()
                val r = dp(config.cornerRadiusDp).toFloat().coerceAtMost(h / 2f)
                Triple(dp(config.expandedWidthDp).toFloat().coerceAtMost(screenMaxW), h, r)
            }
            expand -> {
                val h = dp(86).toFloat()
                Triple(dp(config.expandedWidthDp).toFloat().coerceAtMost(screenMaxW), h, dp(26).toFloat().coerceAtMost(h / 2f))
            }
            else -> {
                val h = dp(config.collapsedHeightDp).toFloat()
                val w = if (config.enableAutoAvoidStatusBar) {
                    computeSafeCollapsedWidthPx(hasSplit)
                } else {
                    val extraSplit = if (hasSplit) 40 else 0
                    dp(config.collapsedWidthDp + extraSplit).toFloat().coerceAtMost(screenMaxW)
                }
                // 当宽度被智能压缩得较窄时，自动隐藏多余右侧波形以免挤掉歌名
                collapsedBars.visibility = if (currentState.type == IslandType.MUSIC && w < dp(122)) View.GONE else if (currentState.type == IslandType.MUSIC || currentState.type == IslandType.RECORDER) View.VISIBLE else View.GONE
                Triple(w, h, h / 2f)
            }
        }
    }

    fun bindSecondary(sec: IslandState?) {
        secondaryState = sec
        if (sec == null || sec.type == IslandType.IDLE) {
            splitDivider.visibility = View.GONE
            secondaryMiniImg.visibility = View.GONE
            collapsedRow.setPadding(dp(10), 0, dp(10), 0)
        } else {
            val hDp = config.collapsedHeightDp
            collapsedRow.setPadding(dp(10), 0, dp(hDp + 12), 0)
            val bmp = sec.coverBitmap ?: sec.appIconBitmap
            setRoundedBitmap(secondaryMiniImg, bmp, R.drawable.ic_island_logo)
            secondaryMiniImg.background = null
            splitDivider.visibility = View.INVISIBLE
            secondaryMiniImg.visibility = View.GONE
        }
        if (!isExpanded && currentState.type != IslandType.IDLE) {
            val (tw, th, tr) = targetMetrics(false)
            if (tw > animWidthPx) {
                onWindowBoundsNeeded(tw.toInt(), th.toInt())
            } else {
                postDelayed(safetyShrinkRunnable, 420L)
            }
            animateCapsuleTo(tw, th, tr, 360f, 0.82f)
        }
    }

    fun bindState(state: IslandState) {
        val typeChanged = currentState.type != state.type
        currentState = state
        optimisticPlaying = state.isPlaying

        when (state.type) {
            IslandType.MUSIC -> {
                collapsedLeftIcon.visibility = View.VISIBLE
                collapsedChargeRight.visibility = View.GONE
                collapsedBars.visibility = View.VISIBLE
                collapsedBars.setPlaying(state.isPlaying)
                if (state.lrcKey != lastBoundLrcKey) {
                    lastBoundLrcKey = state.lrcKey
                    syncedLrcLine = ""
                }
                val visualTrackKey = "${state.title}|${state.subtitle}"
                val isTrackSwitch = lastTrackVisualKey.isNotEmpty() && visualTrackKey != lastTrackVisualKey
                lastTrackVisualKey = visualTrackKey

                if (isTrackSwitch) {
                    collapsedTitle.animate().cancel()
                    collapsedTitle.alpha = 0.25f
                    collapsedTitle.text = state.title.ifBlank { "正在播放" }
                    collapsedTitle.animate().alpha(1f).setDuration(240L).start()

                    musicCoverImg.animate().cancel()
                    musicCoverImg.alpha = 0.30f
                    musicCoverImg.scaleX = 0.94f
                    musicCoverImg.scaleY = 0.94f
                    setRoundedBitmap(collapsedLeftIcon, state.coverBitmap, R.drawable.ic_music_note)
                    setRoundedBitmap(musicCoverImg, state.coverBitmap, R.drawable.ic_music_note)
                    musicCoverImg.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260L).setInterpolator(DecelerateInterpolator()).start()

                    musicTitle.animate().cancel()
                    musicArtist.animate().cancel()
                    musicTitle.alpha = 0.15f
                    musicArtist.alpha = 0.15f
                    musicTitle.translationY = dpF(4f)
                    musicArtist.translationY = dpF(4f)
                    musicTitle.animate().alpha(1f).translationY(0f).setDuration(250L).setInterpolator(DecelerateInterpolator()).start()
                    musicArtist.animate().alpha(1f).translationY(0f).setStartDelay(35L).setDuration(250L).setInterpolator(DecelerateInterpolator()).start()
                } else {
                    collapsedTitle.text = state.title.ifBlank { "正在播放" }
                    setRoundedBitmap(collapsedLeftIcon, state.coverBitmap, R.drawable.ic_music_note)
                    setRoundedBitmap(musicCoverImg, state.coverBitmap, R.drawable.ic_music_note)
                }
                if (state.appIconBitmap != null && !state.appIconBitmap.isRecycled) {
                    musicAppBadge.setImageBitmap(state.appIconBitmap)
                    musicAppBadge.visibility = View.VISIBLE
                } else {
                    musicAppBadge.visibility = View.GONE
                }

                refreshMusicText()
                btnPlayPause.setImageResource(if (state.isPlaying) R.drawable.ic_pause_rounded else R.drawable.ic_play_rounded)
                updateProgressUi(state.positionMs, state.durationMs)
                animatePalette(state.palette)
            }
            IslandType.CHARGING -> {
                collapsedLeftIcon.visibility = View.GONE
                collapsedBars.visibility = View.GONE
                collapsedBars.setPlaying(false)
                collapsedChargeRight.visibility = View.VISIBLE
                val wattsText = if (state.chargingWatts > 0) "${state.chargingWatts}W" else if (state.isFastCharging) "33W" else "充电中"
                collapsedTitle.text = wattsText
                collapsedChargePct.text = "${state.batteryLevel}%"
                animatePalette(SystemThemes.chargingAurora())
            }
            IslandType.CALL_OR_SYSTEM, IslandType.TIMER, IslandType.RECORDER, IslandType.NOTIFICATION -> {
                collapsedLeftIcon.visibility = View.VISIBLE
                collapsedChargeRight.visibility = View.GONE
                collapsedBars.visibility = if (state.type == IslandType.RECORDER) View.VISIBLE else View.GONE
                collapsedBars.setPlaying(state.type == IslandType.RECORDER)
                collapsedTitle.text = state.title.ifBlank { "新通知" }

                val msgImg = state.coverBitmap ?: state.appIconBitmap
                setRoundedBitmap(collapsedLeftIcon, msgImg, R.drawable.ic_island_logo)
                setRoundedBitmap(sysAvatarImg, msgImg, R.drawable.ic_island_logo)
                val hasDistinctSenderAvatar = state.coverBitmap != null && state.appIconBitmap != null &&
                    !state.appIconBitmap.isRecycled && !state.coverBitmap.sameAs(state.appIconBitmap)
                if (hasDistinctSenderAvatar) {
                    sysAppBadge.setImageBitmap(state.appIconBitmap)
                    sysAppBadge.visibility = View.VISIBLE
                } else {
                    sysAppBadge.visibility = View.GONE
                }
                sysAvatarWrap.visibility = if (msgImg != null) View.VISIBLE else View.GONE

                sysTitle.text = state.title.ifBlank { "系统通知" }
                sysSubtitle.text = state.subtitle
                sysBadge.text = state.badgeText.ifBlank { "1" }
                sysBadge.visibility = if (state.badgeText.isNotBlank() || state.type == IslandType.CALL_OR_SYSTEM) View.VISIBLE else View.GONE
                sysRingBtn.ringColor = state.palette.accentColor
                sysRingBtn.progress = if (state.isAlarmRinging) 1.0f else if (state.ringProgress > 0f) state.ringProgress else 0.72f
                sysRingBtn.visibility = if (state.ringProgress > 0f) View.VISIBLE else View.GONE
                animatePalette(state.palette)
            }
            IslandType.IDLE -> {
                collapsedBars.setPlaying(false)
            }
        }

        if (typeChanged) {
            val (tw, th, tr) = targetMetrics(isExpanded)
            onWindowBoundsNeeded(max(animWidthPx, tw).toInt(), max(animHeightPx, th).toInt())
            animateCapsuleTo(tw, th, tr, 380f, 0.80f)
        }
        invalidate()
    }

    fun updateProgressUi(positionMs: Long, durationMs: Long) {
        if (durationMs > 0) {
            tvTimeCurr.text = formatTime(positionMs)
            tvTimeTotal.text = formatTime(durationMs)
            musicSeekBar.progress = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            tvTimeCurr.text = "0:00"
            tvTimeTotal.text = "0:00"
            musicSeekBar.progress = 0f
        }
    }

    private fun setRoundedBitmap(iv: ImageView, bmp: Bitmap?, fallback: Int) {
        if (bmp != null && !bmp.isRecycled) iv.setImageBitmap(bmp) else iv.setImageResource(fallback)
    }

    private fun animatePalette(target: IslandPalette) {
        if (curBaseColor == target.baseColor &&
            curSpotColor == target.spotlightGlow &&
            curAmbientColor == target.ambientWash &&
            curAccentColor == target.accentColor) {
            return
        }
        colorAnimator?.cancel()
        val sB = curBaseColor
        val sS = curSpotColor
        val sA = curAmbientColor
        val sC = curAccentColor

        colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 540L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedFraction
                curBaseColor = argb.evaluate(f, sB, target.baseColor) as Int
                curSpotColor = argb.evaluate(f, sS, target.spotlightGlow) as Int
                curAmbientColor = argb.evaluate(f, sA, target.ambientWash) as Int
                curAccentColor = argb.evaluate(f, sC, target.accentColor) as Int
                collapsedBars.setAccentColor(curAccentColor)
                invalidate()
            }
            start()
        }
    }

    private fun animateCapsuleTo(targetW: Float, targetH: Float, targetR: Float, stiffness: Float, damping: Float) {
                activeSpringCount = 3
        widthSpring.spring = SpringForce(targetW).apply {
            this.stiffness = stiffness
            this.dampingRatio = damping
        }
        heightSpring.spring = SpringForce(targetH).apply {
            this.stiffness = stiffness
            this.dampingRatio = damping
        }
        radiusSpring.spring = SpringForce(targetR).apply {
            this.stiffness = stiffness
            this.dampingRatio = damping
        }
        // 直接 animateToFinalPosition，连点时无缝继承速度不卡顿不跳帧！
        widthSpring.animateToFinalPosition(targetW)
        heightSpring.animateToFinalPosition(targetH)
        radiusSpring.animateToFinalPosition(targetR)
    }

    private val safetyShrinkRunnable = object : Runnable {
        override fun run() {
            if (isExpanded) return
            val allStopped = !widthSpring.isRunning && !heightSpring.isRunning && !radiusSpring.isRunning
            val (tw, th, tr) = targetMetrics(false)
            if (allStopped && animWidthPx <= tw + 2f && animHeightPx <= th + 2f) {
                animWidthPx = tw
                animHeightPx = th
                animRadiusPx = tr.coerceAtMost(th / 2f)
                syncContentWrapSize()
                invalidate()
                onWindowBoundsNeeded(tw.toInt(), th.toInt())
            } else {
                // 弹簧仍在运动或胶囊尚未完全收窄，延后复查，绝不提前缩窗挤偏！
                postDelayed(this, 60L)
            }
        }
    }

    fun collapseInstant() {
        removeCallbacks(safetyShrinkRunnable)
        widthSpring.cancel()
        heightSpring.cancel()
        radiusSpring.cancel()
        activeSpringCount = 0
        isExpanded = false
        val (tw, th, tr) = targetMetrics(false)
        animWidthPx = tw
        animHeightPx = th
        animRadiusPx = tr.coerceAtMost(th / 2f)
        expandedMusicRoot.animate().cancel()
        expandedSystemRoot.animate().cancel()
        expandedMusicRoot.visibility = View.INVISIBLE
        expandedMusicRoot.alpha = 0f
        expandedSystemRoot.visibility = View.INVISIBLE
        expandedSystemRoot.alpha = 0f
        collapsedRow.visibility = View.VISIBLE
        collapsedRow.alpha = 1f
        syncContentWrapSize()
        onWindowBoundsNeeded(tw.toInt(), th.toInt())
        invalidate()
    }

    fun toggleExpanded() {
        setExpanded(!isExpanded)
        onUserInteracted(isExpanded)
    }

    fun setExpanded(expand: Boolean) {
        if (currentState.type == IslandType.CHARGING && expand) return
        if (isExpanded == expand && activeSpringCount == 0 && currentState.type != IslandType.CHARGING) return
        isExpanded = expand

        val (targetW, targetH, targetR) = targetMetrics(expand)
        val baseStiff = if (expand) 380f else 440f
        val stiffness = (baseStiff * config.springSpeed).coerceIn(220f, 660f)
        val damping = if (expand) 0.84f else 0.90f

        // 展开前先扩窗并等布局帧完成再启动弹簧，收起期间绝不提前缩窗，动画全过程零横向偏移！
        removeCallbacks(safetyShrinkRunnable)
        if (expand) {
            onWindowBoundsNeeded(targetW.toInt(), targetH.toInt())
            if (width < targetW.toInt() - 2) {
                post {
                    if (isExpanded) {
                        animateCapsuleTo(targetW, targetH, targetR, stiffness, damping)
                    }
                }
            } else {
                animateCapsuleTo(targetW, targetH, targetR, stiffness, damping)
            }
        } else {
            animateCapsuleTo(targetW, targetH, targetR, stiffness, damping)
            postDelayed(safetyShrinkRunnable, 420L)
        }

        val activeExpanded = if (currentState.type == IslandType.MUSIC) expandedMusicRoot else expandedSystemRoot
        val inactiveExpanded = if (currentState.type == IslandType.MUSIC) expandedSystemRoot else expandedMusicRoot
        inactiveExpanded.animate().cancel()
        inactiveExpanded.visibility = View.INVISIBLE
        inactiveExpanded.alpha = 0f

        collapsedRow.animate().cancel()
        activeExpanded.animate().cancel()

        if (expand) {
            collapsedRow.animate().alpha(0f).setDuration(90L).withEndAction {
                if (isExpanded) collapsedRow.visibility = View.INVISIBLE
            }.start()
            activeExpanded.visibility = View.VISIBLE
            activeExpanded.animate().alpha(1f).setStartDelay(55L).setDuration(190L).start()
        } else {
            activeExpanded.animate().alpha(0f).setDuration(85L).withEndAction {
                if (!isExpanded) activeExpanded.visibility = View.INVISIBLE
            }.start()
            collapsedRow.visibility = View.VISIBLE
            collapsedRow.animate().alpha(1f).setStartDelay(55L).setDuration(165L).start()
        }
    }

    private fun isPointInCapsule(x: Float, y: Float): Boolean {
        val w = width.toFloat()
        val cw = animWidthPx.coerceAtLeast(1f)
        val ch = animHeightPx.coerceAtLeast(1f)
        val left = (w - cw) / 2f
        val right = left + cw
        val top = 0f
        val bottom = ch
        return x in left..right && y in top..bottom
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // 严格只响应「真正点在超级岛胶囊内部」的触控，透明留白区域绝不拦截、绝不误触！
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && !isPointInCapsule(ev.x, ev.y)) {
            return false
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                gestureHandled = false
                onUserInteracted(isExpanded)
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = ev.rawY - downY
                val dx = ev.rawX - downX
                if (abs(dy) > dp(28) && abs(dy) > abs(dx)) return true
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (gestureDetector.onTouchEvent(event)) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isPointInCapsule(event.x, event.y)) return false
                downX = event.rawX
                downY = event.rawY
                gestureHandled = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - downY
                val startedOnHandleZone = isExpanded && (downY >= animHeightPx * 0.52f)
                if (startedOnHandleZone && dy > 0f && config.enablePullDownFreeform && currentState.supportsFreeform) {
                    pullOffsetY = (dy * 0.22f).coerceAtMost(dpF(12f))
                    invalidate()
                }
                if (!gestureHandled) {
                    if (startedOnHandleZone && dy > dp(48) && config.enablePullDownFreeform && currentState.supportsFreeform) {
                        gestureHandled = true
                        pullOffsetY = 0f
                        invalidate()
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onPullDownFreeform(currentState)
                        return true
                    } else if (dy < -dp(34)) {
                        gestureHandled = true
                        pullOffsetY = 0f
                        invalidate()
                        if (isExpanded) setExpanded(false) else onDismissRequested(currentState)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pullOffsetY != 0f) {
                    pullOffsetY = 0f
                    invalidate()
                }
            }
        }
        return true
    }

    override fun dispatchDraw(canvas: Canvas) {
        val w = width.toFloat()
        val cw = animWidthPx.coerceAtLeast(1f)
        val ch = animHeightPx.coerceAtLeast(1f)
        val left = (w - cw) / 2f
        val top = 0f
        val right = left + cw
        val bottom = top + ch

        val hasDetachedSub = !isExpanded && secondaryState != null && currentState.type != IslandType.IDLE
        val gapPx = dpF(config.splitGapDp.coerceIn(2, 16).toFloat())
        val subSize = ch
        val mainRight = if (hasDetachedSub) (right - subSize - gapPx).coerceAtLeast(left + ch) else right
        val mainW = mainRight - left
        val effectiveR = animRadiusPx.coerceAtMost(ch / 2f)

        capsuleRect.set(left, top, mainRight, bottom)
        clipPath.reset()
        clipPath.addRoundRect(capsuleRect, effectiveR, effectiveR, Path.Direction.CW)

        // 如果有副岛，在右侧独立裁切出「完全断开」的第二颗圆形超级岛！
        if (hasDetachedSub) {
            val subLeft = mainRight + gapPx
            clipPath.addRoundRect(RectF(subLeft, top, right, bottom), ch / 2f, ch / 2f, Path.Direction.CW)
        }

        canvas.save()
        canvas.clipPath(clipPath)

        // ① 100% 不透明官方深色基底（快充严格使用纯黑曜石 #0D0E11）
        bgPaint.shader = null
        bgPaint.color = if (currentState.type == IslandType.CHARGING) {
            Color.parseColor("#0D0E11")
        } else {
            ColorUtils.setAlphaComponent(curBaseColor, 255)
        }
        canvas.drawRoundRect(capsuleRect, effectiveR, effectiveR, bgPaint)

        // ② 严格复刻官方 Chill / Night：深邃暗顶 + 底部正中向上打出的「椭圆形通透手电筒光束」
        if (currentState.type != IslandType.CHARGING && currentState.type != IslandType.IDLE && config.enableThemeGradient) {
            val g = config.glowIntensity.coerceIn(0.20f, 1.0f)

            // 底层暗→柔纵向微过渡（上半部始终压暗保持高质感对比，绝不发灰发闷！）
            val topCol = ColorUtils.blendARGB(curBaseColor, Color.BLACK, 0.18f)
            val midCol = ColorUtils.blendARGB(curBaseColor, curAmbientColor, 0.34f * g)
            val botCol = ColorUtils.blendARGB(curBaseColor, curAmbientColor, 0.72f * g)
            ambientPaint.shader = LinearGradient(
                left, top, left, bottom,
                intArrayOf(topCol, midCol, botCol),
                floatArrayOf(0f, 0.54f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(capsuleRect, effectiveR, effectiveR, ambientPaint)

            // 主光束：贴着底部正中向上辐射的宽幅椭圆手电筒光（进度条正下方最亮，向上柔和消散）
            val spotCx = left + mainW * 0.48f
            val spotCy = bottom + ch * 0.08f
            val beamRadius = max(mainW * 0.46f, ch * 0.88f)
            val coreShader = RadialGradient(
                spotCx, spotCy, beamRadius,
                intArrayOf(
                    ColorUtils.setAlphaComponent(ColorUtils.blendARGB(curSpotColor, Color.WHITE, 0.10f), (242 * g).toInt().coerceIn(0, 255)),
                    ColorUtils.setAlphaComponent(curSpotColor, (175 * g).toInt().coerceIn(0, 255)),
                    ColorUtils.setAlphaComponent(curAmbientColor, (82 * g).toInt().coerceIn(0, 255)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.34f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            glowMatrix.reset()
            glowMatrix.setScale(1.42f, 0.96f, spotCx, spotCy)
            coreShader.setLocalMatrix(glowMatrix)
            spotPaint.shader = coreShader
            canvas.drawRoundRect(capsuleRect, effectiveR, effectiveR, spotPaint)
        } else if (currentState.type == IslandType.CHARGING) {
            spotPaint.shader = RadialGradient(
                mainRight - dpF(18f), top + ch / 2f, ch * 1.20f,
                intArrayOf(
                    Color.argb(140, 61, 245, 140),
                    Color.argb(42, 24, 150, 92),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(capsuleRect, effectiveR, effectiveR, spotPaint)
        }

        // 右侧独立断开的副岛：独立主题色背景 + 正中心严格对齐的圆形图标！
        if (hasDetachedSub) {
            val sec = secondaryState!!
            val subLeft = mainRight + gapPx
            bgPaint.shader = LinearGradient(
                subLeft, top, subLeft, bottom,
                ColorUtils.blendARGB(sec.palette.baseColor, sec.palette.ambientWash, 0.45f),
                ColorUtils.blendARGB(sec.palette.baseColor, sec.palette.spotlightGlow, 0.78f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(RectF(subLeft, top, right, bottom), ch / 2f, ch / 2f, bgPaint)
            bgPaint.shader = null

            val secBmp = sec.coverBitmap ?: sec.appIconBitmap
            if (secBmp != null && !secBmp.isRecycled) {
                val iconSize = subSize * 0.68f
                val cx = subLeft + subSize / 2f
                val cy = top + subSize / 2f
                val ir = iconSize / 2f
                val iconPath = Path().apply { addCircle(cx, cy, ir, Path.Direction.CW) }
                canvas.save()
                canvas.clipPath(iconPath)
                canvas.drawBitmap(secBmp, null, RectF(cx - ir, cy - ir, cx + ir, cy + ir), bgPaint)
                canvas.restore()
            }
            if (sec.type == IslandType.TIMER || sec.isAlarmRinging || sec.dismissIntent != null) {
                val cx = subLeft + subSize / 2f
                val cy = top + subSize / 2f
                val badgeR = subSize * 0.44f
                val closeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(145, 0, 0, 0)
                }
                val xPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    strokeWidth = dpF(1.8f)
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawCircle(cx, cy, badgeR, closeBg)
                val half = badgeR * 0.44f
                canvas.drawLine(cx - half, cy - half, cx + half, cy + half, xPaint)
                canvas.drawLine(cx + half, cy - half, cx - half, cy + half, xPaint)
            }
        }

        // ③ 纯净原生哑光面（已移除多余高光反光层，还原小米官方超级岛质感）

        // ④ 绘制内部内容
        super.dispatchDraw(canvas)

        // ⑤ 无边框纯净圆角边缘（还原小米官方原生超级岛）

        // ⑥ 展开态底部「随主题色变化的下拉横条」（复刻图 1，下拉展开小窗！）
        if (isExpanded && currentState.supportsFreeform && currentState.type != IslandType.CHARGING) {
            val barW = dpF(56f)
            val barH = dpF(4f)
            val bx = left + (cw - barW) / 2f
            val by = bottom - dpF(8.5f) + pullOffsetY * 0.35f
            pullHandleRect.set(bx, by, bx + barW, by + barH)
            pullHandlePaint.color = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(curAccentColor, Color.WHITE, 0.38f),
                if (pullOffsetY > 0f) 245 else 190
            )
            canvas.drawRoundRect(pullHandleRect, barH / 2f, barH / 2f, pullHandlePaint)
        }

        canvas.restore()
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return "$m:${s.toString().padStart(2, '0')}"
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun dpF(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics
    )
}
