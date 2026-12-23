package com.botmacro.runner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_MEDIA_PROJECTION = 4401
    }

    data class AppChoice(val label: String, val packageName: String) {
        override fun toString(): String = "$label ($packageName)"
    }

    private var allApps: List<AppChoice> = emptyList()
    private var filteredApps: List<AppChoice> = emptyList()
    private var selectedPkg: String = "com.arround.afree"
    private var selectedLabel: String = "AFree"

    private lateinit var btnOverlayRef: Button
    private lateinit var btnAccessibilityRef: Button
    private lateinit var btnLaunchRef: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.statusBarColor = Color.parseColor("#090D14")
        window.navigationBarColor = Color.parseColor("#090D14")

        val tvBrandLogo = findViewById<TextView>(R.id.tvBrandLogo)
        val tvVersionChip = findViewById<TextView>(R.id.tvVersionChip)
        val boxNotice = findViewById<LinearLayout>(R.id.boxNotice)
        val cardAppPicker = findViewById<LinearLayout>(R.id.cardAppPicker)
        val dotSelectedApp = findViewById<View>(R.id.dotSelectedApp)
        val statusText = findViewById<TextView>(R.id.tvStatus)
        val tvSelectedApp = findViewById<TextView>(R.id.tvSelectedApp)
        val etSearchApps = findViewById<EditText>(R.id.etSearchApps)
        val lvInstalledApps = findViewById<ListView>(R.id.lvInstalledApps)
        val btnOverlay = findViewById<Button>(R.id.btnOverlayPermission)
        val btnAccessibility = findViewById<Button>(R.id.btnAccessibility)
        val btnResetMacro = findViewById<Button>(R.id.btnResetMacro)
        val btnLaunch = findViewById<Button>(R.id.btnLaunchBot)

        btnOverlayRef = btnOverlay
        btnAccessibilityRef = btnAccessibility
        btnLaunchRef = btnLaunch

        // Dark Emerald Pro visual polish
        tvBrandLogo.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#34D399"), Color.parseColor("#059669"))
        ).apply {
            cornerRadius = dp(16f)
        }
        tvVersionChip.background = roundedBox("#102820", "#10B981", 999f, 1f)
        boxNotice.background = roundedBox("#1A1610", "#F59E0B", 16f, 1f)
        cardAppPicker.background = roundedBox("#121923", "#233042", 20f, 1f)
        dotSelectedApp.background = roundedBox("#10B981", null, 999f, 0f)
        etSearchApps.background = roundedBox("#0C121B", "#243244", 14f, 1f)
        btnLaunch.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor("#10B981"), Color.parseColor("#059669"))
        ).apply {
            cornerRadius = dp(16f)
        }
        btnResetMacro.paintFlags = btnResetMacro.paintFlags or Paint.UNDERLINE_TEXT_FLAG

        val prefs = getSharedPreferences("botmacro_ui", Context.MODE_PRIVATE)
        selectedPkg = prefs.getString("target_pkg", "com.arround.afree") ?: "com.arround.afree"
        selectedLabel = prefs.getString("target_label", selectedPkg) ?: selectedPkg

        allApps = loadInstalledLaunchableApps()
        val matched = allApps.firstOrNull { it.packageName == selectedPkg }
        if (matched != null) {
            selectedLabel = matched.label
        } else if (allApps.isNotEmpty() && selectedPkg == "com.target.app") {
            selectedPkg = allApps.first().packageName
            selectedLabel = allApps.first().label
        }

        fun updateSelectedBanner() {
            prefs.edit()
                .putString("target_pkg", selectedPkg)
                .putString("target_label", selectedLabel)
                .apply()
            tvSelectedApp.text = "$selectedLabel\n$selectedPkg"
            btnLaunch.text = "Start Bot & Open $selectedLabel"
        }
        updateSelectedBanner()

        filteredApps = allApps
        val adapter = object : ArrayAdapter<AppChoice>(
            this,
            0,
            filteredApps.toMutableList()
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val item = getItem(position)
                val isSelected = item?.packageName == selectedPkg

                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpInt(12f), dpInt(10f), dpInt(12f), dpInt(10f))
                    background = if (isSelected) {
                        roundedBox("#102A21", "#10B981", 12f, 1f)
                    } else {
                        null
                    }
                }

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }

                val tvName = TextView(context).apply {
                    text = item?.label ?: ""
                    setTextColor(if (isSelected) Color.parseColor("#6EE7B7") else Color.parseColor("#F1F5F9"))
                    textSize = 14f
                    setTypeface(typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                }
                val tvPkg = TextView(context).apply {
                    text = item?.packageName ?: ""
                    setTextColor(Color.parseColor("#64748B"))
                    textSize = 11f
                }

                textCol.addView(tvName)
                textCol.addView(tvPkg)
                row.addView(textCol)

                if (isSelected) {
                    val tvCheck = TextView(context).apply {
                        text = "✓"
                        setTextColor(Color.parseColor("#10B981"))
                        textSize = 16f
                        setTypeface(typeface, Typeface.BOLD)
                    }
                    row.addView(tvCheck)
                }
                return row
            }
        }

        lvInstalledApps.adapter = adapter
        lvInstalledApps.setOnTouchListener { v, _ ->
            v.parent.requestDisallowInterceptTouchEvent(true)
            false
        }

        lvInstalledApps.setOnItemClickListener { _, _, position, _ ->
            val picked = filteredApps.getOrNull(position) ?: return@setOnItemClickListener
            selectedPkg = picked.packageName
            selectedLabel = picked.label
            updateSelectedBanner()
            adapter.notifyDataSetChanged()
            Toast.makeText(this, "Voasafidy: ${picked.label}", Toast.LENGTH_SHORT).show()
        }

        etSearchApps.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = (s?.toString() ?: "").trim().lowercase()
                filteredApps = if (q.isEmpty()) {
                    allApps
                } else {
                    allApps.filter {
                        it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                    }
                }
                adapter.clear()
                adapter.addAll(filteredApps)
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, "Overlay efa velona!", Toast.LENGTH_SHORT).show()
            }
        }

        btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnResetMacro.setOnClickListener {
            MacroStorage.clearLiveMacro(this)
            MacroAccessibilityService.instance?.resetCounters()
            statusText.text = "Auto Smart-Like vonona (1s-1.5s · Orange skip)"
            Toast.makeText(this, "Kaontera naverina 0!", Toast.LENGTH_SHORT).show()
        }

        btnLaunch.setOnClickListener {
            updateSelectedBanner()

            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Velomy aloha ny Overlay!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (MacroAccessibilityService.instance == null) {
                Toast.makeText(this, "Velomy aloha ny Accessibilite!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (!ScreenColorReader.hasPermission()) {
                val mpMgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                @Suppress("DEPRECATION")
                startActivityForResult(mpMgr.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION)
            } else {
                startOverlayAndOpenTarget()
            }
        }

        statusText.text = "Auto Smart-Like vonona (1s-1.5s · Orange skip)"
        updatePermissionTiles()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionTiles()
    }

    private fun updatePermissionTiles() {
        val overlayOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else true
        val accOk = MacroAccessibilityService.instance != null

        btnOverlayRef.text = if (overlayOk) "Overlay ✓" else "Overlay"
        btnOverlayRef.setTextColor(Color.parseColor(if (overlayOk) "#6EE7B7" else "#E2E8F0"))
        btnOverlayRef.background = roundedBox(
            if (overlayOk) "#0E231C" else "#121923",
            if (overlayOk) "#10B981" else "#263547",
            14f,
            1f
        )

        btnAccessibilityRef.text = if (accOk) "Accessibilite ✓" else "Accessibilite"
        btnAccessibilityRef.setTextColor(Color.parseColor(if (accOk) "#6EE7B7" else "#E2E8F0"))
        btnAccessibilityRef.background = roundedBox(
            if (accOk) "#0E231C" else "#121923",
            if (accOk) "#10B981" else "#263547",
            14f,
            1f
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                ScreenColorReader.setPermissionData(resultCode, data)
                Toast.makeText(
                    this,
                    "Fanamarinana loko ORANGE velona!",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    this,
                    "Tsy afaka mijery loko orange raha tsy ekena!",
                    Toast.LENGTH_LONG
                ).show()
            }
            startOverlayAndOpenTarget()
        }
    }

    private fun startOverlayAndOpenTarget() {
        val overlayIntent = Intent(this, FloatingControlService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(overlayIntent)
            } else {
                startService(overlayIntent)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Overlay error: ${e.message}", Toast.LENGTH_LONG).show()
            return
        }

        val targetLaunch = if (selectedPkg.isNotEmpty()) {
            packageManager.getLaunchIntentForPackage(selectedPkg)
        } else null

        if (targetLaunch != null) {
            targetLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    startActivity(targetLaunch)
                } catch (_: Exception) {
                    Toast.makeText(this, "Tsy afaka nanokatra ilay app.", Toast.LENGTH_LONG).show()
                }
            }, 350L)
        } else {
            Toast.makeText(this, "Misafidiana app aloha eo amin'ny lisitra.", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadInstalledLaunchableApps(): List<AppChoice> {
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = packageManager.queryIntentActivities(intent, 0)
        val seen = HashSet<String>()
        val result = ArrayList<AppChoice>()
        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == packageName || !seen.add(pkg)) continue
            val label = info.loadLabel(packageManager)?.toString() ?: pkg
            result.add(AppChoice(label, pkg))
        }
        return result.sortedBy { it.label.lowercase() }
    }

    private fun roundedBox(
        fillHex: String,
        strokeHex: String?,
        radiusDp: Float,
        strokeDp: Float
    ): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        cornerRadius = dp(radiusDp)
        if (strokeHex != null && strokeDp > 0f) {
            setStroke(dpInt(strokeDp), Color.parseColor(strokeHex))
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun dpInt(value: Float): Int = (value * resources.displayMetrics.density).toInt()
}
