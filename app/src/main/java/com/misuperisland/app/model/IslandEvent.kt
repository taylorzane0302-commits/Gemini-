package com.misuperisland.app.model

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Color

enum class IslandType {
    IDLE,
    MUSIC,
    TIMER,
    RECORDER,
    CHARGING,
    CALL_OR_SYSTEM,
    NOTIFICATION
}

data class IslandPalette(
    val baseColor: Int = Color.parseColor("#18191E"),
    val spotlightGlow: Int = Color.parseColor("#4A4F5A"),
    val ambientWash: Int = Color.parseColor("#2B2D35"),
    val accentColor: Int = Color.parseColor("#E5E7EE"),
    val isMonochrome: Boolean = false
)

data class IslandState(
    val slotKey: String = "default",
    val type: IslandType = IslandType.IDLE,
    val title: String = "",
    val subtitle: String = "",
    val appName: String = "",
    val badgeText: String = "",
    val lyricLine: String = "",
    val lyricDurationMs: Long = 3600L,
    val lrcKey: String = "",
    val isLiveBtLyric: Boolean = false,
    val packageName: String? = null,
    val coverBitmap: Bitmap? = null,
    val appIconBitmap: Bitmap? = null,
    val palette: IslandPalette = IslandPalette(),
    val isPlaying: Boolean = false,
    val isLiked: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val batteryLevel: Int = 0,
    val chargingWatts: Int = 0,
    val isFastCharging: Boolean = false,
    val ringProgress: Float = 0f,
    val contentIntent: PendingIntent? = null,
    val snoozeIntent: PendingIntent? = null,
    val dismissIntent: PendingIntent? = null,
    val likeIntent: PendingIntent? = null,
    val supportsFreeform: Boolean = false,
    val isAlarmRinging: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)
