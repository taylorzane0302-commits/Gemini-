package com.misuperisland.app.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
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
            // 如果当前是收起且有副岛，判断点击位置是否落在右侧副岛小圆区
            if (!isExpanded && secondaryState != null && secondaryMiniImg.visibility == View.VISIBLE) {
                val capRight = (width + animWidthPx) / 2f
                if (e.x >= capRight - dp(40)) {
                    onSwapSecondary()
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

        val endListener = androidx.dynamicanimation.animation.DynamicAnimation.OnAnimationEndListener { _, canceled, _, _ ->
            if (!canceled) {
                activeSpringCount = (activeSpringCount - 1).coerceAtLeast(0)
                if (activeSpringCount == 0) {
                    setLayerType(LAYER_TYPE_NONE, null)
                    // 动画彻底结束后才一次性更新窗口触控范围（零逐帧 IPC！）
                    if (!isExpanded) {
                        val (tw, th, _) = targetMetrics(false)
                        onWindowBoundsNeeded(tw.toInt(), th.toInt())
                    }
                }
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
        applyRoundedOutline(collapsedLeftIcon, 7f)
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
            setTextColor(Color.parseColor("#66F09B"))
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
            setPadding(dp(2), dp(2), dp(2), dp(2))
            applyRoundedOutline(this, 11f)
            visibility = View.GONE
        }
        collapsedRow.addView(secondaryMiniImg, LinearLayout.LayoutParams(dp(22), dp(22)))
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
        applyRoundedOutline(musicCoverImg, 13f)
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
        applyRoundedOutline(sysAvatarImg, 14f)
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
            toggleExpanded()
        }
        expandedSystemRoot.addView(sysRingBtn, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
            marginEnd = dp(10)
        })

        sysCloseBtn.apply {
            setImageResource(R.drawable.ic_close_rounded)
            setBackgroundResource(R.drawable.bg_circle_button)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                bounceClick(it)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onDismissRequested(currentState)
            }
        }
        expandedSystemRoot.addView(sysCloseBtn, LinearLayout.LayoutParams(dp(42), dp(42)))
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

    private fun refreshMusicText() {
        if (showLyrics) {
            musicTitle.visibility = View.GONE
            musicLyricScroll.visibility = View.VISIBLE
            val line = currentState.lyricLine.trim()
            val lyricText = if (line.isNotEmpty() && line != currentState.subtitle) {
                line
            } else {
                "请在音乐软件中开启「状态栏歌词」 · ${currentState.title}"
            }
            musicLyricScroll.setLyric(lyricText, currentState.lyricDurationMs)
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
        animWidthPx = tw
        animHeightPx = th
        animRadiusPx = tr
        syncContentWrapSize()
        onWindowBoundsNeeded(tw.toInt(), th.toInt())
        invalidate()
    }

    private fun targetMetrics(expand: Boolean): Triple<Float, Float, Float> {
        val hasSplit = !expand && secondaryState != null && currentState.type != IslandType.IDLE
        return when {
            currentState.type == IslandType.CHARGING -> {
                val baseW = if (hasSplit) 206 else 186
                val h = dp(36).toFloat()
                Triple(dp(baseW).toFloat(), h, h / 2f)
            }
            expand && currentState.type == IslandType.MUSIC -> {
                Triple(dp(config.expandedWidthDp).toFloat(), dp(config.expandedHeightDp).toFloat(), dp(config.cornerRadiusDp).toFloat())
            }
            expand -> {
                Triple(dp(config.expandedWidthDp).toFloat(), dp(84).toFloat(), dp(36).toFloat())
            }
            else -> {
                val baseW = if (hasSplit) (config.collapsedWidthDp + 28).coerceAtMost(214) else config.collapsedWidthDp
                val h = dp(config.collapsedHeightDp).toFloat()
                Triple(dp(baseW).toFloat(), h, h / 2f)
            }
        }
    }

    fun bindSecondary(sec: IslandState?) {
        secondaryState = sec
        if (sec == null || sec.type == IslandType.IDLE) {
            splitDivider.visibility = View.GONE
            secondaryMiniImg.visibility = View.GONE
        } else {
            val bmp = sec.coverBitmap ?: sec.appIconBitmap
            setRoundedBitmap(secondaryMiniImg, bmp, R.drawable.ic_island_logo)
            secondaryMiniImg.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(sec.palette.baseColor)
                setStroke(dp(1.2f.toInt().coerceAtLeast(1)), sec.palette.accentColor)
            }
            splitDivider.visibility = View.VISIBLE
            secondaryMiniImg.visibility = View.VISIBLE
        }
        if (!isExpanded && currentState.type != IslandType.IDLE) {
            val (tw, th, tr) = targetMetrics(false)
            onWindowBoundsNeeded(tw.toInt(), th.toInt())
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
                collapsedTitle.text = state.title.ifBlank { "正在播放" }

                setRoundedBitmap(collapsedLeftIcon, state.coverBitmap, R.drawable.ic_music_note)
                setRoundedBitmap(musicCoverImg, state.coverBitmap, R.drawable.ic_music_note)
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
                if (state.appIconBitmap != null && !state.appIconBitmap.isRecycled) {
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
                sysRingBtn.progress = if (state.ringProgress > 0f) state.ringProgress else 0.72f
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
        colorAnimator?.cancel()
        val sB = curBaseColor
        val sS = curSpotColor
        val sA = curAmbientColor
        val sC = curAccentColor

        colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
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
        setLayerType(LAYER_TYPE_HARDWARE, null)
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

    fun toggleExpanded() {
        setExpanded(!isExpanded)
        onUserInteracted(isExpanded)
    }

    fun setExpanded(expand: Boolean) {
        if (currentState.type == IslandType.CHARGING && expand) return
        if (isExpanded == expand && activeSpringCount == 0 && currentState.type != IslandType.CHARGING) return
        isExpanded = expand

        val (targetW, targetH, targetR) = targetMetrics(expand)
        val stiffness = (320f * config.springSpeed).coerceIn(200f, 580f)
        val damping = if (expand) 0.82f else 0.88f

        // 展开前先一次性扩大窗口容器，动画全过程零 WindowManager IPC！
        if (expand) {
            onWindowBoundsNeeded(targetW.toInt(), targetH.toInt())
        }
        animateCapsuleTo(targetW, targetH, targetR, stiffness, damping)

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
                if (isExpanded && dy > 0f && config.enablePullDownFreeform) {
                    pullOffsetY = (dy * 0.22f).coerceAtMost(dpF(14f))
                    invalidate()
                }
                if (!gestureHandled) {
                    if (dy > dp(44) && config.enablePullDownFreeform) {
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

        capsuleRect.set(left, top, right, bottom)
        clipPath.reset()
        clipPath.addRoundRect(capsuleRect, animRadiusPx, animRadiusPx, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        // ① 100% 不透明深色陶瓷基底（绝无廉价透底）
        bgPaint.shader = null
        bgPaint.color = ColorUtils.setAlphaComponent(curBaseColor, 255)
        canvas.drawRect(capsuleRect, bgPaint)

        // ② 底部主题色「手电筒往上打光」径向光晕
        if (currentState.type != IslandType.CHARGING && currentState.type != IslandType.IDLE && config.enableThemeGradient) {
            val g = config.glowIntensity.coerceIn(0.18f, 1.0f)
            val ambR = max(cw * 0.56f, ch * 0.9f)
            ambientPaint.shader = RadialGradient(
                left + dpF(34f), top + dpF(26f), ambR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(curAmbientColor, (220 * g).toInt()),
                    ColorUtils.setAlphaComponent(curAmbientColor, (55 * g).toInt()),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(capsuleRect, ambientPaint)

            val spotCx = left + cw * 0.44f
            val spotCy = if (isExpanded) top + ch * 1.12f else top + ch * 1.38f
            val spotR = if (isExpanded) max(cw * 0.66f, ch * 1.48f) else max(cw * 0.68f, ch * 2.25f)
            spotPaint.shader = RadialGradient(
                spotCx, spotCy, spotR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(curSpotColor, (245 * g).toInt()),
                    ColorUtils.setAlphaComponent(curSpotColor, (150 * g).toInt()),
                    ColorUtils.setAlphaComponent(curSpotColor, (36 * g).toInt()),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.36f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(capsuleRect, spotPaint)
        } else if (currentState.type == IslandType.CHARGING) {
            spotPaint.shader = RadialGradient(
                right - dpF(24f), top + ch / 2f, ch * 1.30f,
                intArrayOf(
                    Color.argb(158, 72, 245, 148),
                    Color.argb(54, 36, 165, 110),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(capsuleRect, spotPaint)
        }

        // ③ 陶瓷高光微反光层（柔和珠光，不透底、不刺眼）
        sheenPaint.shader = LinearGradient(
            left, top, left, top + (ch * 0.40f).coerceAtMost(dpF(24f)),
            Color.argb(42, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(left, top, right, top + (ch * 0.40f).coerceAtMost(dpF(24f)), sheenPaint)

        // ④ 绘制内部内容
        super.dispatchDraw(canvas)

        // ⑤ 上亮下暗的精细陶瓷镜面描边
        rimPaint.shader = LinearGradient(
            left, top, left, bottom,
            intArrayOf(
                Color.argb(96, 255, 255, 255),
                Color.argb(28, 255, 255, 255),
                Color.argb(10, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        val inset = rimPaint.strokeWidth / 2f
        canvas.drawRoundRect(
            left + inset, top + inset, right - inset, bottom - inset,
            animRadiusPx, animRadiusPx, rimPaint
        )

        // ⑥ 展开态底部「随主题色变化的下拉横条」（复刻图 1，下拉展开小窗！）
        if (isExpanded && currentState.type != IslandType.CHARGING) {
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
