package mg.gasybot.overlay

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
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.random.Random

data class MacroStep(
    val type: String,
    val label: String,
    val x: Float,
    val y: Float,
    val x2: Float,
    val y2: Float,
    val durationMs: Long,
    val waitAfterMs: Long
)

class MacroAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var isRunning = false
    private var currentLoop = 0
    private var stepIndex = 0
    private var likedCount = 0
    private var skippedCount = 0
    private var skipCurrentVideo = false

    // Macro avy amin'ny GasyBot Studio: "Mijery video, Like & Scroll"
    private val steps = listOf(
        MacroStep("wait", "Mijery ny video", 0.500f, 0.500f, 0.500f, 0.500f, 0L, 3500L),
        MacroStep("tap", "Manindry Like", 0.880f, 0.620f, 0.880f, 0.620f, 90L, 800L),
        MacroStep("swipe", "Scroll video manaraka", 0.520f, 0.780f, 0.500f, 0.220f, 360L, 600L)
    )

    private val targetLoops = 0 // 0 = tsy misy fetra (loop foana)
    private val jitterRatio = 0.020f
    private val delayVariance = 0.150f
    private val speedMultiplier = 1.00f
    private val skipAlreadyLiked = true

    // Toeran'ny bokotra Like hamarinina (loko mena/selected)
    private val likeCheckRatioX = 0.880f
    private val likeCheckRatioY = 0.620f

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Ampiasaina amin'ny rootInActiveWindow hijerena ny bokotra Like
    }

    override fun onInterrupt() {
        stopMacro()
    }

    override fun onDestroy() {
        stopMacro()
        instance = null
        super.onDestroy()
    }

    fun isMacroRunning(): Boolean = isRunning

    fun resetCounters() {
        likedCount = 0
        skippedCount = 0
        FloatingOverlayService.instance?.updateCounts(likedCount, skippedCount)
    }

    fun startMacro() {
        if (isRunning || steps.isEmpty()) return
        isRunning = true
        currentLoop = 0
        stepIndex = 0
        skipCurrentVideo = false
        checkLikedStateAndContinue()
    }

    fun stopMacro() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun screenSize(): Pair<Int, Int> {
        val dm: DisplayMetrics = resources.displayMetrics
        return Pair(dm.widthPixels, dm.heightPixels)
    }

    private fun applyJitter(ratio: Float, maxPx: Int): Float {
        val delta = if (jitterRatio > 0f) (Random.nextFloat() * 2f - 1f) * jitterRatio else 0f
        return (ratio + delta).coerceIn(0.02f, 0.98f) * maxPx
    }

    private fun computeDelay(baseMs: Long): Long {
        val scaled = (baseMs / speedMultiplier.coerceAtLeast(0.25f))
        val variance = if (delayVariance > 0f) {
            1f + (Random.nextFloat() * 2f - 1f) * delayVariance
        } else 1f
        return (scaled * variance).toLong().coerceAtLeast(80L)
    }

    /**
     * Fomba 1: Jerena ao amin'ny AccessibilityNodeInfo (haingana, mahazaka Android 7+).
     * Fomba 2: Raha tsy hita ny node, maka screenshot kely (Android 11+) hijerena
     * raha efa mena/mavokely ny loko eo amin'ny bokotra Like.
     */
    private fun checkLikedStateAndContinue() {
        if (!isRunning) return
        if (!skipAlreadyLiked) {
            skipCurrentVideo = false
            executeNextStep()
            return
        }

        val (width, height) = screenSize()
        val checkX = (likeCheckRatioX * width).toInt()
        val checkY = (likeCheckRatioY * height).toInt()

        val nodeLiked = isLikeNodeAlreadySelected(checkX, checkY)
        if (nodeLiked) {
            markVideoSkipped()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hwBitmap = Bitmap.wrapHardwareBuffer(
                            screenshot.hardwareBuffer,
                            screenshot.colorSpace
                        )
                        val softBitmap = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        screenshot.hardwareBuffer.close()
                        val pixelLiked = softBitmap?.let { bmp ->
                            isHeartRedNear(bmp, checkX, checkY).also { bmp.recycle() }
                        } ?: false

                        if (pixelLiked) {
                            markVideoSkipped()
                        } else {
                            skipCurrentVideo = false
                            executeNextStep()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        skipCurrentVideo = false
                        executeNextStep()
                    }
                }
            )
        } else {
            skipCurrentVideo = false
            executeNextStep()
        }
    }

    private fun markVideoSkipped() {
        skipCurrentVideo = true
        skippedCount++
        FloatingOverlayService.instance?.updateCounts(likedCount, skippedCount)
        executeNextStep()
    }

    private fun isLikeNodeAlreadySelected(targetX: Int, targetY: Int): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            scanNodeForLikedState(root, targetX, targetY)
        } finally {
            root.recycle()
        }
    }

    private fun scanNodeForLikedState(
        node: AccessibilityNodeInfo?,
        targetX: Int,
        targetY: Int
    ): Boolean {
        if (node == null) return false
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        val text = node.text?.toString()?.lowercase() ?: ""
        val combined = "$desc $text"

        val mentionsLike = combined.contains("like") ||
            combined.contains("j'aime") ||
            combined.contains("aimé") ||
            combined.contains("fo")

        val isNearTarget = rect.contains(targetX, targetY)

        if (mentionsLike || isNearTarget) {
            val explicitlyUnlike = combined.contains("unlike") ||
                combined.contains("liked") ||
                combined.contains("n'aime plus") ||
                combined.contains("remove like")
            if (node.isSelected || node.isChecked || explicitlyUnlike) {
                return true
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            val found = scanNodeForLikedState(child, targetX, targetY)
            child?.recycle()
            if (found) return true
        }
        return false
    }

    private fun isHeartRedNear(bitmap: Bitmap, cx: Int, cy: Int): Boolean {
        val radius = 24
        var redHits = 0
        var total = 0
        val startX = (cx - radius).coerceIn(0, bitmap.width - 1)
        val endX = (cx + radius).coerceIn(0, bitmap.width - 1)
        val startY = (cy - radius).coerceIn(0, bitmap.height - 1)
        val endY = (cy + radius).coerceIn(0, bitmap.height - 1)

        var y = startY
        while (y <= endY) {
            var x = startX
            while (x <= endX) {
                val color = bitmap.getPixel(x, y)
                val r = Color.red(color)
                val g = Color.green(color)
                val b = Color.blue(color)
                total++
                // Loko mena/mavokely (TikTok/Reels/Shorts heart)
                if (r > 180 && r - g > 65 && r - b > 35) {
                    redHits++
                }
                x += 4
            }
            y += 4
        }
        return total > 0 && redHits.toFloat() / total > 0.14f
    }

    private fun executeNextStep() {
        if (!isRunning) return

        if (stepIndex >= steps.size) {
            currentLoop++
            if (targetLoops > 0 && currentLoop >= targetLoops) {
                stopMacro()
                FloatingOverlayService.instance?.notifyStateChanged(false)
                return
            }
            stepIndex = 0
            // Rehefa vita ny scroll dia hamarino indray ny video vaovao!
            checkLikedStateAndContinue()
            return
        }

        val step = steps[stepIndex++]

        // Raha efa vita like ity video ity dia dingano ny wait sy ny Like, scroll fotsiny!
        if (skipCurrentVideo && step.type != "swipe") {
            executeNextStep()
            return
        }

        val (width, height) = screenSize()

        when (step.type) {
            "tap" -> {
                val px = applyJitter(step.x, width)
                val py = applyJitter(step.y, height)
                performTap(px, py, step.durationMs.coerceAtLeast(60L)) {
                    if (step.label.lowercase().contains("like") ||
                        kotlin.math.abs(step.x - likeCheckRatioX) < 0.08f
                    ) {
                        likedCount++
                        FloatingOverlayService.instance?.updateCounts(likedCount, skippedCount)
                    }
                    scheduleNext(step.waitAfterMs)
                }
            }
            "double_tap" -> {
                val px = applyJitter(step.x, width)
                val py = applyJitter(step.y, height)
                performTap(px, py, 60L) {
                    handler.postDelayed({
                        performTap(px, py, 60L) {
                            likedCount++
                            FloatingOverlayService.instance?.updateCounts(likedCount, skippedCount)
                            scheduleNext(step.waitAfterMs)
                        }
                    }, 110L)
                }
            }
            "swipe" -> {
                val sx = applyJitter(step.x, width)
                val sy = applyJitter(step.y, height)
                val ex = applyJitter(step.x2, width)
                val ey = applyJitter(step.y2, height)
                skipCurrentVideo = false
                performSwipe(sx, sy, ex, ey, step.durationMs.coerceAtLeast(180L)) {
                    scheduleNext(step.waitAfterMs)
                }
            }
            else -> {
                scheduleNext(step.waitAfterMs)
            }
        }
    }

    private fun scheduleNext(waitAfterMs: Long) {
        if (!isRunning) return
        handler.postDelayed({ executeNextStep() }, computeDelay(waitAfterMs))
    }

    private fun performTap(x: Float, y: Float, durationMs: Long, onDone: () -> Unit) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = onDone()
            override fun onCancelled(gestureDescription: GestureDescription?) = onDone()
        }, null)
    }

    private fun performSwipe(
        sx: Float, sy: Float, ex: Float, ey: Float, durationMs: Long, onDone: () -> Unit
    ) {
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = onDone()
            override fun onCancelled(gestureDescription: GestureDescription?) = onDone()
        }, null)
    }

    companion object {
        @Volatile
        var instance: MacroAccessibilityService? = null
    }
}