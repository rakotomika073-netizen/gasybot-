package mg.gasybot.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var playButton: Button? = null
    private var countLabel: TextView? = null
    private var skipLabel: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundNotification()
        createFloatingBar()
    }

    private fun startForegroundNotification() {
        val channelId = "gasybot_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "GasyBot Floating Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("GasyBot")
            .setContentText("Mitsingevana vonona eo ambonin'ny app.")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(101, notification)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createFloatingBar() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(16, 16, 16, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE121820"))
                cornerRadius = 36f
            }
        }

        val handle = TextView(this).apply {
            text = "GasyBot"
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 6)
        }

        // Kaontera video efa vita like
        val likedBadge = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#26FFFFFF"))
                cornerRadius = 20f
            }
            setOnClickListener {
                MacroAccessibilityService.instance?.resetCounters()
                Toast.makeText(
                    this@FloatingOverlayService,
                    "Naverina 0 ny kaontera",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        val tvLikes = TextView(this).apply {
            text = "♥ 0"
            setTextColor(Color.parseColor("#FFFFFF"))
            textSize = 13f
            gravity = Gravity.CENTER
        }
        countLabel = tvLikes

        val tvSkipped = TextView(this).apply {
            text = "Skip 0"
            setTextColor(Color.parseColor("#B8C4D4"))
            textSize = 10f
            gravity = Gravity.CENTER
        }
        skipLabel = tvSkipped

        likedBadge.addView(tvLikes)
        likedBadge.addView(tvSkipped)

        val btnPlay = Button(this).apply {
            text = "Alefa"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0B6E4F"))
                cornerRadius = 24f
            }
            setOnClickListener {
                val svc = MacroAccessibilityService.instance
                if (svc == null) {
                    Toast.makeText(
                        this@FloatingOverlayService,
                        "Alefaso aloha ny Accessibility GasyBot!",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                if (svc.isMacroRunning()) {
                    svc.stopMacro()
                    notifyStateChanged(false)
                } else {
                    svc.startMacro()
                    notifyStateChanged(true)
                }
            }
        }
        playButton = btnPlay

        val btnClose = Button(this).apply {
            text = "Hidio"
            textSize = 11f
            isAllCaps = false
            setTextColor(Color.parseColor("#DCE4EE"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                MacroAccessibilityService.instance?.stopMacro()
                stopSelf()
            }
        }

        val lpSpace = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = 10
        }

        container.addView(handle)
        container.addView(likedBadge)
        container.addView(btnPlay, lpSpace)
        container.addView(btnClose)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 320
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(container, params)
                    true
                }
                else -> false
            }
        }

        overlayView = container
        windowManager.addView(container, params)
    }

    fun updateCounts(liked: Int, skipped: Int) {
        countLabel?.post {
            countLabel?.text = "♥ $liked"
            skipLabel?.text = "Skip $skipped"
        }
    }

    fun notifyStateChanged(running: Boolean) {
        playButton?.post {
            playButton?.text = if (running) "Ajanony" else "Alefa"
            playButton?.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (running) "#B42318" else "#0B6E4F"))
                cornerRadius = 24f
            }
        }
    }

    override fun onDestroy() {
        overlayView?.let { windowManager.removeView(it) }
        overlayView = null
        instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: FloatingOverlayService? = null
    }
}