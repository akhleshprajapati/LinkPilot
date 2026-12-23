package com.linkpilot.auto

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object ScheduleManager {
    private const val REQ_DAILY = 1001
    private const val REQ_SUNDAY = 1002

    fun syncSchedules(context: Context) {
        val prefs = AutoPrefs(context)
        if (prefs.dailyEnabled) {
            scheduleDailyCatchUp(context, prefs.dailyHour, prefs.dailyMinute)
        } else {
            cancelAlarm(context, ScheduleReceiver.ACTION_DAILY_CATCH_UP, REQ_DAILY)
        }

        if (prefs.sundayEnabled) {
            scheduleSundayGrow(context, prefs.sundayHour, prefs.sundayMinute)
        } else {
            cancelAlarm(context, ScheduleReceiver.ACTION_SUNDAY_GROW, REQ_SUNDAY)
        }
    }

    fun scheduleDailyCatchUp(context: Context, hour: Int, minute: Int) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 5_000L) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        setAlarm(context, cal.timeInMillis, ScheduleReceiver.ACTION_DAILY_CATCH_UP, REQ_DAILY)
    }

    fun scheduleSundayGrow(context: Context, hour: Int, minute: Int) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 5_000L) {
                add(Calendar.WEEK_OF_YEAR, 1)
            }
        }
        setAlarm(context, cal.timeInMillis, ScheduleReceiver.ACTION_SUNDAY_GROW, REQ_SUNDAY)
    }

    private fun setAlarm(context: Context, triggerAtMillis: Long, action: String, reqCode: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ScheduleReceiver::class.java).apply { this.action = action }
        val pending = PendingIntent.getBroadcast(
            context, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
        }
    }

    private fun cancelAlarm(context: Context, action: String, reqCode: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ScheduleReceiver::class.java).apply { this.action = action }
        val pending = PendingIntent.getBroadcast(
            context, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pending)
    }

    fun launchLinkedInForTask(context: Context, task: String): Boolean {
        val prefs = AutoPrefs(context)
        val launchIntent = context.packageManager.getLaunchIntentForPackage("com.linkedin.android")
        if (launchIntent == null) {
            prefs.addLog("LinkedIn app is not installed.")
            NotificationHelper.showResult(context, "LinkPilot Error", "LinkedIn app not found on device.")
            return false
        }
        prefs.pendingTask = task
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return try {
            context.startActivity(launchIntent)
            LinkedInAutoService.instance?.startPendingTask()
            true
        } catch (e: Exception) {
            prefs.addLog("Could not auto-open LinkedIn: ${e.message}")
            false
        }
    }
}
