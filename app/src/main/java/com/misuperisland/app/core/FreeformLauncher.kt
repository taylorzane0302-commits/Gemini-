package com.misuperisland.app.core

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle

/**
 * 全应用小窗启动器（适配小米澎湃 OS / MIUI 自由窗口，兼容微信/QQ/网易云/小众 App）：
 * - 优先携带 WINDOWING_MODE_FREEFORM + 居中小窗 bounds 启动该条消息的 PendingIntent；
 * - 若受限，补充 MIUI 扩展标志并尝试通过包名拉起小窗；
 * - 最后平滑降级为直接打开原页面。
 */
object FreeformLauncher {

    private const val WINDOWING_MODE_FREEFORM = 5

    private fun buildFreeformBundle(context: Context): Bundle {
        val options = ActivityOptions.makeBasic()
        val dm = context.resources.displayMetrics
        val w = (dm.widthPixels * 0.80f).toInt()
        val h = (dm.heightPixels * 0.58f).toInt()
        val left = (dm.widthPixels - w) / 2
        val top = (dm.heightPixels * 0.13f).toInt()
        options.launchBounds = Rect(left, top, left + w, top + h)

        try {
            val method = options.javaClass.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
            method.invoke(options, WINDOWING_MODE_FREEFORM)
        } catch (_: Throwable) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            options.setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            )
        }
        val bundle = options.toBundle()
        bundle.putInt("android.activity.windowingMode", WINDOWING_MODE_FREEFORM)
        bundle.putInt("miui.intent.extra.FREEFORM_WINDOW_MODE", 1)
        return bundle
    }

    fun openDirectly(context: Context, packageName: String?, pendingIntent: PendingIntent?): Boolean {
        if (pendingIntent != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val opt = ActivityOptions.makeBasic().apply {
                        setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                    }
                    pendingIntent.send(context, 0, null, null, null, null, opt.toBundle())
                } else {
                    pendingIntent.send()
                }
                return true
            } catch (_: Throwable) {
            }
        }
        if (!packageName.isNullOrBlank()) {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return try {
                    context.startActivity(intent)
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        }
        return false
    }

    fun openInFreeform(context: Context, packageName: String?, pendingIntent: PendingIntent?): Boolean {
        val bundle = buildFreeformBundle(context)

        // ① 优先以小窗打开这条消息对应的页面（如微信某联系人聊天窗）
        if (pendingIntent != null) {
            try {
                pendingIntent.send(context, 0, null, null, null, null, bundle)
                return true
            } catch (_: Throwable) {
            }
        }

        // ② 回退：以包名拉起小窗（覆盖绝大多数第三方与不太知名的 App）
        if (!packageName.isNullOrBlank()) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
                )
                try {
                    context.startActivity(launchIntent, bundle)
                    return true
                } catch (_: Throwable) {
                    return openDirectly(context, packageName, pendingIntent)
                }
            }
        }
        return openDirectly(context, packageName, pendingIntent)
    }
}
