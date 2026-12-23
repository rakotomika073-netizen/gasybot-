package com.botmacro.runner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class FloatingControlService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var controlParams: WindowManager.LayoutParams
    private lateinit var tvStatus: TextView
    private var dotLive: View? = null
    private var captureOverlay: View? = null
    private var captureParams: WindowManager.LayoutParams? = null
    private var overlayAdded = false

    private var isRecording = false
    private var smartLikeEnabled = true
    private var recordedSteps = JSONArray()
    private var lastStepEndUptimeMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()

        if (ScreenColorReader.hasPermission()) {
            ScreenColorReader.start(this)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Velomy aloha ny Floating window (Superposer)!",
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
            return
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_bot, null)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // Apetraka eo ambony indrindra afovoany mba tsy hanakana ny swipe 80% -> 19%
        controlParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dpInt(34f)
        }

        val overlayRoot = overlayView.findViewById<LinearLayout>(R.id.overlayRoot)
        dotLive = overlayView.findViewById(R.id.dotOverlayLive)
        tvStatus = overlayView.findViewById(R.id.tvOverlayStatus)
        val btnRec = overlayView.findViewById<Button>(R.id.btnOverlayRec)
        val btnSmart = overlayView.findViewById<Button>(R.id.btnOverlaySmart)
        val btnPlay = overlayView.findViewById<Button>(R.id.btnOverlayToggle)
        val btnClose = overlayView.findViewById<Button>(R.id.btnOverlayClose)

        // Dark Emerald Pro frosted pill styling
        overlayRoot?.background = roundedBox("#E80B111A", "#2A3A4E", 999f, 1f)
        btnRec.background = roundedBox("#1F2937", "#334155", 999f, 1f)
        styleSmartButton(btnSmart, smartLikeEnabled)
        stylePlayButton(btnPlay, false)
        styleLiveDot(false)

        refreshOverlayStatus(btnPlay)

        btnSmart.setOnClickListener {
            smartLikeEnabled = !smartLikeEnabled
            styleSmartButton(btnSmart, smartLikeEnabled)
        }

        btnRec.setOnClickListener {
            val service = MacroAccessibilityService.instance
            if (service == null) {
                Toast.makeText(this, "Velomy aloha ny Accessibilite!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (service.isMacroRunning()) {
                service.stopMacro()
                stylePlayButton(btnPlay, false)
                styleLiveDot(false)
            }
            if (!isRecording) {
                startLiveRecording(layoutType, btnRec)
            } else {
                stopLiveRecording(btnRec)
            }
        }

        btnPlay.setOnClickListener {
            if (isRecording) {
                stopLiveRecording(btnRec)
            }
            val service = MacroAccessibilityService.instance
            if (service == null) {
                Toast.makeText(this, "Velomy aloha ny Accessibilite!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (service.isMacroRunning()) {
                service.stopMacro()
                stylePlayButton(btnPlay, false)
                styleLiveDot(false)
                tvStatus.text = service.getCountsLabel()
            } else {
                if (ScreenColorReader.hasPermission() && !ScreenColorReader.isActive()) {
                    ScreenColorReader.start(this)
                }
                service.smartLikeEnabled = smartLikeEnabled
                service.startMacro()
                stylePlayButton(btnPlay, true)
                styleLiveDot(true)
                tvStatus.text = service.getCountsLabel()
            }
        }

        btnClose.setOnClickListener {
            removeCaptureOverlay()
            ScreenColorReader.stop()
            MacroAccessibilityService.instance?.onStateChanged = null
            MacroAccessibilityService.instance?.onStatusMessage = null
            MacroAccessibilityService.instance?.stopMacro()
            stopSelf()
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        overlayView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = controlParams.x
                    initialY = controlParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    controlParams.x = initialX + (event.rawX - touchX).toInt()
                    controlParams.y = initialY + (event.rawY - touchY).toInt()
                    try {
                        if (overlayAdded) {
                            windowManager.updateViewLayout(overlayView, controlParams)
                        }
                    } catch (_: Exception) {
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(overlayView, controlParams)
            overlayAdded = true
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Tsy afaka nipoitra ilay floating: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
        }
    }

    private fun stylePlayButton(btn: Button, running: Boolean) {
        if (running) {
            btn.text = "Stop"
            btn.setTextColor(Color.WHITE)
            btn.background = roundedBox("#EF4444", null, 999f, 0f)
        } else {
            btn.text = "Play"
            btn.setTextColor(Color.parseColor("#052E16"))
            btn.background = roundedBox("#10B981", null, 999f, 0f)
        }
    }

    private fun styleSmartButton(btn: Button, on: Boolean) {
        if (on) {
            btn.text = "Smart"
            btn.setTextColor(Color.parseColor("#6EE7B7"))
            btn.background = roundedBox("#122B22", "#10B981", 999f, 1f)
        } else {
            btn.text = "Off"
            btn.setTextColor(Color.parseColor("#94A3B8"))
            btn.background = roundedBox("#1F2937", "#334155", 999f, 1f)
        }
    }

    private fun styleLiveDot(running: Boolean) {
        dotLive?.background = roundedBox(if (running) "#10B981" else "#64748B", null, 999f, 0f)
    }

    private fun startForegroundNotification() {
        val channelId = "botmacro_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "GasyBot Floating Control",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("GasyBot")
            .setContentText("Gasy bot by Mika rakoto · vonona")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && ScreenColorReader.hasPermission()) {
                startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ScreenColorReader.hasPermission()) {
                startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(1001, notification)
            }
        } catch (_: Exception) {
            try {
                startForeground(1001, notification)
            } catch (_: Exception) {
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        if (ScreenColorReader.hasPermission() && !ScreenColorReader.isActive()) {
            ScreenColorReader.start(this)
        }
        if (::overlayView.isInitialized && overlayAdded) {
            val btnPlay = overlayView.findViewById<Button>(R.id.btnOverlayToggle)
            refreshOverlayStatus(btnPlay)
        }
        return START_STICKY
    }

    private fun refreshOverlayStatus(btnPlay: Button) {
        val svc = MacroAccessibilityService.instance
        if (!isRecording) {
            val colorReady = if (ScreenColorReader.hasPermission()) "OK" else "NoPerm"
            val running = svc != null && svc.isMacroRunning()
            stylePlayButton(btnPlay, running)
            styleLiveDot(running)
            tvStatus.text = if (running) {
                svc?.getCountsLabel() ?: "♥ 0 | Skip 0"
            } else {
                "♥ 0 | Skip 0 · $colorReady"
            }
        }
        svc?.let { activeSvc ->
            activeSvc.onStateChanged = { running ->
                stylePlayButton(btnPlay, running)
                styleLiveDot(running)
                if (!running && !isRecording) {
                    tvStatus.text = activeSvc.getCountsLabel()
                }
            }
            activeSvc.onStatusMessage = { msg ->
                if (!isRecording) {
                    tvStatus.text = msg
                }
            }
        }
    }

    private fun startLiveRecording(layoutType: Int, btnRec: Button) {
        isRecording = true
        recordedSteps = JSONArray()
        lastStepEndUptimeMs = 0L
        btnRec.text = "Done"
        tvStatus.text = "REC..."

        val shield = View(this).apply {
            setBackgroundColor(Color.argb(18, 220, 38, 38))
        }
        val shieldParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )

        var downX = 0f
        var downY = 0f
        var downTime = 0L

        shield.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    downTime = SystemClock.uptimeMillis()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val upX = event.rawX
                    val upY = event.rawY
                    val now = SystemClock.uptimeMillis()
                    val dur = max(55L, min(2000L, now - downTime))
                    val dist = hypot((upX - downX).toDouble(), (upY - downY).toDouble())
                    val isSwipe = dist >= 36.0

                    if (lastStepEndUptimeMs > 0L && recordedSteps.length() > 0) {
                        val gap = max(180L, min(8000L, downTime - lastStepEndUptimeMs))
                        val prevObj = recordedSteps.getJSONObject(recordedSteps.length() - 1)
                        prevObj.put("delayAfterMs", gap)
                    }
                    lastStepEndUptimeMs = now

                    val stepType = when {
                        isSwipe -> "swipe"
                        dur >= 450L -> "long_press"
                        smartLikeEnabled -> "like_if_unliked"
                        else -> "tap"
                    }
                    val stepObj = JSONObject().apply {
                        put("type", stepType)
                        put("label", if (isSwipe) "Swipe" else if (stepType == "like_if_unliked") "Smart Like/Tap" else "Tap")
                        put("x", downX.toInt())
                        put("y", downY.toInt())
                        if (isSwipe) {
                            put("x2", upX.toInt())
                            put("y2", upY.toInt())
                        }
                        put("durationMs", dur)
                        put("delayAfterMs", 650L)
                    }
                    recordedSteps.put(stepObj)
                    tvStatus.text = "REC: ${recordedSteps.length()}"

                    val cp = captureParams
                    if (cp != null) {
                        cp.flags = cp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        try {
                            windowManager.updateViewLayout(shield, cp)
                        } catch (_: Exception) {
                        }
                    }

                    MacroAccessibilityService.instance?.forwardGestureThroughOverlay(
                        downX, downY, upX, upY, dur, isSwipe
                    ) {
                        val restoreParams = captureParams
                        if (isRecording && restoreParams != null && captureOverlay != null) {
                            restoreParams.flags = restoreParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                            try {
                                windowManager.updateViewLayout(shield, restoreParams)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    true
                }
                else -> true
            }
        }

        try {
            if (overlayAdded) {
                windowManager.removeView(overlayView)
                overlayAdded = false
            }
            windowManager.addView(shield, shieldParams)
            windowManager.addView(overlayView, controlParams)
            overlayAdded = true
        } catch (_: Exception) {
        }

        captureOverlay = shield
        captureParams = shieldParams
    }

    private fun stopLiveRecording(btnRec: Button) {
        isRecording = false
        btnRec.text = "Rec"
        removeCaptureOverlay()
        if (recordedSteps.length() > 0) {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            MacroStorage.saveLiveMacro(this, recordedSteps, metrics.widthPixels, metrics.heightPixels)
            tvStatus.text = "Saved ${recordedSteps.length()}"
        } else {
            tvStatus.text = MacroAccessibilityService.instance?.getCountsLabel() ?: "♥ 0 | Skip 0"
        }
    }

    private fun removeCaptureOverlay() {
        captureOverlay?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        captureOverlay = null
        captureParams = null
    }

    override fun onDestroy() {
        super.onDestroy()
        removeCaptureOverlay()
        ScreenColorReader.stop()
        if (::overlayView.isInitialized && overlayAdded) {
            try {
                windowManager.removeView(overlayView)
            } catch (_: Exception) {
            }
            overlayAdded = false
        }
    }

    private fun roundedBox(
        fillHex: String,
        strokeHex: String?,
        radiusDp: Float,
        strokeDp: Float
    ): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        cornerRadius = radiusDp * resources.displayMetrics.density
        if (strokeHex != null && strokeDp > 0f) {
            setStroke(dpInt(strokeDp), Color.parseColor(strokeHex))
        }
    }

    private fun dpInt(value: Float): Int = (value * resources.displayMetrics.density).toInt()
}
