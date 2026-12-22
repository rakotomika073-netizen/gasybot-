package com.botmacro.runner

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

object ScreenColorReader {

    const val LIKE_CENTER_X_RATIO = 0.904f
    const val LIKE_CENTER_Y_RATIO = 0.414f

    private val lock = Any()
    private var resultCode: Int = 0
    private var resultData: Intent? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null

    @Volatile
    var latestIsOrange: Boolean? = null
        private set

    @Volatile
    var lastOrangePercent: Int = 0
        private set

    @Volatile
    var frameCount: Int = 0
        private set

    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    var lastFrameAtMs: Long = 0L
        private set

    fun setPermissionData(code: Int, data: Intent?) {
        resultCode = code
        resultData = data
        lastError = null
    }

    fun hasPermission(): Boolean = resultData != null

    fun isActive(): Boolean = mediaProjection != null

    fun getDebugState(): String {
        if (!hasPermission()) return "NoPerm"
        val err = lastError
        if (err != null) return err
        if (!isActive()) return "NoAct"
        if (frameCount == 0) return "0Frm"
        return "O:$lastOrangePercent%"
    }

    fun start(context: Context): Boolean {
        val data = resultData
        if (data == null) {
            lastError = "NoPerm"
            return false
        }
        if (mediaProjection != null) return true

        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr == null) {
            lastError = "NoMgr"
            return false
        }
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)

        // 1/2 resolution + isa pair -> maivana sy zakain'ny Vivo Y85 (MediaTek) tsara!
        val capW = ((metrics.widthPixels / 2).coerceAtLeast(2)) and 1.inv()
        val capH = ((metrics.heightPixels / 2).coerceAtLeast(2)) and 1.inv()
        val density = metrics.densityDpi

        return try {
            val projection = mgr.getMediaProjection(resultCode, data)
            if (projection == null) {
                lastError = "NullProj"
                return false
            }
            val thread = HandlerThread("BotMacroColorReader").apply { start() }
            val threadHandler = Handler(thread.looper)

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stop()
                }
            }, threadHandler)

            val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 3)
            reader.setOnImageAvailableListener({ ir ->
                processLatestImage(ir)
            }, threadHandler)

            val vd = projection.createVirtualDisplay(
                "BotMacroLikeDetector",
                capW,
                capH,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                threadHandler
            )

            mediaProjection = projection
            imageReader = reader
            virtualDisplay = vd
            handlerThread = thread
            handler = threadHandler
            frameCount = 0
            lastError = null
            true
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName
            stop()
            false
        }
    }

    fun trySampleNow(): Boolean? {
        val reader = imageReader ?: return latestIsOrange
        processLatestImage(reader)
        return latestIsOrange
    }

    private fun processLatestImage(reader: ImageReader) {
        synchronized(lock) {
            val image: Image = try {
                reader.acquireLatestImage()
            } catch (_: Exception) {
                null
            } ?: return

            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val imgW = image.width
                val imgH = image.height

                val cx = imgW * LIKE_CENTER_X_RATIO
                val cy = imgH * LIKE_CENTER_Y_RATIO
                val radii = floatArrayOf(imgW * 0.030f, imgW * 0.042f)

                var orangeHits = 0
                var total = 0

                for (radius in radii) {
                    for (deg in 0 until 360 step 30) {
                        val rad = Math.toRadians(deg.toDouble())
                        val px = (cx + radius * cos(rad)).roundToInt()
                        val py = (cy + radius * sin(rad)).roundToInt()
                        if (px in 0 until imgW && py in 0 until imgH) {
                            val offset = py * rowStride + px * pixelStride
                            if (offset >= 0 && offset + 2 < buffer.limit()) {
                                val r = buffer.get(offset).toInt() and 0xFF
                                val g = buffer.get(offset + 1).toInt() and 0xFF
                                val b = buffer.get(offset + 2).toInt() and 0xFF
                                total++
                                if (isOrangeLikeColor(r, g, b)) {
                                    orangeHits++
                                }
                            }
                        }
                    }
                }

                if (total > 0) {
                    val ratio = orangeHits.toFloat() / total
                    lastOrangePercent = (ratio * 100f).roundToInt()
                    latestIsOrange = ratio >= 0.20f
                    frameCount++
                    lastFrameAtMs = System.currentTimeMillis()
                    lastError = null
                }
            } catch (e: Exception) {
                lastError = e.javaClass.simpleName
            } finally {
                try {
                    image.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun isOrangeLikeColor(r: Int, g: Int, b: Int): Boolean {
        return r >= 180 && g in 55..215 && b <= 115 && (r - b) >= 95 && (r - g) >= 25
    }

    fun stop() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        try {
            handlerThread?.quitSafely()
        } catch (_: Exception) {
        }
        handlerThread = null
        handler = null
        latestIsOrange = null
        frameCount = 0
    }
}
