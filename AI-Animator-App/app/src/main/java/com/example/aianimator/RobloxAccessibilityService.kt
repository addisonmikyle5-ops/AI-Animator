package com.example.aianimator

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale

class RobloxAccessibilityService : AccessibilityService() {
    private var preferences: SharedPreferences? = null
    private var stopListenerRegistered = false
    private var stopping = false
    private var lastInspectionAt = 0L
    private var automationListenerRegistered = false
    private val automationListener =
        SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
            if (key == AccessibilityAutomationBridge.COMMAND_ID && !stopping) {
                sharedPreferences.getString(AccessibilityAutomationBridge.COMMAND_ID, null)?.let {
                    AccessibilityAutomationBridge.pending(this)?.let(::executeAutomationCommand)
                }
            }
        }
    private val heartbeatHandler = Handler(Looper.getMainLooper())
    private val heartbeat = object : Runnable {
        override fun run() {
            if (preferences != null && !stopping) {
                AccessibilityMonitor.recordServiceConnection(this@RobloxAccessibilityService, connected = true)
                heartbeatHandler.postDelayed(this, SERVICE_HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    private val stopListener = SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
        if (key == AccessibilityMonitor.STOP_REQUESTED &&
            sharedPreferences.getBoolean(AccessibilityMonitor.STOP_REQUESTED, false)
        ) {
            stopMonitoring()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val servicePreferences = getSharedPreferences(AccessibilityMonitor.PREFERENCES, MODE_PRIVATE)
        preferences = servicePreferences
        servicePreferences.registerOnSharedPreferenceChangeListener(stopListener)
        stopListenerRegistered = true
        servicePreferences.registerOnSharedPreferenceChangeListener(automationListener)
        automationListenerRegistered = true
        AccessibilityMonitor.recordServiceConnection(this, connected = true)
        heartbeatHandler.removeCallbacks(heartbeat)
        heartbeatHandler.postDelayed(heartbeat, SERVICE_HEARTBEAT_INTERVAL_MS)
        if (AccessibilityMonitor.stopRequested(this)) {
            stopMonitoring()
        } else {
            AccessibilityMonitor.recordWindow(this, robloxForeground = false)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (stopping || event == null) return
        val eventPackage = event.packageName?.toString()
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (eventPackage == ROBLOX_PACKAGE) {
                    inspectRobloxControls()
                } else {
                    AccessibilityMonitor.recordWindow(this, robloxForeground = false)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (eventPackage == ROBLOX_PACKAGE) inspectRobloxControls()
            }
        }
    }

    private fun inspectRobloxControls() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastInspectionAt < INSPECTION_INTERVAL_MS) return
        lastInspectionAt = now

        val root = windows.asSequence()
            .mapNotNull { it.root }
            .firstOrNull { it.packageName?.toString() == ROBLOX_PACKAGE }
            ?: rootInActiveWindow?.takeIf { it.packageName?.toString() == ROBLOX_PACKAGE }

        if (root == null) {
            AccessibilityMonitor.recordWindow(this, robloxForeground = true)
            return
        }

        val (nodeCount, labels) = summarizeInteractiveNodes(root)
        AccessibilityMonitor.recordWindow(
            this,
            robloxForeground = true,
            interactiveNodeCount = nodeCount,
            recognizedControls = labels
        )
    }

    private fun summarizeInteractiveNodes(root: AccessibilityNodeInfo): Pair<Int, Set<String>> {
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        val recognized = linkedSetOf<String>()
        nodes.add(root)
        var visited = 0
        var interactiveCount = 0

        while (nodes.isNotEmpty() && visited < MAX_NODES_TO_INSPECT) {
            val node = nodes.removeFirst()
            visited++
            if ((node.isClickable || node.isCheckable) && !node.isEditable && !node.isPassword) {
                interactiveCount++
                val label = node.contentDescription?.toString() ?: node.text?.toString()
                val normalizedLabel = label?.trim()?.lowercase(Locale.ROOT)
                if (normalizedLabel != null) {
                    RECOGNIZED_CONTROL_LABELS[normalizedLabel]?.let(recognized::add)
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(nodes::addLast)
            }
        }
        return interactiveCount to recognized
    }

    private fun executeAutomationCommand(command: AccessibilityAutomationCommand) {
        AccessibilityAutomationBridge.markRunning(this, command.id)
        if (!AccessibilityMonitor.snapshot(this).robloxForeground) {
            AccessibilityAutomationBridge.finish(
                this,
                command.id,
                false,
                "Stopped because Roblox is not detected in the foreground."
            )
            return
        }
        val root = findRobloxRoot() ?: run {
            AccessibilityAutomationBridge.finish(
                this,
                command.id,
                false,
                "The Roblox accessibility window is unavailable."
            )
            return
        }

        when (command.type) {
            AccessibilityAutomationCommandType.SELECT_LABEL -> {
                val node = findExactNode(root, command.label)
                if (node == null) {
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        false,
                        "The '${command.label}' control was not exposed. Perform this step manually."
                    )
                    return
                }
                val accepted = node.isEnabled && node.isVisibleToUser &&
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (accepted) {
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        true,
                        "The accessibility helper dispatched a click on '${command.label}'. Verify the editor visually."
                    )
                } else {
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        false,
                        "The '${command.label}' control could not be activated."
                    )
                }
            }
            AccessibilityAutomationCommandType.SET_TIMELINE -> {
                val timeline = findTimelineNode(root)
                if (timeline == null) {
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        false,
                        "The timeline was not exposed as an adjustable accessibility control."
                    )
                    return
                }
                val range = timeline.rangeInfo
                if (range == null) {
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        false,
                        "A timeline control was found, but it is not adjustable through Android accessibility."
                    )
                    return
                }
                val target = range.min + (
                    (range.max - range.min) * command.progressPercent / 100.0
                ).toFloat()
                val arguments = Bundle().apply {
                    putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, target)
                }
                val accepted = timeline.isEnabled && timeline.isVisibleToUser &&
                    timeline.performAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                        arguments
                    )
                if (accepted) {
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        true,
                        "The exposed timeline control accepted an approximate ${command.progressPercent}% position. Verify it visually."
                    )
                } else {
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        false,
                        "The timeline position could not be set through Android accessibility."
                    )
                }
            }
            AccessibilityAutomationCommandType.PREVIEW -> {
                val play = findExactNode(root, command.label.ifBlank { "Play" })
                if (play == null) {
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        false,
                        "The Play control was not exposed."
                    )
                } else {
                    val accepted = play.isEnabled && play.isVisibleToUser &&
                        play.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    AccessibilityAutomationBridge.finish(
                        this,
                        command.id,
                        accepted,
                        if (accepted) {
                            "The exposed Play control was activated. Verify the preview visually."
                        } else {
                            "The Play control could not be activated."
                        }
                    )
                }
            }
        }
    }

    private fun findRobloxRoot(): AccessibilityNodeInfo? =
        windows.asSequence()
            .mapNotNull { it.root }
            .firstOrNull { it.packageName?.toString() == ROBLOX_PACKAGE }
            ?: rootInActiveWindow?.takeIf { it.packageName?.toString() == ROBLOX_PACKAGE }

    private fun findExactNode(
        root: AccessibilityNodeInfo,
        label: String
    ): AccessibilityNodeInfo? {
        val target = label.trim().lowercase(Locale.ROOT)
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        nodes.add(root)
        var visited = 0
        while (nodes.isNotEmpty() && visited < MAX_NODES_TO_INSPECT) {
            val node = nodes.removeFirst()
            visited++
            val nodeLabel = (node.contentDescription?.toString() ?: node.text?.toString())
                ?.trim()?.lowercase(Locale.ROOT)
            if (nodeLabel == target && node.isClickable) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(nodes::addLast)
            }
        }
        return null
    }

    private fun findTimelineNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        nodes.add(root)
        var visited = 0
        var labeledTimeline: AccessibilityNodeInfo? = null
        while (nodes.isNotEmpty() && visited < MAX_NODES_TO_INSPECT) {
            val node = nodes.removeFirst()
            visited++
            val label = (node.contentDescription?.toString() ?: node.text?.toString())
                ?.trim()?.lowercase(Locale.ROOT)
            val className = node.className?.toString()?.lowercase(Locale.ROOT).orEmpty()
            if (node.rangeInfo != null &&
                (label?.contains("timeline") == true ||
                    className.contains("seekbar") ||
                    className.contains("progressbar"))
            ) {
                return node
            }
            if (label?.contains("timeline") == true) labeledTimeline = node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(nodes::addLast)
            }
        }
        return labeledTimeline
    }

    override fun onInterrupt() {
        AccessibilityMonitor.recordWindow(this, robloxForeground = false)
        AccessibilityMonitor.recordServiceConnection(this, connected = false)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        releaseMonitoringState()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        releaseMonitoringState()
        super.onDestroy()
    }

    private fun stopMonitoring() {
        if (stopping) return
        stopping = true
        AccessibilityAutomationBridge.cancel(this)
        AccessibilityMonitor.clearStopRequest(this)
        AccessibilityMonitor.recordWindow(this, robloxForeground = false)
        releaseMonitoringState()
        disableSelf()
    }

    private fun releaseMonitoringState() {
        heartbeatHandler.removeCallbacks(heartbeat)
        val servicePreferences = preferences ?: return
        if (stopListenerRegistered) {
            servicePreferences.unregisterOnSharedPreferenceChangeListener(stopListener)
            stopListenerRegistered = false
        }
        if (automationListenerRegistered) {
            servicePreferences.unregisterOnSharedPreferenceChangeListener(automationListener)
            automationListenerRegistered = false
        }
        preferences = null
        AccessibilityMonitor.recordWindow(this, robloxForeground = false)
        AccessibilityMonitor.recordServiceConnection(this, connected = false)
    }

    companion object {
        private const val ROBLOX_PACKAGE = "com.roblox.client"
        private const val INSPECTION_INTERVAL_MS = 500L
        private const val SERVICE_HEARTBEAT_INTERVAL_MS = 5_000L
        private const val MAX_NODES_TO_INSPECT = 250
        private val RECOGNIZED_CONTROL_LABELS = mapOf(
            "turn" to "Turn",
            "move" to "Move",
            "play" to "Play",
            "pause" to "Pause",
            "stop" to "Stop",
            "save" to "Save",
            "export" to "Export",
            "timeline" to "Timeline",
            "keep pose here" to "Keep pose here",
            "look at" to "Look at",
            "size" to "Size",
            "reset" to "Reset",
            "head" to "Head",
            "torso" to "Torso",
            "left arm" to "Left Arm",
            "right arm" to "Right Arm",
            "left leg" to "Left Leg",
            "right leg" to "Right Leg"
        )
    }
}
