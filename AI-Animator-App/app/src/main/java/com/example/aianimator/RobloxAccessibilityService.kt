package com.example.aianimator

import android.accessibilityservice.AccessibilityService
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

    override fun onInterrupt() {
        AccessibilityMonitor.recordWindow(this, robloxForeground = false)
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
