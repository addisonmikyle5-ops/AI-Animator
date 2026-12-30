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
                if (ScreenCaptureStateStore.snapshot(this@RobloxAccessibilityService).state in setOf(
                        ScreenCaptureService.STATE_WAITING_FOR_ROBLOX,
                        ScreenCaptureService.STATE_ACTIVE_RECOGNITION
                    )
                ) {
                    val root = findActiveRobloxRoot()
                    if (root != null) {
                        inspectRobloxControls(root)
                    } else {
                        AccessibilityMonitor.recordWindow(
                            this@RobloxAccessibilityService,
                            robloxForeground = false
                        )
                    }
                }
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
            val root = findActiveRobloxRoot()
            if (root != null) {
                inspectRobloxControls(root)
                AccessibilityAutomationBridge.pending(this)?.let(::executeAutomationCommand)
            } else {
                AccessibilityMonitor.recordWindow(this, robloxForeground = false)
            }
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

    private fun inspectRobloxControls(rootOverride: AccessibilityNodeInfo? = null) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastInspectionAt < INSPECTION_INTERVAL_MS) {
            AccessibilityMonitor.refreshRobloxForegroundObservation(this)
            return
        }
        lastInspectionAt = now

        val root = rootOverride ?: findRobloxRoot()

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
            }
            val label = node.contentDescription?.toString() ?: node.text?.toString()
            val normalizedLabel = label?.trim()?.lowercase(Locale.ROOT)
            if (normalizedLabel != null && !node.isPassword) {
                RECOGNIZED_CONTROL_LABELS[normalizedLabel]?.let(recognized::add)
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(nodes::addLast)
            }
        }
        return interactiveCount to recognized
    }

    private fun executeAutomationCommand(command: AccessibilityAutomationCommand) {
        val activeRoot = findActiveRobloxRoot()
        if (activeRoot == null) {
            AccessibilityAutomationBridge.finishFailed(
                this,
                command.id,
                "Stopped because Roblox is not detected in the foreground."
            )
            return
        }
        inspectRobloxControls(activeRoot)
        if (!AccessibilityMonitor.isRobloxForegroundFresh(this)) {
            AccessibilityAutomationBridge.finishFailed(
                this,
                command.id,
                "Roblox foreground state could not be freshly confirmed."
            )
            return
        }
        val root = findActiveRobloxRoot() ?: run {
            AccessibilityAutomationBridge.finishFailed(
                this,
                command.id,
                "The Roblox accessibility window is unavailable."
            )
            return
        }

        when (command.type) {
            AccessibilityAutomationCommandType.SELECT_LABEL -> {
                val node = findExactNode(root, command.label)
                if (node == null) {
                    AccessibilityAutomationBridge.finishFailed(
                        this,
                        command.id,
                        "The '${command.label}' control is missing or ambiguous. Perform this step manually."
                    )
                    return
                }
                if (isNodeSelected(node)) {
                    AccessibilityAutomationBridge.finishVerified(
                        this,
                        command.id
                    )
                    return
                }
                if (!node.isEnabled || !node.isVisibleToUser) {
                    AccessibilityAutomationBridge.finishFailed(
                        this,
                        command.id,
                        "The '${command.label}' node is disabled or not visible."
                    )
                    return
                }
                AccessibilityAutomationBridge.markDispatched(this, command.id)
                val accepted = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (accepted) {
                    AccessibilityAutomationBridge.markAcknowledged(this, command.id)
                    AccessibilityAutomationBridge.markVerifying(
                        this,
                        command.id,
                        "Click sent to '${command.label}'; waiting for Android to expose selected/checked state."
                    )
                    heartbeatHandler.postDelayed(
                        { verifySelection(command, attempts = 0) },
                        VERIFY_ACTION_DELAY_MS
                    )
                } else {
                    AccessibilityAutomationBridge.finishFailed(
                        this,
                        command.id,
                        "The '${command.label}' control could not be activated."
                    )
                }
            }
            AccessibilityAutomationCommandType.SET_TIMELINE -> {
                val timeline = findTimelineNode(root)
                if (timeline == null) {
                    AccessibilityAutomationBridge.finishFailed(
                        this,
                        command.id,
                        "The timeline was not exposed as an adjustable accessibility control."
                    )
                    return
                }
                val range = timeline.rangeInfo
                if (range == null) {
                    AccessibilityAutomationBridge.finishFailed(
                        this,
                        command.id,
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
                if (!timeline.isEnabled || !timeline.isVisibleToUser) {
                    AccessibilityAutomationBridge.finishFailed(
                        this,
                        command.id,
                        "The timeline control is disabled or not visible."
                    )
                    return
                }
                AccessibilityAutomationBridge.markDispatched(this, command.id)
                val accepted = timeline.performAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                        arguments
                    )
                if (accepted) {
                    AccessibilityAutomationBridge.markAcknowledged(this, command.id)
                    AccessibilityAutomationBridge.markVerifying(
                        this,
                        command.id,
                        "Timeline position requested; checking the value reported by Android."
                    )
                    heartbeatHandler.postDelayed(
                        { verifyTimeline(command, target, range.min, range.max, attempts = 0) },
                        VERIFY_ACTION_DELAY_MS
                    )
                } else {
                    AccessibilityAutomationBridge.finishFailed(
                        this,
                        command.id,
                        "The timeline position could not be set through Android accessibility."
                    )
                }
            }
            AccessibilityAutomationCommandType.PREVIEW -> {
                val play = findExactNode(root, command.label.ifBlank { "Play" })
                if (play == null) {
                    AccessibilityAutomationBridge.finishFailed(
                        this,
                        command.id,
                        "The Play control was not exposed."
                    )
                } else {
                    if (!play.isEnabled || !play.isVisibleToUser) {
                        AccessibilityAutomationBridge.finishFailed(
                            this,
                            command.id,
                            "The Play control is disabled or not visible."
                        )
                        return
                    }
                    AccessibilityAutomationBridge.markDispatched(this, command.id)
                    val accepted = play.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (accepted) {
                        AccessibilityAutomationBridge.markAcknowledged(this, command.id)
                        AccessibilityAutomationBridge.markVerifying(
                            this,
                            command.id,
                            "Play was activated; checking whether the interface exposes a playing state."
                        )
                        heartbeatHandler.postDelayed(
                            { verifyPreview(command, attempts = 0) },
                            VERIFY_ACTION_DELAY_MS
                        )
                    } else {
                        AccessibilityAutomationBridge.finishFailed(
                            this,
                            command.id,
                            "The Play control could not be activated."
                        )
                    }
                }
            }
        }
    }

    private fun verifySelection(command: AccessibilityAutomationCommand, attempts: Int) {
        if (!isCurrentCommand(command.id)) return
        val node = findActiveRobloxRoot()?.let { findExactNode(it, command.label) }
        when (AccessibilityActionVerifier.verificationDecision(
            verified = node != null && isNodeSelected(node),
            attempts = attempts,
            maximumAttempts = MAX_VERIFICATION_ATTEMPTS
        )) {
            AccessibilityActionVerifier.Decision.VERIFIED ->
                AccessibilityAutomationBridge.finishVerified(this, command.id)
            AccessibilityActionVerifier.Decision.TIMED_OUT ->
                AccessibilityAutomationBridge.finishUnverified(
                    this,
                    command.id,
                    "The '${command.label}' click was dispatched, but selection state is not exposed. Stopped before the next action.",
                    timedOut = true
                )
            AccessibilityActionVerifier.Decision.RETRY ->
                heartbeatHandler.postDelayed(
                    { verifySelection(command, attempts + 1) },
                    VERIFY_ACTION_DELAY_MS
                )
        }
    }

    private fun verifyTimeline(
        command: AccessibilityAutomationCommand,
        target: Float,
        minimum: Float,
        maximum: Float,
        attempts: Int
    ) {
        if (!isCurrentCommand(command.id)) return
        val current = findActiveRobloxRoot()?.let(::findTimelineNode)?.rangeInfo?.current
        val verified = current != null &&
            AccessibilityActionVerifier.isNearTimelineValue(
                current = current,
                target = target,
                minimum = minimum,
                maximum = maximum
            )
        when (AccessibilityActionVerifier.verificationDecision(
            verified,
            attempts,
            MAX_VERIFICATION_ATTEMPTS
        )) {
            AccessibilityActionVerifier.Decision.VERIFIED ->
                AccessibilityAutomationBridge.finishVerified(this, command.id)
            AccessibilityActionVerifier.Decision.TIMED_OUT ->
                AccessibilityAutomationBridge.finishUnverified(
                    this,
                    command.id,
                    "Timeline position was requested, but Android did not report the expected value. Stopped before selecting or editing.",
                    timedOut = true
                )
            AccessibilityActionVerifier.Decision.RETRY ->
                heartbeatHandler.postDelayed(
                    { verifyTimeline(command, target, minimum, maximum, attempts + 1) },
                    VERIFY_ACTION_DELAY_MS
                )
        }
    }

    private fun verifyPreview(command: AccessibilityAutomationCommand, attempts: Int) {
        if (!isCurrentCommand(command.id)) return
        val root = findActiveRobloxRoot()
        val playing = root?.let { findExactNode(it, "Pause") != null } == true
        when (AccessibilityActionVerifier.verificationDecision(
            AccessibilityActionVerifier.isPreviewPlaying(playing),
            attempts,
            MAX_VERIFICATION_ATTEMPTS
        )) {
            AccessibilityActionVerifier.Decision.VERIFIED ->
                AccessibilityAutomationBridge.finishVerified(this, command.id)
            AccessibilityActionVerifier.Decision.TIMED_OUT ->
                AccessibilityAutomationBridge.finishUnverified(
                    this,
                    command.id,
                    "Play was dispatched, but a playing state was not exposed. Check playback manually.",
                    timedOut = true
                )
            AccessibilityActionVerifier.Decision.RETRY ->
                heartbeatHandler.postDelayed(
                    { verifyPreview(command, attempts + 1) },
                    VERIFY_ACTION_DELAY_MS
                )
        }
    }

    private fun isNodeSelected(node: AccessibilityNodeInfo): Boolean {
        if (AccessibilityActionVerifier.isSelected(node.isSelected, node.isChecked)) return true
        return android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
            node.stateDescription?.toString()?.contains("selected", ignoreCase = true) == true
    }

    private fun isCurrentCommand(commandId: String): Boolean {
        if (!AccessibilityAutomationBridge.isActive(this, commandId)) return false
        if (!AccessibilityMonitor.isRobloxForegroundFresh(this)) {
            AccessibilityAutomationBridge.finishFailed(
                this,
                commandId,
                "Roblox stopped being the foreground app during verification."
            )
            return false
        }
        return true
    }

    private fun findRobloxRoot(): AccessibilityNodeInfo? =
        windows.asSequence()
            .mapNotNull { it.root }
            .firstOrNull { it.packageName?.toString() == ROBLOX_PACKAGE }
            ?: rootInActiveWindow?.takeIf { it.packageName?.toString() == ROBLOX_PACKAGE }

    private fun findActiveRobloxRoot(): AccessibilityNodeInfo? =
        windows.asSequence()
            .filter { it.isActive }
            .mapNotNull { it.root }
            .firstOrNull { it.packageName?.toString() == ROBLOX_PACKAGE }
            ?: rootInActiveWindow?.takeIf { it.packageName?.toString() == ROBLOX_PACKAGE }

    private fun findExactNode(
        root: AccessibilityNodeInfo,
        label: String
    ): AccessibilityNodeInfo? {
        val target = label.trim().lowercase(Locale.ROOT)
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        val matches = mutableListOf<AccessibilityNodeInfo>()
        nodes.add(root)
        var visited = 0
        while (nodes.isNotEmpty() && visited < MAX_NODES_TO_INSPECT && matches.size < 2) {
            val node = nodes.removeFirst()
            visited++
            val nodeLabel = (node.contentDescription?.toString() ?: node.text?.toString())
                ?.trim()?.lowercase(Locale.ROOT)
            if (nodeLabel == target && node.isClickable && node.isVisibleToUser) matches += node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(nodes::addLast)
            }
        }
        return matches.singleOrNull().takeIf {
            AccessibilityActionVerifier.isUnambiguousCandidateCount(matches.size)
        }
    }

    private fun findTimelineNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        nodes.add(root)
        var visited = 0
        val adjustableCandidates = mutableListOf<AccessibilityNodeInfo>()
        val labeledCandidates = mutableListOf<AccessibilityNodeInfo>()
        while (nodes.isNotEmpty() && visited < MAX_NODES_TO_INSPECT) {
            val node = nodes.removeFirst()
            visited++
            val label = (node.contentDescription?.toString() ?: node.text?.toString())
                ?.trim()?.lowercase(Locale.ROOT)
            if (node.rangeInfo != null && label?.contains("timeline") == true) {
                adjustableCandidates += node
            }
            if (label?.contains("timeline") == true) labeledCandidates += node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(nodes::addLast)
            }
        }
        val candidates = if (adjustableCandidates.isNotEmpty()) {
            adjustableCandidates
        } else {
            labeledCandidates
        }
        return candidates.singleOrNull().takeIf {
            AccessibilityActionVerifier.isUnambiguousCandidateCount(candidates.size)
        }
    }

    override fun onInterrupt() {
        heartbeatHandler.removeCallbacks(heartbeat)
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
        private const val SERVICE_HEARTBEAT_INTERVAL_MS = 2_000L
        private const val VERIFY_ACTION_DELAY_MS = 200L
        private const val MAX_VERIFICATION_ATTEMPTS = 5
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
            "playhead" to "Playhead",
            "keyframe" to "Keyframe",
            "x" to "X",
            "x axis" to "X Axis",
            "y" to "Y",
            "y axis" to "Y Axis",
            "z" to "Z",
            "z axis" to "Z Axis",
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
