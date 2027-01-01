package com.misuperisland.app.core

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.util.TypedValue
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.min

/**
 * 真正的状态栏边界实时检测器（v13，专为小米 HyperOS 1.0.4.0 安卓 13 低功耗设计）：
 * - 仅扫描顶部 com.android.systemui 系统状态栏窗口（约 15~30 个节点），绝不扫描普通应用界面；
 * - 节点遍历后在 finally 中立即 recycle()，零 binder 泄漏；
 * - 带 1.5s 冷却节流，且仅在超级岛处于「可见 + 收起态」时触发，几乎零额外耗电；
 * - 明确跳过 VPN 图标（允许超级岛覆盖 VPN），精确测量左侧时间与右侧信号/Wi-Fi/电量真实像素边界。
 */
object StatusBarBoundsDetector {

    data class DetectionResult(
        val safeWidthPx: Float,
        val leftEdgePx: Int,
        val rightEdgePx: Int,
        val isLiveMeasured: Boolean,
        val timestampMs: Long
    )

    private const val MIN_SCAN_INTERVAL_MS = 1500L
    private const val MAX_DEPTH = 8
    private const val MAX_NODES = 64

    @Volatile
    private var lastScanMs: Long = 0L

    @Volatile
    private var cachedResult: DetectionResult? = null

    fun getCached(): DetectionResult? = cachedResult

    fun detectIfDue(service: AccessibilityService, force: Boolean = false): DetectionResult? {
        val now = SystemClock.uptimeMillis()
        if (!force && (now - lastScanMs) < MIN_SCAN_INTERVAL_MS) {
            return cachedResult
        }
        lastScanMs = now
        val result = scanNow(service)
        if (result != null) {
            cachedResult = result
        }
        return cachedResult
    }

    private fun scanNow(service: AccessibilityService): DetectionResult? {
        val dm = service.resources.displayMetrics
        val screenW = dm.widthPixels
        if (screenW <= 0) return null
        val density = dm.density
        val statusBarMaxH = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 52f, dm).toInt()
        val padPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 6f, dm)
        val minIslandW = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 92f, dm)
        val centerX = screenW / 2f

        var statusRoot: AccessibilityNodeInfo? = null
        val winRect = Rect()
        try {
            val windows: List<AccessibilityWindowInfo> = service.windows ?: emptyList()
            for (win in windows) {
                if (win.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                win.getBoundsInScreen(winRect)
                if (winRect.top > statusBarMaxH || winRect.bottom > statusBarMaxH * 2 || winRect.height() <= 0) continue
                val root = win.root ?: continue
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg == "com.android.systemui" || pkg.contains("systemui")) {
                    statusRoot = root
                    break
                } else {
                    try { root.recycle() } catch (_: Throwable) {}
                }
            }

            if (statusRoot == null) {
                return fallbackResult(service, screenW, density, isLive = false)
            }

            var leftClusterRight = 0
            var rightClusterLeft = screenW
            var foundLeft = false
            var foundRight = false
            var visited = 0
            val nodeRect = Rect()

            fun walk(node: AccessibilityNodeInfo, depth: Int) {
                if (depth > MAX_DEPTH || visited >= MAX_NODES) return
                visited++

                node.getBoundsInScreen(nodeRect)
                if (nodeRect.width() <= 0 || nodeRect.height() <= 0 || nodeRect.bottom > statusBarMaxH + 12) {
                    return
                }

                val childCount = node.childCount
                val viewId = node.viewIdResourceName?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                val txt = node.text?.toString()?.lowercase().orEmpty()

                // 明确允许覆盖 VPN 图标：遇到 VPN 节点直接跳过不计入避让边界
                val isVpn = viewId.contains("vpn") || desc.contains("vpn") || txt == "vpn"
                if (isVpn) return

                val isLeafOrIcon = childCount == 0 ||
                    viewId.contains("clock") ||
                    viewId.contains("battery") ||
                    viewId.contains("wifi") ||
                    viewId.contains("mobile") ||
                    viewId.contains("signal") ||
                    desc.isNotBlank() ||
                    txt.isNotBlank()

                val isFullSpanContainer = nodeRect.width() > screenW * 0.42f

                if (isLeafOrIcon && !isFullSpanContainer && node.isVisibleToUser) {
                    val nodeCenter = nodeRect.centerX()
                    val isLikelyLeft = viewId.contains("clock") ||
                        (nodeCenter < screenW * 0.42f && nodeRect.right < screenW * 0.52f)
                    val isLikelyRight = viewId.contains("battery") ||
                        viewId.contains("wifi") ||
                        viewId.contains("mobile") ||
                        viewId.contains("signal") ||
                        (nodeCenter > screenW * 0.58f && nodeRect.left > screenW * 0.48f)

                    if (isLikelyLeft) {
                        if (nodeRect.right > leftClusterRight) {
                            leftClusterRight = nodeRect.right
                            foundLeft = true
                        }
                    } else if (isLikelyRight) {
                        if (nodeRect.left < rightClusterLeft) {
                            rightClusterLeft = nodeRect.left
                            foundRight = true
                        }
                    }
                }

                for (i in 0 until childCount) {
                    if (visited >= MAX_NODES) break
                    val child = node.getChild(i) ?: continue
                    try {
                        walk(child, depth + 1)
                    } finally {
                        try { child.recycle() } catch (_: Throwable) {}
                    }
                }
            }

            walk(statusRoot, 0)

            // 如果系统 UI 某个区域未暴露节点，则单侧使用安全保底值，避免过度误缩或挡死
            val isLandscape = service.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val fallbackLeft = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, if (isLandscape) 86f else 92f, dm
            ).toInt()
            val fallbackRight = screenW - TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, if (isLandscape) 108f else 104f, dm
            ).toInt()

            val effectiveLeft = if (foundLeft) leftClusterRight else fallbackLeft
            val effectiveRight = if (foundRight) rightClusterLeft else fallbackRight

            val safeHalf = min(
                centerX - (effectiveLeft + padPx),
                (effectiveRight - padPx) - centerX
            )
            val safeW = (safeHalf * 2f).coerceAtLeast(minIslandW)
            return DetectionResult(
                safeWidthPx = safeW,
                leftEdgePx = effectiveLeft,
                rightEdgePx = effectiveRight,
                isLiveMeasured = foundLeft || foundRight,
                timestampMs = SystemClock.uptimeMillis()
            )
        } catch (_: Throwable) {
            return fallbackResult(service, screenW, density, isLive = false)
        } finally {
            try { statusRoot?.recycle() } catch (_: Throwable) {}
        }
    }

    private fun fallbackResult(
        service: AccessibilityService,
        screenW: Int,
        density: Float,
        isLive: Boolean
    ): DetectionResult {
        val isLandscape = service.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val leftDp = if (isLandscape) 86f else 96f
        val rightDp = if (isLandscape) 110f else 108f
        val leftPx = (leftDp * density).toInt()
        val rightPx = screenW - (rightDp * density).toInt()
        val safeW = (rightPx - leftPx).toFloat().coerceAtLeast(96f * density)
        return DetectionResult(safeW, leftPx, rightPx, isLive, SystemClock.uptimeMillis())
    }
}
