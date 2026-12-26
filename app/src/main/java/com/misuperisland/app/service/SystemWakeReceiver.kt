package com.misuperisland.app.service

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.service.notification.NotificationListenerService
import com.misuperisland.app.core.IslandEventBus
import com.misuperisland.app.model.IslandConfig
import com.misuperisland.app.model.IslandState
import com.misuperisland.app.model.IslandType
import kotlin.math.abs

/**
 * 即使划掉设置界面后台，系统仍会在开机、插拔充电器时静态唤醒本接收器，
 * 立即触发快充岛并尝试重新绑定通知监听服务（接近原生体验）。
 */
class SystemWakeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                try {
                    NotificationListenerService.requestRebind(
                        ComponentName(context, IslandNotificationListener::class.java)
                    )
                } catch (_: Throwable) {
                }
            }
            Intent.ACTION_POWER_CONNECTED -> {
                val cfg = IslandConfig.load(context)
                if (!cfg.enableCharging) return
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
                val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (scale > 0) (level * 100 / scale) else level
                val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                val isFast = plugged == BatteryManager.BATTERY_PLUGGED_AC
                var estWatts = 0
                try {
                    val ua = abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                    val mv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4000) ?: 4000
                    estWatts = ((ua / 1_000_000.0) * (mv / 1000.0)).toInt().coerceIn(5, 90)
                } catch (_: Throwable) {
                }
                val watts = if (estWatts > 0) estWatts else if (isFast) 33 else 10
                IslandEventBus.updateState(
                    IslandState(
                        type = IslandType.CHARGING,
                        title = "${watts}W",
                        subtitle = "$pct%",
                        batteryLevel = pct,
                        chargingWatts = watts,
                        isFastCharging = isFast
                    )
                )
            }
            Intent.ACTION_POWER_DISCONNECTED -> {
                val cur = IslandEventBus.state.value
                if (cur.type == IslandType.CHARGING) {
                    IslandEventBus.updateState(IslandState(type = IslandType.IDLE))
                }
            }
        }
    }
}
