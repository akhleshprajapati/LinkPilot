package com.linkpilot.auto

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = AutoPrefs(context)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                ScheduleManager.syncSchedules(context)
                prefs.addLog("Device rebooted: schedules restored.")
            }

            ACTION_STOP_RUN -> {
                prefs.pendingTask = AutoPrefs.TASK_NONE
                LinkedInAutoService.instance?.stopTask("Stopped from notification")
                NotificationHelper.showResult(context, "LinkPilot Stopped", "Automation halted by user.")
            }

            ACTION_RUN_NOW -> {
                val task = intent.getStringExtra("task") ?: AutoPrefs.TASK_CATCH_UP
                prefs.addLog("Notification trigger started: $task")
                ScheduleManager.launchLinkedInForTask(context, task)
            }

            ACTION_DAILY_CATCH_UP -> {
                ScheduleManager.syncSchedules(context)
                triggerScheduledTask(
                    context,
                    AutoPrefs.TASK_CATCH_UP,
                    "Daily LinkedIn Catch Up",
                    "Tap to send today's Catch Up messages."
                )
            }

            ACTION_SUNDAY_GROW -> {
                ScheduleManager.syncSchedules(context)
                triggerScheduledTask(
                    context,
                    AutoPrefs.TASK_GROW,
                    "Sunday LinkedIn Grow",
                    "Tap to send Grow connect requests until weekly limit."
                )
            }
        }
    }

    private fun triggerScheduledTask(context: Context, task: String, title: String, promptText: String) {
        val prefs = AutoPrefs(context)
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val canOverlay = Settings.canDrawOverlays(context)
        val screenUnlocked = pm.isInteractive && !km.isKeyguardLocked

        if (screenUnlocked && canOverlay && LinkedInAutoService.instance != null) {
            prefs.addLog("Auto-launching scheduled task: $task")
            val opened = ScheduleManager.launchLinkedInForTask(context, task)
            if (!opened) {
                NotificationHelper.showTapToStart(context, task, title, promptText)
            }
        } else {
            prefs.addLog("Scheduled $task ready (waiting for unlock/tap).")
            NotificationHelper.showTapToStart(context, task, title, promptText)
        }
    }

    companion object {
        const val ACTION_DAILY_CATCH_UP = "com.linkpilot.auto.ACTION_DAILY_CATCH_UP"
        const val ACTION_SUNDAY_GROW = "com.linkpilot.auto.ACTION_SUNDAY_GROW"
        const val ACTION_RUN_NOW = "com.linkpilot.auto.ACTION_RUN_NOW"
        const val ACTION_STOP_RUN = "com.linkpilot.auto.ACTION_STOP_RUN"
    }
}
