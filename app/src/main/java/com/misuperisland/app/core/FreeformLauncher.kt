package com.misuperisland.app.core

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle

/**
 * 全应用小窗与秒开启动器（v19，专为小米 HyperOS 1.0.4.0 安卓 13 优化）：
 * - 移除会导致澎湃 OS 1.0 误触发分屏卡顿的 FLAG_ACTIVITY_LAUNCH_ADJACENT；
 * - 跳转优先使用单实例快启与无延迟 PendingIntent，消除点击后等待感。
 */
object FreeformLauncher {

    private const val WINDOWING_MODE_FREEFORM = 5

    private fun buildFreeformBundle(context: Context): Bundle {
        val options = ActivityOptions.makeBasic()
        val dm = context.resources.displayMetrics
        val w = (dm.widthPixels * 0.80f).toInt()
        val h = (dm.heightPixels * 0.58f).toInt()
        val left = (dm.widthPixels - w) / 2
        val top = (dm.heightPixels * 0.14f).toInt()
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
                val opt = ActivityOptions.makeBasic().apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                    }
                }
                pendingIntent.send(context, 0, null, null, null, null, opt.toBundle())
                return true
            } catch (_: Throwable) {
                try {
                    pendingIntent.send()
                    return true
                } catch (_: Throwable) {
                }
            }
        }
        if (!packageName.isNullOrBlank()) {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                )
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

        // ① 优先以自由小窗打开该消息对应的原页面
        if (pendingIntent != null) {
            try {
                pendingIntent.send(context, 0, null, null, null, null, bundle)
                return true
            } catch (_: Throwable) {
            }
        }

        // ② 回退：单实例快启小窗（去掉会导致 HyperOS 1.0 卡顿的 LAUNCH_ADJACENT / MULTIPLE_TASK）
        if (!packageName.isNullOrBlank()) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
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
