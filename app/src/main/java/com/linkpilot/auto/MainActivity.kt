package com.linkpilot.auto

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: AutoPrefs
    private lateinit var statusBadge: TextView
    private lateinit var dailyTimeBtn: Button
    private lateinit var sundayTimeBtn: Button
    private lateinit var historyCountText: TextView
    private lateinit var logText: TextView
    private lateinit var customCapInput: EditText
    private lateinit var customMsgInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AutoPrefs(this)
        NotificationHelper.ensureChannel(this)
        requestNotifPermissionIfNeeded()
        ScheduleManager.syncSchedules(this)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B1220"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(36))
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = "LinkPilot"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Daily Catch Up Messenger + Sunday Grow Auto-Connect"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(4), 0, dp(16))
        })

        // 1. Service & Permissions Card
        val statusCard = makeCard()
        statusBadge = TextView(this).apply {
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        }
        statusCard.addView(statusBadge)

        statusCard.addView(makeButton("Enable Accessibility Service", "#0EA5E9") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        statusCard.addView(spacer(8))
        statusCard.addView(makeButton("Allow Background Launch (Overlay)", "#334155") {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        })
        root.addView(statusCard)
        root.addView(spacer(14))

        // 2. Quick Run Controls Card
        val runCard = makeCard()
        runCard.addView(sectionTitle("Quick Controls"))
        runCard.addView(makeButton("Run Catch Up Now (Today's Messages)", "#10B981") {
            if (!checkReady()) return@makeButton
            ScheduleManager.launchLinkedInForTask(this, AutoPrefs.TASK_CATCH_UP)
        })
        runCard.addView(spacer(8))
        runCard.addView(makeButton("Run Grow Now (Connect Requests)", "#2563EB") {
            if (!checkReady()) return@makeButton
            ScheduleManager.launchLinkedInForTask(this, AutoPrefs.TASK_GROW)
        })
        runCard.addView(spacer(8))
        runCard.addView(makeButton("STOP AUTOMATION", "#EF4444") {
            prefs.pendingTask = AutoPrefs.TASK_NONE
            LinkedInAutoService.instance?.stopTask("Stopped from dashboard")
            Toast.makeText(this, "Stopped", Toast.LENGTH_SHORT).show()
            refreshStatus()
        })
        root.addView(runCard)
        root.addView(spacer(14))

        // 3. Daily Catch Up Schedule Card
        val catchCard = makeCard()
        catchCard.addView(sectionTitle("1. Daily Catch Up Schedule"))

        val dailySwitch = Switch(this).apply {
            text = "Run automatically every day"
            setTextColor(Color.WHITE)
            isChecked = prefs.dailyEnabled
            setOnCheckedChangeListener { _, checked ->
                prefs.dailyEnabled = checked
                ScheduleManager.syncSchedules(this@MainActivity)
                prefs.addLog("Daily Catch Up schedule: ${if (checked) "ON" else "OFF"}")
                refreshStatus()
            }
        }
        catchCard.addView(dailySwitch)
        catchCard.addView(spacer(8))

        dailyTimeBtn = makeButton("Daily Time: ${formatTime(prefs.dailyHour, prefs.dailyMinute)}", "#1E293B") {
            TimePickerDialog(this, { _, h, m ->
                prefs.dailyHour = h
                prefs.dailyMinute = m
                ScheduleManager.syncSchedules(this)
                prefs.addLog("Daily Catch Up set to ${formatTime(h, m)}")
                refreshStatus()
            }, prefs.dailyHour, prefs.dailyMinute, false).show()
        }
        catchCard.addView(dailyTimeBtn)
        catchCard.addView(spacer(10))

        val defaultMsgSwitch = Switch(this).apply {
            text = "Use LinkedIn's pre-filled message"
            setTextColor(Color.parseColor("#CBD5E1"))
            isChecked = prefs.useDefaultMessage
            setOnCheckedChangeListener { _, checked ->
                prefs.useDefaultMessage = checked
                customMsgInput.visibility = if (checked) View.GONE else View.VISIBLE
            }
        }
        catchCard.addView(defaultMsgSwitch)

        customMsgInput = EditText(this).apply {
            setText(prefs.customMessage)
            hint = "Custom catch-up message"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            visibility = if (prefs.useDefaultMessage) View.GONE else View.VISIBLE
        }
        catchCard.addView(customMsgInput)

        catchCard.addView(spacer(8))
        historyCountText = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        catchCard.addView(historyCountText)
        catchCard.addView(spacer(6))
        catchCard.addView(makeButton("Save Message & Clear Sent History", "#334155") {
            prefs.customMessage = customMsgInput.text.toString().trim()
            prefs.clearSentHistory()
            Toast.makeText(this, "Saved & history cleared", Toast.LENGTH_SHORT).show()
            refreshStatus()
        })
        root.addView(catchCard)
        root.addView(spacer(14))

        // 4. Sunday Evening Grow Card
        val growCard = makeCard()
        growCard.addView(sectionTitle("2. Sunday Evening Grow Schedule"))

        val sundaySwitch = Switch(this).apply {
            text = "Run automatically every Sunday"
            setTextColor(Color.WHITE)
            isChecked = prefs.sundayEnabled
            setOnCheckedChangeListener { _, checked ->
                prefs.sundayEnabled = checked
                ScheduleManager.syncSchedules(this@MainActivity)
                prefs.addLog("Sunday Grow schedule: ${if (checked) "ON" else "OFF"}")
                refreshStatus()
            }
        }
        growCard.addView(sundaySwitch)
        growCard.addView(spacer(8))

        sundayTimeBtn = makeButton("Sunday Time: ${formatTime(prefs.sundayHour, prefs.sundayMinute)}", "#1E293B") {
            TimePickerDialog(this, { _, h, m ->
                prefs.sundayHour = h
                prefs.sundayMinute = m
                ScheduleManager.syncSchedules(this)
                prefs.addLog("Sunday Grow set to ${formatTime(h, m)}")
                refreshStatus()
            }, prefs.sundayHour, prefs.sundayMinute, false).show()
        }
        growCard.addView(sundayTimeBtn)
        growCard.addView(spacer(10))

        val untilLimitSwitch = Switch(this).apply {
            text = "Run until weekly limit is reached"
            setTextColor(Color.parseColor("#CBD5E1"))
            isChecked = prefs.growUntilLimit
            setOnCheckedChangeListener { _, checked ->
                prefs.growUntilLimit = checked
                customCapInput.visibility = if (checked) View.GONE else View.VISIBLE
            }
        }
        growCard.addView(untilLimitSwitch)

        customCapInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(prefs.growCustomCap.toString())
            hint = "Custom weekly connect cap (e.g. 30)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            visibility = if (prefs.growUntilLimit) View.GONE else View.VISIBLE
        }
        growCard.addView(customCapInput)

        growCard.addView(spacer(6))
        growCard.addView(makeButton("Save Grow Settings", "#334155") {
            val cap = customCapInput.text.toString().toIntOrNull()?.coerceIn(1, 200) ?: 30
            prefs.growCustomCap = cap
            ScheduleManager.syncSchedules(this)
            Toast.makeText(this, "Grow settings saved", Toast.LENGTH_SHORT).show()
            refreshStatus()
        })
        root.addView(growCard)
        root.addView(spacer(14))

        // 5. Activity Log Card
        val logCard = makeCard()
        logCard.addView(sectionTitle("Activity Log"))
        logText = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, dp(4), 0, dp(10))
        }
        logCard.addView(logText)
        logCard.addView(makeButton("Refresh Logs", "#1E293B") { refreshStatus() })
        logCard.addView(spacer(6))
        logCard.addView(makeButton("Clear Logs", "#334155") {
            prefs.clearLogs()
            refreshStatus()
        })
        root.addView(logCard)

        return scroll
    }

    private fun checkReady(): Boolean {
        if (LinkedInAutoService.instance == null) {
            Toast.makeText(this, "Enable LinkPilot in Accessibility Settings first", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return false
        }
        return true
    }

    private fun refreshStatus() {
        val active = LinkedInAutoService.instance != null
        val overlay = Settings.canDrawOverlays(this)
        statusBadge.text = buildString {
            append(if (active) "● Accessibility: ACTIVE" else "● Accessibility: OFF (Required)")
            append("\n")
            append(if (overlay) "● Auto-Launch Overlay: ON" else "● Auto-Launch Overlay: OFF (Optional)")
            if (prefs.isRunning) append("\n● Status: RUNNING")
        }
        statusBadge.setTextColor(if (active) Color.parseColor("#34D399") else Color.parseColor("#F87171"))
        dailyTimeBtn.text = "Daily Time: ${formatTime(prefs.dailyHour, prefs.dailyMinute)}"
        sundayTimeBtn.text = "Sunday Time: ${formatTime(prefs.sundayHour, prefs.sundayMinute)}"
        historyCountText.text = "Tracked Catch Up cards (last 14 days): ${prefs.getSentHistoryCount()}"
        logText.text = prefs.getLogs()
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
    }

    private fun makeCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111C30"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#1E293B"))
            }
        }
    }

    private fun sectionTitle(label: String): TextView {
        return TextView(this).apply {
            text = label
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
            setPadding(0, 0, 0, dp(10))
        }
    }

    private fun makeButton(label: String, hexColor: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hexColor))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun spacer(heightDp: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp))
        }
    }

    private fun formatTime(hour24: Int, minute: Int): String {
        val amPm = if (hour24 >= 12) "PM" else "AM"
        val h12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return String.format(Locale.getDefault(), "%d:%02d %s", h12, minute, amPm)
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
