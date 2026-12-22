package com.botmacro.runner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_MEDIA_PROJECTION = 4401
    }

    data class AppChoice(val label: String, val packageName: String) {
        override fun toString(): String = "$label\n$packageName"
    }

    private var allApps: List<AppChoice> = emptyList()
    private var filteredApps: List<AppChoice> = emptyList()
    private var selectedPkg: String = "com.video.earn.app"
    private var selectedLabel: String = "com.video.earn.app"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val statusText = findViewById<TextView>(R.id.tvStatus)
        val tvSelectedApp = findViewById<TextView>(R.id.tvSelectedApp)
        val etSearchApps = findViewById<EditText>(R.id.etSearchApps)
        val lvInstalledApps = findViewById<ListView>(R.id.lvInstalledApps)
        val btnOverlay = findViewById<Button>(R.id.btnOverlayPermission)
        val btnAccessibility = findViewById<Button>(R.id.btnAccessibility)
        val btnResetMacro = findViewById<Button>(R.id.btnResetMacro)
        val btnLaunch = findViewById<Button>(R.id.btnLaunchBot)

        val prefs = getSharedPreferences("botmacro_ui", Context.MODE_PRIVATE)
        selectedPkg = prefs.getString("target_pkg", "com.video.earn.app") ?: "com.video.earn.app"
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
            tvSelectedApp.text = "Selected APK (Locked): $selectedLabel ($selectedPkg)"
        }
        updateSelectedBanner()

        filteredApps = allApps
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            filteredApps.toMutableList()
        )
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
            Toast.makeText(this, "Locked to ${picked.label}", Toast.LENGTH_SHORT).show()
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
                Toast.makeText(this, "Overlay permission already granted", Toast.LENGTH_SHORT).show()
            }
        }

        btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnResetMacro.setOnClickListener {
            MacroStorage.clearLiveMacro(this)
            MacroAccessibilityService.instance?.resetCounters()
            statusText.text = "Auto Smart-Like vonona (2s-4s random)"
            Toast.makeText(this, "Kaontera naverina 0. Auto Smart-Like vonona!", Toast.LENGTH_SHORT).show()
        }

        btnLaunch.setOnClickListener {
            updateSelectedBanner()

            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant Overlay permission first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (MacroAccessibilityService.instance == null) {
                Toast.makeText(this, "Enable BotMacro Accessibility Service first", Toast.LENGTH_SHORT).show()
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

        statusText.text = "Auto Smart-Like vonona (2s-4s random · Orange skip)"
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
            Toast.makeText(this, "Pick an installed APK from the list first.", Toast.LENGTH_LONG).show()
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
}
