package com.botmacro.runner

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class MacroAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: MacroAccessibilityService? = null

        // Fotoana fijerena video random: 2s - 4s
        private const val MIN_WATCH_MS = 2000L
        private const val MAX_WATCH_MS = 4000L

        // Toeran'ny bokotra Like araka ny sary (real screen coordinates)
        private const val LIKE_X_RATIO = ScreenColorReader.LIKE_CENTER_X_RATIO
        private const val LIKE_Y_RATIO = ScreenColorReader.LIKE_CENTER_Y_RATIO

        // Swipe haingana sy lava eo afovoany (manimba ilay snapper/ViewPager2!)
        private const val SWIPE_X_RATIO = 0.48f
        private const val SWIPE_START_Y_RATIO = 0.78f
        private const val SWIPE_END_Y_RATIO = 0.14f
    }

    private val handler = Handler(Looper.getMainLooper())
    @Volatile
    private var isRunning = false
    @Volatile
    private var currentForegroundPkg: String? = null
    private var currentThread: Thread? = null

    @Volatile
    var smartLikeEnabled: Boolean = true

    @Volatile
    private var likedCount: Int = 0
    @Volatile
    private var skippedCount: Int = 0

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

    fun resetCounters() {
        likedCount = 0
        skippedCount = 0
        handler.post { onStatusMessage?.invoke(getCountsLabel()) }
    }

    fun getCountsLabel(): String = "♥ $likedCount | Skip $skippedCount"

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

        val (realW, realH) = getDeviceResolution()
        val likeX = realW * LIKE_X_RATIO
        val likeY = realH * LIKE_Y_RATIO

        isRunning = true
        handler.post { onStateChanged?.invoke(true) }

        currentThread = Thread {
            while (isRunning) {
                try {
                    val lockedPkg = getLockedTargetPackage()
                    while (isRunning && !isInsideLockedApp(lockedPkg)) {
                        handler.post { onStatusMessage?.invoke("Paused: sokafy ilay app") }
                        sleepInterruptibly(500L)
                    }
                    if (!isRunning) break

                    // 1) Mijery video random: 2s - 4s
                    val watchMs = Random.nextLong(MIN_WATCH_MS, MAX_WATCH_MS + 1)
                    val secText = String.format("%.1fs", watchMs / 1000.0)
                    handler.post { onStatusMessage?.invoke("${getCountsLabel()} · $secText") }
                    if (!sleepInterruptibly(watchMs)) break

                    if (!isInsideLockedApp(lockedPkg)) continue

                    // 2) Smart Like check (FAIL-SAFE: tsy mikitika mihitsy raha tsy azo antoka!)
                    val state: Boolean? = if (smartLikeEnabled) {
                        checkAlreadyLikedState(likeX, likeY, realW, realH)
                    } else {
                        false
                    }

                    when (state) {
                        true -> {
                            skippedCount++
                            val pct = ScreenColorReader.lastOrangePercent
                            handler.post { onStatusMessage?.invoke("SKIP O:$pct% | ${getCountsLabel()}") }
                            if (!sleepInterruptibly(Random.nextLong(150L, 260L))) break
                        }
                        false -> {
                            val tx = applyJitter(likeX, 8)
                            val ty = applyJitter(likeY, 8)
                            val tapDur = Random.nextLong(55L, 105L)
                            dispatchTap(tx, ty, tapDur)
                            likedCount++
                            val pct = ScreenColorReader.lastOrangePercent
                            handler.post { onStatusMessage?.invoke("LIKE O:$pct% | ${getCountsLabel()}") }
                            if (!sleepInterruptibly(Random.nextLong(260L, 460L))) break
                        }
                        null -> {
                            // Tsy nahazo sary mazava ny ScreenColorReader -> TSY kitihina mba tsy hanala like!
                            val err = ScreenColorReader.lastError ?: "NoImg"
                            handler.post { onStatusMessage?.invoke("$err! | ${getCountsLabel()}") }
                            if (!sleepInterruptibly(220L)) break
                        }
                    }

                    if (!isRunning) break

                    // 3) Flick mahitsy, lava sy haingana (140ms - 195ms) mba hivadika tsara ny video!
                    val sx = realW * (SWIPE_X_RATIO + (Random.nextFloat() * 0.05f - 0.025f))
                    val sy = realH * (SWIPE_START_Y_RATIO + (Random.nextFloat() * 0.03f - 0.015f))
                    val ex = sx + Random.nextInt(-14, 15)
                    val ey = realH * (SWIPE_END_Y_RATIO + (Random.nextFloat() * 0.03f - 0.015f))
                    val swipeDur = Random.nextLong(140L, 195L)
                    dispatchFastFlick(sx, sy, ex, ey, swipeDur)

                    // Miandry tsara (1.0s - 1.35s) hifaranan'ny scroll sy hisokatra ny video vaovao!
                    if (!sleepInterruptibly(Random.nextLong(1000L, 1350L))) break
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    if (!sleepInterruptibly(400L)) break
                }
            }
            isRunning = false
            handler.post { onStateChanged?.invoke(false) }
        }.apply { start() }
    }

    private fun sleepInterruptibly(totalMs: Long): Boolean {
        var remaining = totalMs
        while (remaining > 0 && isRunning) {
            val chunk = minOf(150L, remaining)
            Thread.sleep(chunk)
            remaining -= chunk
        }
        return isRunning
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
        sleepInterruptibly(durationMs + 40L)
    }

    private fun dispatchFastFlick(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        handler.post { dispatchGesture(gesture, null, null) }
        sleepInterruptibly(durationMs + 60L)
    }

    /**
     * Mamerina:
     * - true  = efa ORANGE (efa voa-like) -> SKIP!
     * - false = tsy orange (mbola mainty) -> LIKE!
     * - null  = tsy nahazo sary mazava -> TSY kitihina!
     */
    private fun checkAlreadyLikedState(x: Float, y: Float, width: Float, height: Float): Boolean? {
        // 1. Node check haingana
        val root = rootInActiveWindow
        if (root != null && hasLikedNodeAt(root, x.toInt(), y.toInt())) {
            return true
        }

        // 2. MediaProjection (mandeha Vivo Y85 / Android 8.1!)
        if (ScreenColorReader.isActive()) {
            val orange = ScreenColorReader.latestIsOrange
            if (orange != null) {
                return orange
            }
        }

        // 3. Fallback Android 11+ takeScreenshot
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return isOrangeRingViaScreenshot(x, y, width, height)
        }

        // FAIL-SAFE: aza mikitika mihitsy raha tsy nahazo loko marina!
        return null
    }

    private fun hasLikedNodeAt(node: AccessibilityNodeInfo, x: Int, y: Int): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.contains(x, y)) {
            val desc = (node.contentDescription?.toString() ?: "").lowercase()
            if (node.isSelected ||
                node.isChecked ||
                desc.contains("liked") ||
                desc.contains("unlike") ||
                desc.contains("retirer")
            ) {
                return true
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (hasLikedNodeAt(child, x, y)) return true
        }
        return false
    }

    private fun isOrangeRingViaScreenshot(cx: Float, cy: Float, imgW: Float, imgH: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        var isOrange = false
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
                            val radii = floatArrayOf(imgW * 0.030f, imgW * 0.042f)
                            var orangeHits = 0
                            var total = 0
                            for (radius in radii) {
                                for (deg in 0 until 360 step 30) {
                                    val rad = Math.toRadians(deg.toDouble())
                                    val px = (cx + radius * cos(rad)).roundToInt()
                                    val py = (cy + radius * sin(rad)).roundToInt()
                                    if (px in 0 until swBmp.width && py in 0 until swBmp.height) {
                                        val c = swBmp.getPixel(px, py)
                                        total++
                                        if (ScreenColorReader.isOrangeLikeColor(
                                                Color.red(c),
                                                Color.green(c),
                                                Color.blue(c)
                                            )
                                        ) {
                                            orangeHits++
                                        }
                                    }
                                }
                            }
                            if (total > 0 && orangeHits.toFloat() / total >= 0.20f) {
                                isOrange = true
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
        return isOrange
    }

    private fun applyJitter(coord: Float, jitter: Int): Float {
        if (jitter <= 0) return coord
        val offset = Random.nextInt(-jitter, jitter + 1)
        return max(1f, coord + offset)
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
