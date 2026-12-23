package com.linkpilot.auto

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AutoPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("linkpilot_prefs", Context.MODE_PRIVATE)

    var dailyEnabled: Boolean
        get() = prefs.getBoolean("daily_enabled", true)
        set(v) = prefs.edit().putBoolean("daily_enabled", v).apply()

    var dailyHour: Int
        get() = prefs.getInt("daily_hour", 21)
        set(v) = prefs.edit().putInt("daily_hour", v).apply()

    var dailyMinute: Int
        get() = prefs.getInt("daily_minute", 0)
        set(v) = prefs.edit().putInt("daily_minute", v).apply()

    var sundayEnabled: Boolean
        get() = prefs.getBoolean("sunday_enabled", true)
        set(v) = prefs.edit().putBoolean("sunday_enabled", v).apply()

    var sundayHour: Int
        get() = prefs.getInt("sunday_hour", 19)
        set(v) = prefs.edit().putInt("sunday_hour", v).apply()

    var sundayMinute: Int
        get() = prefs.getInt("sunday_minute", 0)
        set(v) = prefs.edit().putInt("sunday_minute", v).apply()

    var growUntilLimit: Boolean
        get() = prefs.getBoolean("grow_until_limit", true)
        set(v) = prefs.edit().putBoolean("grow_until_limit", v).apply()

    var growCustomCap: Int
        get() = prefs.getInt("grow_custom_cap", 30)
        set(v) = prefs.edit().putInt("grow_custom_cap", v).apply()

    var useDefaultMessage: Boolean
        get() = prefs.getBoolean("use_default_msg", true)
        set(v) = prefs.edit().putBoolean("use_default_msg", v).apply()

    var customMessage: String
        get() = prefs.getString("custom_msg", "Congratulations! Wishing you all the best ahead.") ?: ""
        set(v) = prefs.edit().putString("custom_msg", v).apply()

    var pendingTask: String
        get() = prefs.getString("pending_task", TASK_NONE) ?: TASK_NONE
        set(v) = prefs.edit().putString("pending_task", v).apply()

    var isRunning: Boolean
        get() = prefs.getBoolean("is_running", false)
        set(v) = prefs.edit().putBoolean("is_running", v).apply()

    fun isCatchUpAlreadySent(cardKey: String): Boolean {
        val norm = normalizeKey(cardKey)
        val entries = prefs.getStringSet("sent_catchup_keys", emptySet()) ?: emptySet()
        return entries.any { it.substringBefore("@@") == norm }
    }

    fun markCatchUpSent(cardKey: String) {
        val norm = normalizeKey(cardKey)
        val nowDay = System.currentTimeMillis() / 86_400_000L
        val existing = (prefs.getStringSet("sent_catchup_keys", emptySet()) ?: emptySet())
            .filter {
                val day = it.substringAfter("@@", "0").toLongOrNull() ?: 0L
                nowDay - day <= 14L
            }
            .toMutableSet()
        existing.add("$norm@@$nowDay")
        prefs.edit().putStringSet("sent_catchup_keys", existing).apply()
    }

    fun getSentHistoryCount(): Int {
        return (prefs.getStringSet("sent_catchup_keys", emptySet()) ?: emptySet()).size
    }

    fun clearSentHistory() {
        prefs.edit().remove("sent_catchup_keys").apply()
        addLog("Cleared Catch Up sent history")
    }

    fun addLog(message: String) {
        val time = SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()).format(Date())
        val current = prefs.getString("logs", "") ?: ""
        val lines = mutableListOf("[$time] $message")
        if (current.isNotBlank()) {
            lines.addAll(current.split("\n").take(59))
        }
        prefs.edit().putString("logs", lines.joinToString("\n")).apply()
    }

    fun getLogs(): String {
        return prefs.getString("logs", "No activity yet.") ?: "No activity yet."
    }

    fun clearLogs() {
        prefs.edit().remove("logs").apply()
    }

    private fun normalizeKey(raw: String): String {
        return raw.lowercase(Locale.getDefault())
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
    }

    companion object {
        const val TASK_NONE = "NONE"
        const val TASK_CATCH_UP = "CATCH_UP"
        const val TASK_GROW = "GROW"
    }
}
