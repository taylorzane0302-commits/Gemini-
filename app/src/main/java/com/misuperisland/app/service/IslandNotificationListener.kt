package com.misuperisland.app.service

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.misuperisland.app.core.ColorExtractor
import com.misuperisland.app.core.IslandEventBus
import com.misuperisland.app.core.LrcFetcher
import com.misuperisland.app.core.MediaCommand
import com.misuperisland.app.core.SystemThemes
import com.misuperisland.app.model.IslandConfig
import com.misuperisland.app.model.IslandState
import com.misuperisland.app.model.IslandType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 通知与媒体监听服务 v10（专为小米 HyperOS 1.0.4.0.TGACNXM 安卓 13 优化）：
 * - 精准识别网易云音乐「蓝牙歌词 / 车载歌词」对 MediaMetadata.TITLE 的实时覆写！
 * - 自动过滤「网易云音乐正在播放 / 正在播放 / 暂停中」等无效占位文本，
 *   保持真实歌名稳定显示，同时把每一句真歌词同步推送给滚动歌词控件。
 */
class IslandNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null

    private var realSongTitle: String = ""
    private var currentArtist: String = ""
    private var currentAlbum: String = ""
    private var lastTrackKey: String = ""
    private var lastDurationMs: Long = -1L
    private var lastLyricLine: String = ""
    private var lastLyricTimeMs: Long = 0L
    private var estimatedLyricDurMs: Long = 3600L
    private var isLiveBtLyric: Boolean = false
    private var lastFetchedLrcKey: String = ""
    private var musicLikeIntent: PendingIntent? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingMusicRemove = Runnable {
        resetLyricState()
        IslandEventBus.removeSlot("music")
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val st = state?.state
            if (st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_NONE) {
                mainHandler.removeCallbacks(pendingMusicRemove)
                mainHandler.postDelayed(pendingMusicRemove, 480L)
            } else {
                mainHandler.removeCallbacks(pendingMusicRemove)
                pushCurrentMedia()
            }
        }
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            mainHandler.removeCallbacks(pendingMusicRemove)
            pushCurrentMedia()
        }
        override fun onSessionDestroyed() {
            activeController = null
            mainHandler.removeCallbacks(pendingMusicRemove)
            mainHandler.postDelayed(pendingMusicRemove, 480L)
        }
    }

    private fun resetLyricState() {
        realSongTitle = ""
        currentArtist = ""
        currentAlbum = ""
        lastTrackKey = ""
        lastDurationMs = -1L
        lastLyricLine = ""
        lastLyricTimeMs = 0L
        isLiveBtLyric = false
        lastFetchedLrcKey = ""
        musicLikeIntent = null
        IslandEventBus.updateSyncedLyrics("", emptyList())
    }

    private fun isMetadataEcho(candidate: String): Boolean {
        val c = candidate.trim().lowercase()
        if (c.isEmpty()) return true
        val t = realSongTitle.trim().lowercase()
        val a = currentArtist.trim().lowercase()
        val al = currentAlbum.trim().lowercase()
        if (t.isNotEmpty() && c == t) return true
        if (a.isNotEmpty() && c == a) return true
        if (al.isNotEmpty() && c == al) return true
        if (t.isNotEmpty() && a.isNotEmpty() && (c == "$t - $a" || c == "$t · $a" || c == "$a - $t")) return true
        if (a.isNotEmpty() && al.isNotEmpty() && (c == "$a - $al" || c == "$a · $al" || c == "$al - $a" || c == "$al · $a")) return true
        return false
    }

    private fun isJunkLyric(text: String?): Boolean {
        if (text.isNullOrBlank()) return true
        val t = text.trim()
        return t.length <= 1 ||
            t.contains("正在播放") ||
            t.contains("暂停中") ||
            t == "网易云音乐" ||
            t == "QQ音乐" ||
            t == "酷狗音乐" ||
            t == "汽水音乐" ||
            t.startsWith("点击")
    }

    private fun recordLyricLine(raw: String?, fromBtTitle: Boolean = false) {
        if (isJunkLyric(raw)) return
        val line = raw!!.trim()
        if (line == lastLyricLine || isMetadataEcho(line)) return
        val now = System.currentTimeMillis()
        if (lastLyricTimeMs > 0L) {
            val delta = now - lastLyricTimeMs
            if (delta in 1100L..12000L) {
                estimatedLyricDurMs = delta
            }
        }
        lastLyricLine = line
        lastLyricTimeMs = now
        if (fromBtTitle) {
            isLiveBtLyric = true
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        mediaSessionManager = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
        try {
            val cn = ComponentName(this, IslandNotificationListener::class.java)
            mediaSessionManager?.addOnActiveSessionsChangedListener({ list -> bindMediaController(list) }, cn)
            bindMediaController(mediaSessionManager?.getActiveSessions(cn))
        } catch (_: Throwable) {
        }

        scope.launch {
            IslandEventBus.mediaCommand.collectLatest { cmd ->
                if (cmd == MediaCommand.OPEN_OUTPUT_SWITCHER) {
                    val ok = try {
                        startActivity(Intent("com.android.settings.panel.action.MEDIA_OUTPUT").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        true
                    } catch (_: Throwable) {
                        false
                    }
                    if (!ok) {
                        try {
                            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Throwable) {
                        }
                    }
                    return@collectLatest
                }
                if (activeController == null) {
                    try {
                        val cn = ComponentName(this@IslandNotificationListener, IslandNotificationListener::class.java)
                        bindMediaController(mediaSessionManager?.getActiveSessions(cn))
                    } catch (_: Throwable) {
                    }
                }
                val c = activeController ?: return@collectLatest
                when (cmd) {
                    MediaCommand.PLAY_PAUSE -> {
                        val isPlaying = c.playbackState?.state == PlaybackState.STATE_PLAYING
                        if (isPlaying) c.transportControls.pause() else c.transportControls.play()
                    }
                    MediaCommand.NEXT -> c.transportControls.skipToNext()
                    MediaCommand.PREVIOUS -> c.transportControls.skipToPrevious()
                    MediaCommand.OPEN_APP -> {
                        try { c.sessionActivity?.send() } catch (_: Throwable) {}
                    }
                    MediaCommand.LIKE -> {
                        var dispatched = false
                        musicLikeIntent?.let { pi ->
                            try {
                                pi.send()
                                dispatched = true
                            } catch (_: Throwable) {}
                        }
                        if (!dispatched) {
                            val customLike = c.playbackState?.customActions?.firstOrNull { act ->
                                val key = act.action.orEmpty()
                                val label = act.name?.toString().orEmpty()
                                key.contains("LIKE", ignoreCase = true) ||
                                    key.contains("FAVORITE", ignoreCase = true) ||
                                    label.contains("喜欢") ||
                                    label.contains("收藏") ||
                                    label.contains("红心")
                            }
                            if (customLike != null) {
                                try {
                                    c.transportControls.sendCustomAction(customLike, null)
                                } catch (_: Throwable) {}
                            }
                        }
                    }
                    MediaCommand.OPEN_OUTPUT_SWITCHER -> Unit
                }
            }
        }

        scope.launch {
            IslandEventBus.seekCommand.collectLatest { posMs ->
                activeController?.transportControls?.seekTo(posMs)
            }
        }
    }

    private fun bindMediaController(controllers: List<MediaController>?) {
        activeController?.unregisterCallback(controllerCallback)
        activeController = controllers?.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers?.firstOrNull()
        activeController?.registerCallback(controllerCallback)
        pushCurrentMedia()
    }

    private fun pushCurrentMedia(overrideLyric: String? = null) {
        val cfg = IslandConfig.load(this)
        if (!cfg.enableMusic) return
        val controller = activeController ?: return
        val meta = controller.metadata ?: return

        val rawTitle = meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
        val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
        val duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val art: Bitmap? = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val pb = controller.playbackState
        val isPlaying = pb?.state == PlaybackState.STATE_PLAYING
        val pos = pb?.position?.coerceAtLeast(0L) ?: 0L

        // 判断是否为同一首歌（网易云蓝牙歌词会用每句歌词覆写 METADATA_KEY_TITLE！）
        val trackSignature = "${controller.packageName}|$album|$duration"
        val isSameTrack = (duration > 0L && duration == lastDurationMs) && (trackSignature == lastTrackKey)

        if (!isSameTrack || realSongTitle.isBlank()) {
            // 新歌首帧：保存真实歌名、歌手、专辑，严禁把专辑名误认成歌词！
            realSongTitle = rawTitle.ifBlank { album }
            currentArtist = artist
            currentAlbum = album
            lastTrackKey = trackSignature
            lastDurationMs = duration
            lastLyricLine = ""
            isLiveBtLyric = false
        } else {
            if (artist.isNotBlank()) currentArtist = artist
            if (album.isNotBlank()) currentAlbum = album
            if (rawTitle.isNotBlank() && rawTitle != realSongTitle && !isJunkLyric(rawTitle) && !isMetadataEcho(rawTitle)) {
                // 同一首歌期间 TITLE 频繁变化 -> 这就是网易云/QQ音乐的蓝牙歌词！
                recordLyricLine(rawTitle, fromBtTitle = true)
            }
        }

        if (!isJunkLyric(overrideLyric) && !isMetadataEcho(overrideLyric!!)) {
            recordLyricLine(overrideLyric, fromBtTitle = false)
        }

        val lrcKey = LrcFetcher.makeKey(realSongTitle, currentArtist, currentAlbum)
        if (lrcKey != lastFetchedLrcKey && realSongTitle.isNotBlank()) {
            lastFetchedLrcKey = lrcKey
            val fetchTitle = realSongTitle
            val fetchArtist = currentArtist
            val fetchAlbum = currentAlbum
            val fetchDur = duration
            scope.launch(Dispatchers.IO) {
                val cues = LrcFetcher.fetchSyncedLyricsBlocking(fetchTitle, fetchArtist, fetchAlbum, fetchDur)
                if (lastFetchedLrcKey == lrcKey) {
                    IslandEventBus.updateSyncedLyrics(lrcKey, cues)
                }
            }
        }

        scope.launch {
            val palette = ColorExtractor.extract(art)
            val appIcon = loadAppBitmap(controller.packageName)
            val appLabel = loadAppName(controller.packageName)
            IslandEventBus.updateState(
                IslandState(
                    slotKey = "music",
                    type = IslandType.MUSIC,
                    title = realSongTitle.ifBlank { rawTitle },
                    subtitle = currentArtist,
                    appName = appLabel,
                    lyricLine = lastLyricLine,
                    lyricDurationMs = estimatedLyricDurMs,
                    lrcKey = lrcKey,
                    isLiveBtLyric = isLiveBtLyric,
                    packageName = controller.packageName,
                    coverBitmap = art,
                    appIconBitmap = appIcon,
                    palette = palette,
                    isPlaying = isPlaying,
                    positionMs = pos,
                    durationMs = duration,
                    contentIntent = controller.sessionActivity,
                    likeIntent = musicLikeIntent,
                    supportsFreeform = true
                )
            )
        }
    }

    private val ignoredPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.vending",
        "com.google.android.gms",
        "com.miui.contentextension", // 传送门
        "com.miui.securitycenter",   // 手机管家/安全中心
        "com.miui.powerkeeper",      // 电量与性能
        "com.miui.daemon",
        "com.miui.misound",          // 全场景音乐/音效服务
        "com.xiaomi.misound",
        "com.miui.touchassistant",   // 悬浮球
        "com.xiaomi.mirror",         // 跨屏协作常驻
        "com.miui.core"
    )

    private fun isNoisySystemNotification(pkg: String, title: String, text: String): Boolean {
        val p = pkg.lowercase()
        if (ignoredPackages.any { p == it || p.startsWith("$it.") }) return true
        val combined = "$title $text"
        return combined.contains("全场景音乐") ||
            combined.contains("传送门") ||
            combined.contains("正在运行") ||
            combined.contains("正在后台运行") ||
            combined.contains("点按即可了解详情") ||
            combined.contains("停止应用") ||
            combined.contains("正在显示在其他应用的上层") ||
            combined.contains("无障碍") ||
            combined.contains("超级岛运行中")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val cfg = IslandConfig.load(this)
        if (sbn.packageName == packageName) return
        val notification = sbn.notification
        val extras = notification.extras
        val pkgLower = sbn.packageName.lowercase()

        val isMusicPkg = pkgLower.contains("cloudmusic") || pkgLower.contains("qqmusic") ||
            pkgLower.contains("kugou") || pkgLower.contains("kuwo") || pkgLower.contains("soda") ||
            pkgLower.contains("music") || pkgLower.contains("spotify")
        val isMedia = notification.category == Notification.CATEGORY_TRANSPORT ||
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION)

        if (isMedia || isMusicPkg) {
            notification.actions?.firstOrNull { act ->
                val t = act.title?.toString().orEmpty()
                t.contains("喜欢") || t.contains("收藏") || t.contains("红心")
            }?.actionIntent?.let { pi ->
                musicLikeIntent = pi
            }
            val ticker = notification.tickerText?.toString()?.trim()
            // 仅当 tickerText 不是歌名/歌手/专辑的回显时才作为歌词候选；
            // 绝不再拿 EXTRA_TEXT（很多播放器会填专辑名如 folklore (deluxe version)）冒充歌词！
            val lyricCandidate = if (!isJunkLyric(ticker) && !isMetadataEcho(ticker!!)) ticker else null
            pushCurrentMedia(overrideLyric = lyricCandidate)
            return
        }

        val isCall = notification.category == Notification.CATEGORY_CALL
        val isTimer = notification.category == Notification.CATEGORY_ALARM ||
            pkgLower.contains("deskclock") || pkgLower.contains("clock")
        val isRecorder = pkgLower.contains("soundrecorder") || pkgLower.contains("recorder")

        if (!cfg.enableNotification && !isCall && !isTimer && !isRecorder) return
        val isOngoingFlag = sbn.isOngoing || ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        if (!isCall && !isTimer && !isRecorder && isOngoingFlag) return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        if (!isCall && !isTimer && !isRecorder && isNoisySystemNotification(sbn.packageName, title, text)) return

        scope.launch {
            val messageImage = extractNotificationImage(notification)
            val appIcon = loadAppBitmap(sbn.packageName)
            val appLabel = loadAppName(sbn.packageName)
            val basePalette = ColorExtractor.extract(messageImage ?: appIcon)
            val isAlarmRingingHint = isTimer && (
                notification.category == Notification.CATEGORY_ALARM ||
                    title.contains("响铃") || text.contains("响铃") ||
                    title.contains("闹钟") || text.contains("闹钟")
                )
            val curatedPalette = when {
                isAlarmRingingHint -> SystemThemes.timerAmber()
                isTimer -> SystemThemes.timerBlue()
                isRecorder -> SystemThemes.recorderCrimson()
                isCall -> SystemThemes.callEmerald()
                else -> SystemThemes.forAppPackage(sbn.packageName, basePalette)
            }
            val type = when {
                isCall -> IslandType.CALL_OR_SYSTEM
                isTimer -> IslandType.TIMER
                isRecorder -> IslandType.RECORDER
                else -> IslandType.NOTIFICATION
            }
            val slot = when (type) {
                IslandType.TIMER -> "timer"
                IslandType.RECORDER -> "recorder"
                IslandType.CALL_OR_SYSTEM -> "call"
                else -> "notif"
            }

            var snoozePi: PendingIntent? = null
            var dismissPi: PendingIntent? = null
            notification.actions?.forEach { act ->
                val label = act.title?.toString().orEmpty()
                when {
                    label.contains("稍后") || label.contains("贪睡") || label.contains("暂停") -> snoozePi = act.actionIntent
                    label.contains("关闭") || label.contains("停止") || label.contains("忽略") || label.contains("取消") -> dismissPi = act.actionIntent
                }
            }
            val isAlarmRinging = isTimer && (
                notification.category == Notification.CATEGORY_ALARM ||
                    title.contains("响铃") || text.contains("响铃") ||
                    title.contains("闹钟") || text.contains("闹钟")
                )
            val supportsFreeform = (type == IslandType.NOTIFICATION)

            IslandEventBus.updateState(
                IslandState(
                    slotKey = slot,
                    type = type,
                    title = title,
                    subtitle = text,
                    appName = appLabel,
                    badgeText = when {
                        type == IslandType.CALL_OR_SYSTEM -> "1"
                        isAlarmRinging -> "响铃"
                        type == IslandType.TIMER -> "计时"
                        type == IslandType.RECORDER -> "录音"
                        else -> appLabel.take(4)
                    },
                    packageName = sbn.packageName,
                    coverBitmap = messageImage ?: appIcon,
                    appIconBitmap = appIcon,
                    palette = curatedPalette,
                    isPlaying = isRecorder,
                    ringProgress = when {
                        isAlarmRinging -> 1.0f
                        type == IslandType.CALL_OR_SYSTEM -> 1.0f
                        type == IslandType.TIMER -> 0.65f
                        else -> 0f
                    },
                    contentIntent = notification.contentIntent,
                    snoozeIntent = snoozePi,
                    dismissIntent = dismissPi,
                    supportsFreeform = supportsFreeform,
                    isAlarmRinging = isAlarmRinging
                )
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun extractNotificationImage(notification: Notification): Bitmap? {
        try {
            val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            val lastSenderIcon = style?.messages?.lastOrNull()?.person?.icon
            if (lastSenderIcon != null) {
                val bmp = lastSenderIcon.toIcon(this).loadDrawable(this)?.toBitmapSafe()
                if (bmp != null) return bmp
            }
        } catch (_: Throwable) {}
        try {
            val largeIcon: Icon? = notification.getLargeIcon()
            if (largeIcon != null) {
                val bmp = largeIcon.loadDrawable(this)?.toBitmapSafe()
                if (bmp != null) return bmp
            }
        } catch (_: Throwable) {}
        try {
            val pic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notification.extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)
            } else {
                notification.extras.getParcelable(Notification.EXTRA_PICTURE)
            }
            if (pic != null && !pic.isRecycled) return pic
        } catch (_: Throwable) {}
        return try {
            val legacy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notification.extras.getParcelable(Notification.EXTRA_LARGE_ICON, Bitmap::class.java)
            } else {
                notification.extras.getParcelable(Notification.EXTRA_LARGE_ICON)
            }
            legacy?.takeIf { !it.isRecycled }
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadAppBitmap(pkg: String): Bitmap? = try {
        packageManager.getApplicationIcon(pkg).toBitmapSafe()
    } catch (_: Throwable) { null }

    private fun loadAppName(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { "" }

    private fun Drawable.toBitmapSafe(): Bitmap? = try {
        if (this is BitmapDrawable && bitmap != null && !bitmap.isRecycled) {
            bitmap
        } else {
            val w = if (intrinsicWidth > 0) intrinsicWidth.coerceAtMost(192) else 96
            val h = if (intrinsicHeight > 0) intrinsicHeight.coerceAtMost(192) else 96
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            setBounds(0, 0, canvas.width, canvas.height)
            draw(canvas)
            bmp
        }
    } catch (_: Throwable) { null }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val pkgLower = sbn.packageName.lowercase()
        when {
            pkgLower.contains("deskclock") || pkgLower.contains("clock") -> IslandEventBus.removeSlot("timer")
            pkgLower.contains("soundrecorder") || pkgLower.contains("recorder") -> IslandEventBus.removeSlot("recorder")
            pkgLower.contains("incallui") || pkgLower.contains("telecom") -> IslandEventBus.removeSlot("call")
        }
        val isMedia = sbn.notification.category == Notification.CATEGORY_TRANSPORT ||
            sbn.notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        val cur = IslandEventBus.state.value
        if (isMedia || (cur.type == IslandType.MUSIC && cur.packageName == sbn.packageName)) {
            mainHandler.removeCallbacks(pendingMusicRemove)
            mainHandler.postDelayed(pendingMusicRemove, 480L)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(pendingMusicRemove)
        activeController?.unregisterCallback(controllerCallback)
        scope.cancel()
    }
}
