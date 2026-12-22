package com.botmacro.runner

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.random.Random

class MacroAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: MacroAccessibilityService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    @Volatile
    private var isRunning = false
    @Volatile
    private var currentForegroundPkg: String? = null
    private var currentThread: Thread? = null
    var onStateChanged: ((Boolean) -> Unit)? = null
    var onStatusMessage: ((String) -> Unit)? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        stopMacro()
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            if (!pkg.isNullOrEmpty() &&
                pkg != packageName &&
                pkg != "com.android.systemui" &&
                !pkg.contains("inputmethod")
            ) {
                currentForegroundPkg = pkg
            }
        }
    }

    override fun onInterrupt() {
        stopMacro()
    }

    fun isMacroRunning(): Boolean = isRunning

    private fun getLockedTargetPackage(): String {
        val prefs = getSharedPreferences("botmacro_ui", MODE_PRIVATE)
        return (prefs.getString("target_pkg", "") ?: "").trim()
    }

    private fun isInsideLockedApp(lockedPkg: String): Boolean {
        if (lockedPkg.isEmpty()) return true
        val activeRootPkg = rootInActiveWindow?.packageName?.toString()
        val fg = if (!activeRootPkg.isNullOrEmpty() &&
            activeRootPkg != packageName &&
            activeRootPkg != "com.android.systemui" &&
            !activeRootPkg.contains("inputmethod")
        ) {
            activeRootPkg
        } else {
            currentForegroundPkg
        }
        return fg == null || fg == lockedPkg
    }

    fun startMacro() {
        if (isRunning) return
        val jsonText = MacroStorage.loadActiveMacroJson(this)
        val root = JSONObject(jsonText)
        val steps = root.getJSONArray("steps")
        if (steps.length() == 0) return

        val refW = root.optInt("screenWidth", 1080).toFloat()
        val refH = root.optInt("screenHeight", 2400).toFloat()
        val loopCount = root.optInt("loopCount", 0)
        val speed = root.optDouble("speedMultiplier", 1.0)
        val jitterPx = root.optInt("jitterPx", 8)
        val jitterMs = root.optInt("jitterMs", 150)

        val (realW, realH) = getDeviceResolution()
        val scaleX = realW / refW
        val scaleY = realH / refH

        isRunning = true
        handler.post { onStateChanged?.invoke(true) }
        currentThread = Thread {
            var iteration = 0
            while (isRunning && (loopCount == 0 || iteration < loopCount)) {
                iteration++
                for (i in 0 until steps.length()) {
                    if (!isRunning) break

                    // Enforce running ONLY inside the user-selected APK
                    val lockedPkg = getLockedTargetPackage()
                    while (isRunning && !isInsideLockedApp(lockedPkg)) {
                        handler.post { onStatusMessage?.invoke("Paused: open selected APK") }
                        Thread.sleep(600)
                    }
                    if (!isRunning) break
                    handler.post { onStatusMessage?.invoke("Loop #$iteration · Step ${i + 1}/${steps.length()}") }
                    val step = steps.getJSONObject(i)
                    val type = step.getString("type")
                    val x = step.optDouble("x", 540.0).toFloat() * scaleX
                    val y = step.optDouble("y", 1200.0).toFloat() * scaleY
                    val x2 = step.optDouble("x2", x.toDouble()).toFloat() * scaleX
                    val y2 = step.optDouble("y2", y.toDouble()).toFloat() * scaleY
                    val dur = max(40L, (step.optLong("durationMs", 80L) / speed).toLong())
                    val delayAfter = max(0L, (step.optLong("delayAfterMs", 400L) / speed).toLong())

                    when (type) {
                        "tap" -> dispatchTap(applyJitter(x, jitterPx), applyJitter(y, jitterPx), dur)
                        "like_if_unliked" -> {
                            if (!isAlreadyLikedAt(x, y)) {
                                dispatchTap(applyJitter(x, jitterPx), applyJitter(y, jitterPx), dur)
                            }
                        }
                        "long_press" -> dispatchTap(applyJitter(x, jitterPx), applyJitter(y, jitterPx), dur)
                        "swipe" -> dispatchSwipe(
                            applyJitter(x, jitterPx),
                            applyJitter(y, jitterPx),
                            applyJitter(x2, jitterPx),
                            applyJitter(y2, jitterPx),
                            dur
                        )
                        "key_back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                        "key_home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                        "text" -> inputTextToFocusedNode(step.optString("text", ""))
                        "wait" -> Thread.sleep(dur)
                    }

                    val finalDelay = applyTimeJitter(delayAfter, jitterMs)
                    if (finalDelay > 0 && isRunning) {
                        Thread.sleep(finalDelay)
                    }
                }
            }
            isRunning = false
            handler.post { onStateChanged?.invoke(false) }
        }.apply { start() }
    }

    fun forwardGestureThroughOverlay(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
        isSwipe: Boolean,
        onFinished: () -> Unit
    ) {
        val path = Path().apply {
            moveTo(x1, y1)
            if (isSwipe) {
                lineTo(x2, y2)
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, max(45L, durationMs))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        handler.post {
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        onFinished()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        onFinished()
                    }
                },
                null
            )
            if (!dispatched) {
                onFinished()
            }
        }
    }

    fun stopMacro() {
        isRunning = false
        currentThread?.interrupt()
        currentThread = null
    }

    private fun dispatchTap(x: Float, y: Float, durationMs: Long) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        handler.post { dispatchGesture(gesture, null, null) }
        Thread.sleep(durationMs + 30)
    }

    private fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        handler.post { dispatchGesture(gesture, null, null) }
        Thread.sleep(durationMs + 40)
    }

    private fun isAlreadyLikedAt(x: Float, y: Float): Boolean {
        // 1. Inspect Accessibility UI node around (x, y)
        val root = rootInActiveWindow
        if (root != null && hasLikedNodeAt(root, x.toInt(), y.toInt())) {
            return true
        }
        // 2. Android 11+ pixel check: detect filled red/pink Like heart
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return isPixelRedAt(x.toInt(), y.toInt())
        }
        return false
    }

    private fun hasLikedNodeAt(node: AccessibilityNodeInfo, x: Int, y: Int): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.contains(x, y)) {
            val desc = (node.contentDescription?.toString() ?: "").lowercase()
            if (node.isSelected || node.isChecked || desc.contains("liked") || desc.contains("unlike")) {
                return true
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (hasLikedNodeAt(child, x, y)) return true
        }
        return false
    }

    private fun isPixelRedAt(x: Int, y: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        var alreadyLikedColor = false
        val latch = CountDownLatch(1)
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    try {
                        val hwBuffer = result.hardwareBuffer
                        val bmp = Bitmap.wrapHardwareBuffer(hwBuffer, result.colorSpace)
                        if (bmp != null) {
                            val swBmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
                            val offsets = intArrayOf(0, -10, 10)
                            outer@ for (dx in offsets) {
                                for (dy in offsets) {
                                    val sx = (x + dx).coerceIn(0, swBmp.width - 1)
                                    val sy = (y + dy).coerceIn(0, swBmp.height - 1)
                                    val px = swBmp.getPixel(sx, sy)
                                    val r = Color.red(px)
                                    val g = Color.green(px)
                                    val b = Color.blue(px)
                                    val isRedHeart = r > 175 && g < 115 && b < 135
                                    val isBlueThumb = b > 180 && r < 95 && g > 70
                                    if (isRedHeart || isBlueThumb) {
                                        alreadyLikedColor = true
                                        break@outer
                                    }
                                }
                            }
                            swBmp.recycle()
                            bmp.recycle()
                        }
                        hwBuffer.close()
                    } catch (_: Exception) {
                    } finally {
                        latch.countDown()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    latch.countDown()
                }
            }
        )
        latch.await(450, TimeUnit.MILLISECONDS)
        return alreadyLikedColor
    }

    private fun inputTextToFocusedNode(text: String) {
        val rootNode = rootInActiveWindow ?: return
        val focused = rootNode.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun applyJitter(coord: Float, jitter: Int): Float {
        if (jitter <= 0) return coord
        val offset = Random.nextInt(-jitter, jitter + 1)
        return max(1f, coord + offset)
    }

    private fun applyTimeJitter(ms: Long, jitter: Int): Long {
        if (jitter <= 0) return ms
        val offset = Random.nextInt(-jitter, jitter + 1)
        return max(20L, ms + offset)
    }

    private fun getDeviceResolution(): Pair<Float, Float> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Pair(bounds.width().toFloat(), bounds.height().toFloat())
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Pair(metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
        }
    }
}
