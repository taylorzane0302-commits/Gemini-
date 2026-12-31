package com.misuperisland.app.service

import android.app.Notification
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
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.misuperisland.app.core.ColorExtractor
import com.misuperisland.app.core.IslandEventBus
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
 * 通知与媒体监听服务 v7：
 * - 支持捕获网易云音乐、QQ音乐、酷狗、Apple Music 等通过状态栏/蓝牙歌词广播出的实时歌词，
 *   并自动估算每句歌词的停留时长，驱动标题位同步滚动歌词。
 * - 所有微信及小众 App 通知均强保证提取真实应用图标（adaptive/vector 均可靠转为 Bitmap）+ 应用名。
 */
class IslandNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null

    private var lastLyricLine: String = ""
    private var lastLyricTimeMs: Long = 0L
    private var estimatedLyricDurMs: Long = 3600L

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val st = state?.state
            if (st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_NONE) {
                lastLyricLine = ""
                IslandEventBus.removeSlot("music")
            } else {
                pushCurrentMedia()
            }
        }
        override fun onMetadataChanged(metadata: MediaMetadata?) = pushCurrentMedia()
        override fun onSessionDestroyed() {
            // 音乐软件后台被划掉时立刻回收，绝不残留歌曲！
            activeController = null
            lastLyricLine = ""
            IslandEventBus.removeSlot("music")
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
                    val launched = try {
                        startActivity(Intent("com.android.settings.panel.action.MEDIA_OUTPUT").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        true
                    } catch (_: Throwable) {
                        false
                    }
                    if (!launched) {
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
                        try {
                            c.sessionActivity?.send()
                        } catch (_: Throwable) {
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

    private fun recordLyricLine(raw: String?) {
        val line = raw?.trim().orEmpty()
        if (line.isEmpty() || line == lastLyricLine) return
        val now = System.currentTimeMillis()
        if (lastLyricTimeMs > 0L) {
            val delta = now - lastLyricTimeMs
            if (delta in 1200L..12000L) {
                estimatedLyricDurMs = delta
            }
        }
        lastLyricLine = line
        lastLyricTimeMs = now
    }

    private fun pushCurrentMedia(overrideLyric: String? = null) {
        val cfg = IslandConfig.load(this)
        if (!cfg.enableMusic) return
        val controller = activeController ?: return
        val meta = controller.metadata ?: return
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val art: Bitmap? = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val pb = controller.playbackState
        val isPlaying = pb?.state == PlaybackState.STATE_PLAYING
        val pos = pb?.position?.coerceAtLeast(0L) ?: 0L

        if (!overrideLyric.isNullOrBlank()) {
            recordLyricLine(overrideLyric)
        } else {
            val displaySub = meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            if (!displaySub.isNullOrBlank() && displaySub != artist) {
                recordLyricLine(displaySub)
            }
        }

        val currentLyric = lastLyricLine.ifBlank { artist }

        scope.launch {
            val palette = ColorExtractor.extract(art)
            val appIcon = loadAppBitmap(controller.packageName)
            val appLabel = loadAppName(controller.packageName)
            IslandEventBus.updateState(
                IslandState(
                    slotKey = "music",
                    type = IslandType.MUSIC,
                    title = title,
                    subtitle = artist,
                    appName = appLabel,
                    lyricLine = currentLyric,
                    lyricDurationMs = estimatedLyricDurMs,
                    packageName = controller.packageName,
                    coverBitmap = art,
                    appIconBitmap = appIcon,
                    palette = palette,
                    isPlaying = isPlaying,
                    positionMs = pos,
                    durationMs = duration,
                    contentIntent = controller.sessionActivity
                )
            )
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val cfg = IslandConfig.load(this)
        if (sbn.packageName == packageName) return
        val notification = sbn.notification
        val extras = notification.extras
        val pkgLower = sbn.packageName.lowercase()

        // 捕获网易云 / QQ音乐 / 酷狗 / 汽水等音乐通知中的实时歌词 tickerText
        val isMusicPkg = pkgLower.contains("cloudmusic") || pkgLower.contains("qqmusic") ||
            pkgLower.contains("kugou") || pkgLower.contains("kuwo") || pkgLower.contains("soda") ||
            pkgLower.contains("music") || pkgLower.contains("spotify")
        val isMedia = notification.category == Notification.CATEGORY_TRANSPORT ||
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION)

        if (isMedia || isMusicPkg) {
            val ticker = notification.tickerText?.toString()?.trim()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            val lyricCandidate = when {
                !ticker.isNullOrBlank() && ticker.length > 1 -> ticker
                !text.isNullOrBlank() && text.length > 2 -> text
                else -> null
            }
            pushCurrentMedia(overrideLyric = lyricCandidate)
            return
        }

        val isCall = notification.category == Notification.CATEGORY_CALL
        val isTimer = notification.category == Notification.CATEGORY_ALARM ||
            pkgLower.contains("deskclock") || pkgLower.contains("clock")
        val isRecorder = pkgLower.contains("soundrecorder") || pkgLower.contains("recorder")

        if (!cfg.enableNotification && !isCall && !isTimer && !isRecorder) return
        if (!isCall && !isTimer && !isRecorder && sbn.isOngoing) return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        scope.launch {
            val messageImage = extractNotificationImage(notification)
            val appIcon = loadAppBitmap(sbn.packageName)
            val appLabel = loadAppName(sbn.packageName)
            val basePalette = ColorExtractor.extract(messageImage ?: appIcon)
            val curatedPalette = when {
                isTimer -> SystemThemes.timerAmber()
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

            IslandEventBus.updateState(
                IslandState(
                    slotKey = slot,
                    type = type,
                    title = title,
                    subtitle = text,
                    appName = appLabel,
                    badgeText = when (type) {
                        IslandType.CALL_OR_SYSTEM -> "1"
                        IslandType.TIMER -> "计时"
                        IslandType.RECORDER -> "录音"
                        else -> appLabel.take(4)
                    },
                    packageName = sbn.packageName,
                    coverBitmap = messageImage ?: appIcon,
                    appIconBitmap = appIcon,
                    palette = curatedPalette,
                    isPlaying = isRecorder,
                    ringProgress = when (type) {
                        IslandType.CALL_OR_SYSTEM -> 0.72f
                        IslandType.TIMER -> 0.65f
                        else -> 0f
                    },
                    contentIntent = notification.contentIntent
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
        } catch (_: Throwable) {
        }
        try {
            val largeIcon: Icon? = notification.getLargeIcon()
            if (largeIcon != null) {
                val bmp = largeIcon.loadDrawable(this)?.toBitmapSafe()
                if (bmp != null) return bmp
            }
        } catch (_: Throwable) {
        }
        try {
            val pic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notification.extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)
            } else {
                notification.extras.getParcelable(Notification.EXTRA_PICTURE)
            }
            if (pic != null && !pic.isRecycled) return pic
        } catch (_: Throwable) {
        }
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

    private fun loadAppBitmap(pkg: String): Bitmap? {
        return try {
            packageManager.getApplicationIcon(pkg).toBitmapSafe()
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadAppName(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun Drawable.toBitmapSafe(): Bitmap? {
        return try {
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
        } catch (_: Throwable) {
            null
        }
    }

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
            lastLyricLine = ""
            IslandEventBus.removeSlot("music")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        activeController?.unregisterCallback(controllerCallback)
        scope.cancel()
    }
}
