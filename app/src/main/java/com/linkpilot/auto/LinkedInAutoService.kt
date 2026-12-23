package com.linkpilot.auto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale
import kotlin.random.Random

class LinkedInAutoService : AccessibilityService() {

    private lateinit var prefs: AutoPrefs
    private val handler = Handler(Looper.getMainLooper())

    private var activeTask: String = AutoPrefs.TASK_NONE
    private var sentCount = 0
    private var consecutiveSeenCards = 0
    private var emptyScrollCount = 0
    private var lastScreenSignature = ""
    private var awaitingComposerForKey: String? = null
    private var composerWaitRetries = 0
    private var awayTicks = 0
    private val growTappedKeys = mutableSetOf<String>()

    private val loopRunnable = Runnable { runStep() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = AutoPrefs(this)
        instance = this
        prefs.addLog("Accessibility Service connected.")
        startPendingTask()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == LINKEDIN_PKG) {
            awayTicks = 0
            if (activeTask == AutoPrefs.TASK_NONE && prefs.pendingTask != AutoPrefs.TASK_NONE) {
                startPendingTask()
            }
        }
    }

    override fun onInterrupt() {
        stopTask("Accessibility service interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (::prefs.isInitialized) prefs.isRunning = false
        if (instance == this) instance = null
    }

    fun startPendingTask() {
        val task = prefs.pendingTask
        if (task == AutoPrefs.TASK_NONE) return
        if (activeTask != AutoPrefs.TASK_NONE) return

        activeTask = task
        prefs.pendingTask = AutoPrefs.TASK_NONE
        prefs.isRunning = true

        sentCount = 0
        consecutiveSeenCards = 0
        emptyScrollCount = 0
        lastScreenSignature = ""
        awaitingComposerForKey = null
        composerWaitRetries = 0
        awayTicks = 0
        growTappedKeys.clear()

        val label = if (task == AutoPrefs.TASK_CATCH_UP) "Daily Catch Up" else "Sunday Grow"
        prefs.addLog("Started $label automation.")
        NotificationHelper.showRunning(this, "LinkPilot: $label", "Opening LinkedIn...")
        scheduleNext(2600L)
    }

    fun stopTask(reason: String, notifyUser: Boolean = true) {
        val finishedTask = activeTask
        handler.removeCallbacksAndMessages(null)
        activeTask = AutoPrefs.TASK_NONE
        awaitingComposerForKey = null
        if (::prefs.isInitialized) {
            prefs.isRunning = false
            prefs.pendingTask = AutoPrefs.TASK_NONE
            prefs.addLog("Stopped ($finishedTask): $reason")
        }
        if (notifyUser) {
            val title = when (finishedTask) {
                AutoPrefs.TASK_CATCH_UP -> "Catch Up Complete ($sentCount sent)"
                AutoPrefs.TASK_GROW -> "Sunday Grow Complete ($sentCount sent)"
                else -> "LinkPilot Stopped"
            }
            NotificationHelper.showResult(this, title, reason)
        } else {
            NotificationHelper.cancelRunning(this)
        }
    }

    private fun scheduleNext(delayMs: Long) {
        handler.removeCallbacks(loopRunnable)
        if (activeTask != AutoPrefs.TASK_NONE) {
            handler.postDelayed(loopRunnable, delayMs)
        }
    }

    private fun runStep() {
        if (activeTask == AutoPrefs.TASK_NONE) return

        val root = rootInActiveWindow
        if (root == null) {
            scheduleNext(1500L)
            return
        }

        val currentPkg = root.packageName?.toString() ?: ""
        if (currentPkg != LINKEDIN_PKG) {
            awayTicks++
            if (awayTicks >= 5) {
                stopTask("Left LinkedIn app — auto-stopped for safety")
                return
            }
            scheduleNext(1600L)
            return
        }
        awayTicks = 0

        val allNodes = collectNodes(root)
        val combinedText = allNodes.mapNotNull { nodeText(it).takeIf { t -> t.isNotBlank() } }
            .joinToString(" | ")
            .lowercase(Locale.getDefault())

        val limitHit = detectLimitOrWarning(combinedText)
        if (limitHit != null) {
            dismissPopupIfPresent(allNodes)
            stopTask("Reached limit / warning: $limitHit ($sentCount completed)")
            return
        }

        when (activeTask) {
            AutoPrefs.TASK_CATCH_UP -> runCatchUpStep(allNodes, combinedText)
            AutoPrefs.TASK_GROW -> runGrowStep(allNodes, combinedText)
        }
    }

    private fun runCatchUpStep(nodes: List<AccessibilityNodeInfo>, combinedText: String) {
        val editNode = nodes.firstOrNull {
            it.className?.toString()?.contains("EditText") == true && it.isVisibleToUser
        }
        val sendNode = nodes.firstOrNull {
            val t = nodeText(it).trim().lowercase(Locale.getDefault())
            (t == "send" || t == "send message") && it.isVisibleToUser && it.isEnabled
        }

        if (editNode != null && sendNode != null) {
            if (!prefs.useDefaultMessage && prefs.customMessage.isNotBlank()) {
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        prefs.customMessage
                    )
                }
                editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }

            if (tapNode(sendNode)) {
                sentCount++
                val pendingKey = awaitingComposerForKey
                if (pendingKey != null) {
                    prefs.markCatchUpSent(pendingKey)
                }
                prefs.addLog("Catch Up sent #$sentCount (${pendingKey ?: "card"})")
                NotificationHelper.showRunning(this, "LinkPilot: Catch Up", "Sent $sentCount messages today...")
                awaitingComposerForKey = null
                composerWaitRetries = 0
                handler.postDelayed({
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    scheduleNext(randomDelay(4000L, 7500L))
                }, 1800L)
                return
            }
        }

        val waitingKey = awaitingComposerForKey
        if (waitingKey != null) {
            composerWaitRetries++
            if (composerWaitRetries <= 3) {
                scheduleNext(1500L)
                return
            } else {
                prefs.markCatchUpSent(waitingKey)
                awaitingComposerForKey = null
                composerWaitRetries = 0
            }
        }

        if (!isOnCatchUpScreen(nodes, combinedText)) {
            val catchUpTab = findExactNode(nodes, listOf("catch up"))
            if (catchUpTab != null) {
                tapNode(catchUpTab)
                scheduleNext(2200L)
                return
            }
            val networkTab = findBottomNavNode(nodes, listOf("network", "my network"))
            if (networkTab != null) {
                tapNode(networkTab)
                scheduleNext(2400L)
                return
            }
            performGlobalAction(GLOBAL_ACTION_BACK)
            scheduleNext(2000L)
            return
        }

        val screenH = resources.displayMetrics.heightPixels
        val actionButtons = nodes.filter { node ->
            if (!node.isVisibleToUser) return@filter false
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.top < screenH * 0.16 || rect.bottom > screenH * 0.88) return@filter false
            val t = nodeText(node).trim().lowercase(Locale.getDefault())
            t.startsWith("congrats") ||
                t.startsWith("say happy birthday") ||
                t.startsWith("say congrats") ||
                t.startsWith("celebrate") ||
                (t.startsWith("message") && t.length <= 15)
        }.sortedBy {
            val r = Rect()
            it.getBoundsInScreen(r)
            r.top
        }

        var unseenFound = false
        for (btn in actionButtons) {
            val cardKey = extractCardSignature(btn)
            if (prefs.isCatchUpAlreadySent(cardKey)) {
                consecutiveSeenCards++
                if (consecutiveSeenCards >= 4) {
                    stopTask("All new Catch Up cards for today messaged ($sentCount sent)")
                    return
                }
            } else {
                consecutiveSeenCards = 0
                emptyScrollCount = 0
                unseenFound = true
                awaitingComposerForKey = cardKey
                composerWaitRetries = 0
                tapNode(btn)
                scheduleNext(2600L)
                return
            }
        }

        if (!unseenFound) {
            if (combinedText == lastScreenSignature) {
                emptyScrollCount++
            } else {
                emptyScrollCount = 0
                lastScreenSignature = combinedText
            }

            if (emptyScrollCount >= 3) {
                stopTask("Reached end of Catch Up feed ($sentCount sent)")
                return
            }
            swipeUp()
            scheduleNext(randomDelay(2400L, 3800L))
        }
    }

    private fun runGrowStep(nodes: List<AccessibilityNodeInfo>, combinedText: String) {
        if (!prefs.growUntilLimit && sentCount >= prefs.growCustomCap) {
            stopTask("Reached custom Grow cap ($sentCount connects sent)")
            return
        }

        val sendWithoutNote = findExactNode(nodes, listOf("send without a note", "send now"))
        if (sendWithoutNote != null) {
            tapNode(sendWithoutNote)
            scheduleNext(randomDelay(4000L, 6500L))
            return
        }

        if (combinedText.contains("how do you know") || combinedText.contains("enter their email")) {
            dismissPopupIfPresent(nodes)
            scheduleNext(2200L)
            return
        }

        if (!isOnGrowScreen(nodes, combinedText)) {
            val growTab = findExactNode(nodes, listOf("grow"))
            if (growTab != null) {
                tapNode(growTab)
                scheduleNext(2300L)
                return
            }
            val networkTab = findBottomNavNode(nodes, listOf("network", "my network"))
            if (networkTab != null) {
                tapNode(networkTab)
                scheduleNext(2400L)
                return
            }
            performGlobalAction(GLOBAL_ACTION_BACK)
            scheduleNext(2000L)
            return
        }

        val screenH = resources.displayMetrics.heightPixels
        val connectButtons = nodes.filter { node ->
            if (!node.isVisibleToUser) return@filter false
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.top < screenH * 0.16 || rect.bottom > screenH * 0.88) return@filter false
            val text = node.text?.toString()?.trim()?.lowercase(Locale.getDefault()) ?: ""
            val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.getDefault()) ?: ""
            text == "connect" || desc == "connect" || desc.startsWith("invite ")
        }.sortedWith(
            compareBy<AccessibilityNodeInfo>(
                {
                    val r = Rect()
                    it.getBoundsInScreen(r)
                    r.top / 120
                },
                {
                    val r = Rect()
                    it.getBoundsInScreen(r)
                    r.left
                }
            )
        )

        for (btn in connectButtons) {
            val cardKey = extractCardSignature(btn)
            if (growTappedKeys.contains(cardKey)) continue

            growTappedKeys.add(cardKey)
            emptyScrollCount = 0
            if (tapNode(btn)) {
                sentCount++
                prefs.addLog("Grow connect #$sentCount sent")
                val modeText = if (prefs.growUntilLimit) "until weekly limit" else "cap ${prefs.growCustomCap}"
                NotificationHelper.showRunning(
                    this,
                    "LinkPilot: Sunday Grow",
                    "Sent $sentCount requests ($modeText)..."
                )

                val nextDelay = if (sentCount % 10 == 0) {
                    prefs.addLog("Cooling down 25-40s for account safety...")
                    randomDelay(25_000L, 40_000L)
                } else {
                    randomDelay(6000L, 11500L)
                }
                scheduleNext(nextDelay)
                return
            }
        }

        if (combinedText == lastScreenSignature) {
            emptyScrollCount++
        } else {
            emptyScrollCount = 0
            lastScreenSignature = combinedText
        }

        if (emptyScrollCount >= 5) {
            stopTask("No more Grow suggestions found ($sentCount requests sent)")
            return
        }

        swipeUp()
        scheduleNext(randomDelay(2600L, 4200L))
    }

    private fun isOnCatchUpScreen(nodes: List<AccessibilityNodeInfo>, combinedText: String): Boolean {
        val tab = findExactNode(nodes, listOf("catch up"))
        if (tab != null && tab.isSelected) return true
        return combinedText.contains("job changes") && combinedText.contains("birthdays")
    }

    private fun isOnGrowScreen(nodes: List<AccessibilityNodeInfo>, combinedText: String): Boolean {
        val tab = findExactNode(nodes, listOf("grow"))
        if (tab != null && tab.isSelected) return true
        return combinedText.contains("people you may know") || combinedText.contains("invitations")
    }

    private fun detectLimitOrWarning(lowerText: String): String? {
        val triggers = listOf(
            "weekly invitation limit",
            "reached the weekly",
            "invitation limit",
            "too many invitations",
            "temporarily restricted",
            "account restricted",
            "unusual activity",
            "security verification"
        )
        return triggers.firstOrNull { lowerText.contains(it) }
    }

    private fun dismissPopupIfPresent(nodes: List<AccessibilityNodeInfo>) {
        val dismiss = findExactNode(nodes, listOf("got it", "ok", "dismiss", "close", "cancel"))
        if (dismiss != null) {
            tapNode(dismiss)
        } else {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    private fun extractCardSignature(buttonNode: AccessibilityNodeInfo): String {
        var container: AccessibilityNodeInfo? = buttonNode.parent
        var bestText = ""
        for (depth in 0 until 3) {
            val c = container ?: break
            val texts = collectNodes(c)
                .mapNotNull { it.text?.toString()?.trim() }
                .filter {
                    it.length > 2 &&
                        !it.equals("connect", true) &&
                        !it.startsWith("congrats", true) &&
                        !it.equals("pending", true)
                }
                .distinct()
                .take(3)
            if (texts.isNotEmpty()) {
                bestText = texts.joinToString("|")
                break
            }
            container = c.parent
        }
        if (bestText.isBlank()) {
            val r = Rect()
            buttonNode.getBoundsInScreen(r)
            bestText = "card_${r.left}_${r.top}_${nodeText(buttonNode)}"
        }
        return bestText
    }

    private fun findExactNode(nodes: List<AccessibilityNodeInfo>, targets: List<String>): AccessibilityNodeInfo? {
        return nodes.firstOrNull { node ->
            if (!node.isVisibleToUser) return@firstOrNull false
            val t = nodeText(node).trim().lowercase(Locale.getDefault())
            targets.any { t == it }
        }
    }

    private fun findBottomNavNode(nodes: List<AccessibilityNodeInfo>, targets: List<String>): AccessibilityNodeInfo? {
        val screenH = resources.displayMetrics.heightPixels
        return nodes.firstOrNull { node ->
            if (!node.isVisibleToUser) return@firstOrNull false
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top < screenH * 0.82) return@firstOrNull false
            val t = nodeText(node).trim().lowercase(Locale.getDefault())
            targets.any { t == it || t.contains(it) }
        }
    }

    private fun tapNode(node: AccessibilityNodeInfo): Boolean {
        var curr: AccessibilityNodeInfo? = node
        var depth = 0
        while (curr != null && depth < 4) {
            if (curr.isClickable && curr.isEnabled) {
                if (curr.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            curr = curr.parent
            depth++
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() <= 0 || rect.height() <= 0) return false
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 90L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun swipeUp() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * (0.45f + Random.nextFloat() * 0.1f)
        val startY = dm.heightPixels * 0.76f
        val endY = dm.heightPixels * 0.28f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, Random.nextLong(380L, 580L)))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun collectNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty() && result.size < 450) {
            val current = stack.removeLast()
            result.add(current)
            for (i in current.childCount - 1 downTo 0) {
                current.getChild(i)?.let { stack.add(it) }
            }
        }
        return result
    }

    private fun nodeText(node: AccessibilityNodeInfo): String {
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) return t
        return node.contentDescription?.toString()?.trim() ?: ""
    }

    private fun randomDelay(minMs: Long, maxMs: Long): Long {
        return Random.nextLong(minMs, maxMs)
    }

    companion object {
        const val LINKEDIN_PKG = "com.linkedin.android"
        @Volatile
        var instance: LinkedInAutoService? = null
    }
}
