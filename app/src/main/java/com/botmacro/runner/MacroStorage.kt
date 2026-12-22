package com.botmacro.runner

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object MacroStorage {
    private const val PREFS_NAME = "botmacro_live_prefs"
    private const val KEY_LIVE_JSON = "live_recorded_macro_json"

    fun saveLiveMacro(context: Context, steps: JSONArray, screenW: Int, screenH: Int) {
        val root = JSONObject().apply {
            put("name", "Live Floating Macro")
            put("screenWidth", screenW)
            put("screenHeight", screenH)
            put("loopCount", 0) // 0 = repeat endlessly until Stop
            put("speedMultiplier", 1.0)
            put("jitterPx", 8)
            put("jitterMs", 150)
            put("steps", steps)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIVE_JSON, root.toString())
            .apply()
    }

    fun hasLiveMacro(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .contains(KEY_LIVE_JSON)
    }

    fun clearLiveMacro(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LIVE_JSON)
            .apply()
    }

    fun loadActiveMacroJson(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val live = prefs.getString(KEY_LIVE_JSON, null)
        if (!live.isNullOrEmpty()) return live
        return context.assets.open("macro_steps.json").bufferedReader().use { it.readText() }
    }
}
