package com.example.aianimator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.res.Configuration
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

class OverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executionManager = AnimationExecutionManager()
    private val connectionLock = Any()

    private var panel: LinearLayout? = null
    private var content: ScrollView? = null
    private var promptInput: EditText? = null
    private var generateButton: Button? = null
    private var startButton: Button? = null
    private var approvalRow: LinearLayout? = null
    private var sessionRow: LinearLayout? = null
    private var navigationRow: LinearLayout? = null
    private var previousStepButton: Button? = null
    private var nextStepButton: Button? = null
    private var resetButton: Button? = null
    private var completeButton: Button? = null
    private var restartButton: Button? = null
    private var previewButton: Button? = null
    private var previewText: TextView? = null
    private var sessionText: TextView? = null
    private var instructionText: TextView? = null
    private var progressText: TextView? = null
    private var accessibilityStatus: TextView? = null
    private var robloxStatus: TextView? = null
    private var animateItStatus: TextView? = null
    private var controlsStatus: TextView? = null
    private var screenRecognitionStatus: TextView? = null
    private var minimized = false
    private var lastRobloxDetected = false
    private var activeGenerationId: Long? = null
    private var activeConnection: HttpURLConnection? = null
    private var generationCancelled = false
    private var generationFuture: Future<*>? = null
    private var historyId: String? = null
    private var originalPrompt: String = ""
    private var activeAutomationCommandId: String? = null
    private var automationStepIndex = 0
    private var automationSteps: List<VerifiedAutomationStep> = emptyList()

    private val statusRefresh = object : Runnable {
        override fun run() {
            if (panel != null) {
                refreshConnectionStatuses()
                mainHandler.postDelayed(this, STATUS_REFRESH_INTERVAL_MS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val channel = "animator_running"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "AI Animator", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channel)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }.setContentTitle("AI Animator running")
            .setContentText("Floating animation guide is active.")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(NOTIFICATION_ID, notification)
        showPanel()
        refreshConnectionStatuses()
        mainHandler.postDelayed(statusRefresh, STATUS_REFRESH_INTERVAL_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_HISTORY_ID)?.let(::loadHistoryEntry)
        return START_NOT_STICKY
    }

    private fun showPanel() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(4), dp(7), dp(6))
            setBackgroundColor(0xF01B2432.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "AI Animator  •  drag here"
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(3), dp(4), dp(3), dp(4))
        }
        lateinit var minimizeButton: Button
        minimizeButton = makeButton("–") {
                minimized = !minimized
                content?.visibility = if (minimized) View.GONE else View.VISIBLE
                minimizeButton.text = if (minimized) "+" else "–"
            }
        val closeButton = makeButton("×") { closeOverlay() }
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(minimizeButton)
        header.addView(closeButton)
        root.addView(header)

        title.setOnTouchListener(DragListener())

        content = ScrollView(this).apply {
            isFillViewport = true
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        accessibilityStatus = statusLine("Accessibility: checking…").also(body::addView)
        robloxStatus = statusLine("Roblox: checking…").also(body::addView)
        animateItStatus = statusLine("Animate It!: not verified").also(body::addView)
        controlsStatus = statusLine("Accessible controls: none detected").also(body::addView)
        screenRecognitionStatus = statusLine("Screen recognition: off").also(body::addView)
        body.addView(makeButton("Screen recognition: consent / stop") {
            val state = ScreenCaptureStateStore.snapshot(this).state
            if (state in setOf(
                    ScreenCaptureService.STATE_WAITING_FOR_ROBLOX,
                    ScreenCaptureService.STATE_ACTIVE_RECOGNITION,
                    "stale"
                )
            ) {
                startService(
                    Intent(this, ScreenCaptureService::class.java)
                        .setAction(ScreenCaptureService.ACTION_STOP)
                )
            } else {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(MainActivity.EXTRA_START_SCREEN_CAPTURE, true)
                )
            }
        }, matchWrap())

        body.addView(label("Animation prompt"))
        promptInput = EditText(this).apply {
            hint = "Describe what the character should do…"
            minLines = 2
            maxLines = 4
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFB8C1CF.toInt())
        }
        body.addView(promptInput, matchWrap())

        val primaryRow = horizontalRow()
        generateButton = makeButton("Generate Animation") { generatePlan() }
        startButton = makeButton("Start") { requestSessionApproval() }
        primaryRow.addView(generateButton, weightedButton())
        primaryRow.addView(startButton, weightedButton())
        body.addView(primaryRow)

        sessionText = label("Session: IDLE")
        body.addView(sessionText)
        progressText = label("No guided session is active.")
        body.addView(progressText)
        instructionText = label(
            "Generate a plan to see manual instructions. The app does not click or edit Roblox."
        )
        body.addView(instructionText)

        approvalRow = horizontalRow().apply { visibility = View.GONE }
        approvalRow?.addView(makeButton("Approve & Start") { approveSession() }, weightedButton())
        approvalRow?.addView(makeButton("Cancel") { cancelApproval() }, weightedButton())
        body.addView(approvalRow)

        navigationRow = horizontalRow().apply { visibility = View.GONE }
        previousStepButton = makeButton("Previous Step") { showPreviousStep() }
        nextStepButton = makeButton("Next Step") { showNextStep() }
        navigationRow?.addView(previousStepButton, weightedButton())
        navigationRow?.addView(nextStepButton, weightedButton())
        body.addView(navigationRow)

        sessionRow = horizontalRow().apply { visibility = View.GONE }
        sessionRow?.addView(makeButton("Pause") { pauseSession() }, weightedButton())
        sessionRow?.addView(makeButton("Resume") { resumeSession() }, weightedButton())
        sessionRow?.addView(makeButton("Stop") { stopSession() }, weightedButton())
        resetButton = makeButton("Reset") { resetSession() }.apply { visibility = View.GONE }
        sessionRow?.addView(resetButton, weightedButton())
        completeButton = makeButton("Finish steps") { completeSession() }.apply { visibility = View.GONE }
        sessionRow?.addView(completeButton, weightedButton())
        restartButton = makeButton("Restart") { restartSession() }.apply { visibility = View.GONE }
        sessionRow?.addView(restartButton, weightedButton())
        previewButton = makeButton("Preview") { previewAnimation() }.apply { visibility = View.GONE }
        sessionRow?.addView(previewButton, weightedButton())
        body.addView(sessionRow)

        body.addView(label("Animation plan preview"))
        previewText = TextView(this).apply {
            text = "Your validated summary, duration, body parts, and keyframes will appear here."
            textSize = 13f
            setTextColor(0xFFE5E7EB.toInt())
            setPadding(dp(5), dp(8), dp(5), dp(8))
        }
        body.addView(ScrollView(this).apply {
            addView(previewText)
        }, LinearLayout.LayoutParams(-1, dp(90)))

        body.addView(label(
            "Approved node taps are conditional. 3D rotation and movement remain manual."
        ))
        content?.addView(body)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        panel = root

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            overlayWidth(),
            overlayHeight(),
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
            y = dp(70)
        }
        windowManager.addView(root, params)
        renderExecutionState()
    }

    private fun generatePlan() {
        val prompt = promptInput?.text?.toString()?.trim().orEmpty()
        AnimationPromptValidator.validate(prompt)?.let {
            showErrorMessage(it)
            return
        }
        originalPrompt = prompt
        val requestId = executionManager.beginGeneration()
        if (requestId == null) {
            showErrorMessage("Stop or finish the current guided session before generating another plan.")
            return
        }
        synchronized(connectionLock) {
            activeGenerationId = requestId
            generationCancelled = false
        }
        renderExecutionState()

        generationFuture = worker.submit {
            try {
                val response = callOpenRouter(prompt, requestId)
                val plan = AnimationPlanParser.parse(response)
                mainHandler.post {
                    if (executionManager.generationSucceeded(requestId, plan)) {
                        generationFuture = null
                        clearActiveGeneration(requestId)
                        historyId = AnimationHistoryStore.save(this, prompt, plan, "Ready")
                        renderExecutionState()
                    }
                }
            } catch (error: InvalidAnimationPlanException) {
                finishGenerationWithError(requestId, error.message ?: "The AI returned an invalid animation plan.")
            } catch (error: IOException) {
                finishGenerationWithError(
                    requestId,
                    "Network error contacting OpenRouter: ${error.message ?: "check your connection and try again."}"
                )
            } catch (error: JSONException) {
                finishGenerationWithError(requestId, "OpenRouter returned an unreadable response. Please try again.")
            } catch (error: IllegalStateException) {
                finishGenerationWithError(requestId, error.message ?: "Could not generate an animation plan.")
            } catch (error: RuntimeException) {
                finishGenerationWithError(requestId, "Could not generate an animation plan: ${error.message ?: "unexpected error."}")
            }
        }
    }

    private fun finishGenerationWithError(requestId: Long, message: String) {
        mainHandler.post {
            if (executionManager.generationFailed(requestId, message)) {
                generationFuture = null
                clearActiveGeneration(requestId)
                renderExecutionState()
            }
        }
    }

    private fun callOpenRouter(userText: String, requestId: Long): String {
        val apiKey = KeyVault.load(this)
            ?: throw IllegalStateException("No saved API key. Reopen the app and save your OpenRouter key.")
        val connection = URL(OPENROUTER_ENDPOINT).openConnection() as HttpURLConnection
        synchronized(connectionLock) {
            if (activeGenerationId != requestId || generationCancelled) {
                connection.disconnect()
                throw IOException("The generation request was cancelled.")
            }
            activeConnection = connection
        }
        connection.apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-Title", "AI Animator")
        }
        return try {
            val instructions =
                "Create a practical animation plan for the Roblox game Animate It! " +
                    "Return ONLY one valid JSON object, with no markdown or extra text, using exactly these fields: " +
                    "summary (string), duration_seconds (positive number), keyframes (array of 2 to 8 objects). " +
                    "Each keyframe must have time_seconds (number), part (exactly Head, Torso, Left Arm, Right Arm, Left Leg, or Right Leg), " +
                    "tool (exactly Turn or Move), axis (exactly X, Y, or Z), amount (number), and note (short beginner-friendly string). " +
                    "Put keyframes in strictly increasing time_seconds order, from zero through duration_seconds. " +
                    "Describe body-part adjustments, not screen coordinates. Do not invent interface controls or claim to operate Roblox. " +
                    "Do not create sexual, hateful, graphic-violence, or self-harm content. If the request is unsafe or cannot be represented, " +
                    "return the required JSON with a brief safe summary and simple, neutral keyframes."
            val body = JSONObject()
                .put("model", "openrouter/free")
                .put("temperature", 0.25)
                .put(
                    "messages",
                    JSONArray()
                        .put(JSONObject().put("role", "system").put("content", instructions))
                        .put(JSONObject().put("role", "user").put("content", userText))
                )
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                throw IllegalStateException(
                    "OpenRouter returned HTTP $statusCode. Check your API key, account limits, and network connection."
                )
            }
            val responseText = connection.inputStream.bufferedReader().use { it.readText() }
            val response = JSONObject(responseText)
            response.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?.optString("content")?.takeIf { it.isNotBlank() }
                ?: throw InvalidAnimationPlanException("OpenRouter returned no animation plan. Please try again.")
        } catch (error: java.net.SocketTimeoutException) {
            throw IOException("The request timed out. Check your connection and try again.", error)
        } finally {
            synchronized(connectionLock) {
                if (activeConnection === connection) activeConnection = null
            }
            connection.disconnect()
        }
    }

    private fun requestSessionApproval() {
        if (!executionManager.requestApproval()) return
        renderExecutionState()
    }

    private fun approveSession() {
        if (!executionManager.approve()) return
        historyId?.let { AnimationHistoryStore.updateStatus(this, it, "Guided session running") }
        renderExecutionState()
        startVerifiedAutomationForKeyframe()
    }

    private fun cancelApproval() {
        if (!executionManager.cancelApproval()) return
        renderExecutionState()
    }

    private fun pauseSession() {
        if (!executionManager.pause()) return
        cancelVerifiedAutomation()
        historyId?.let { AnimationHistoryStore.updateStatus(this, it, "Paused") }
        renderExecutionState()
    }

    private fun resumeSession() {
        if (!executionManager.resume()) return
        historyId?.let { AnimationHistoryStore.updateStatus(this, it, "Guided session running") }
        renderExecutionState()
        startVerifiedAutomationForKeyframe()
    }

    private fun showPreviousStep() {
        if (executionManager.previousStep()) {
            cancelVerifiedAutomation()
            renderExecutionState()
            startVerifiedAutomationForKeyframe()
        }
    }

    private fun showNextStep() {
        if (executionManager.nextStep()) {
            cancelVerifiedAutomation()
            renderExecutionState()
            startVerifiedAutomationForKeyframe()
        }
    }

    private fun completeSession() {
        if (!executionManager.complete()) return
        historyId?.let {
            AnimationHistoryStore.updateStatus(this, it, "Guided steps finished; Roblox edits unverified")
        }
        renderExecutionState()
    }

    private fun restartSession() {
        if (!executionManager.restart()) return
        historyId?.let { AnimationHistoryStore.updateStatus(this, it, "Guided session restarted") }
        renderExecutionState()
        startVerifiedAutomationForKeyframe()
    }

    private fun stopSession() {
        cancelActiveGeneration()
        cancelVerifiedAutomation()
        executionManager.stop()
        historyId?.let { AnimationHistoryStore.updateStatus(this, it, "Stopped") }
        renderExecutionState()
    }

    private fun resetSession() {
        cancelActiveGeneration()
        cancelVerifiedAutomation()
        executionManager.reset()
        historyId = null
        originalPrompt = ""
        renderExecutionState()
    }

    private fun loadHistoryEntry(id: String) {
        val entry = AnimationHistoryStore.load(this).firstOrNull { it.id == id } ?: return
        val requestId = executionManager.beginGeneration() ?: return
        if (executionManager.generationSucceeded(requestId, entry.plan)) {
            historyId = entry.id
            originalPrompt = entry.prompt
            promptInput?.setText(entry.prompt)
            renderExecutionState()
        }
    }

    private fun refreshConnectionStatuses() {
        val snapshot = AccessibilityMonitor.snapshot(this)
        accessibilityStatus?.text = when {
            !snapshot.serviceEnabled -> "Accessibility: Disabled"
            snapshot.serviceConnected -> "Accessibility: Enabled and connected"
            else -> "Accessibility: Enabled, disconnected"
        }
        robloxStatus?.text = if (snapshot.robloxForeground) {
            "Roblox: Detected in foreground"
        } else {
            "Roblox: Not detected"
        }
        val recognized = snapshot.recognizedControls
        animateItStatus?.text = when {
            !snapshot.robloxForeground -> "Animate It!: Not verified"
            snapshot.interactiveNodeCount == 0 -> "Animate It!: Editor controls unavailable"
            recognized.isEmpty() -> "Animate It!: Unknown (Roblox controls found; no editor labels recognized)"
            else -> "Animate It!: Possible editor detected (${recognized.joinToString()})"
        }
        controlsStatus?.text = if (!snapshot.robloxForeground) {
            "Accessible controls: only inspected while Roblox is foreground"
        } else {
            "Accessible controls found: ${snapshot.interactiveNodeCount}" +
                if (recognized.isEmpty()) "" else " • ${recognized.joinToString()}"
        }
        val screen = ScreenCaptureStateStore.snapshot(this)
        screenRecognitionStatus?.text =
            "Screen recognition: ${screen.state.replace('_', ' ')} • ${screen.message}" +
                screen.recognizedControls.takeIf { it.isNotEmpty() }?.let { controls ->
                    "\nOCR candidates (not verified controls): " +
                        controls.joinToString("; ") { it.toDisplaySummary() }
                }.orEmpty()

        if (lastRobloxDetected && !snapshot.robloxForeground &&
            executionManager.snapshot().state == AnimationExecutionState.RUNNING
        ) {
            executionManager.pause()
            instructionText?.text = "Roblox is no longer detected. The guided session is paused; check the app and resume manually."
            renderExecutionState()
        }
        lastRobloxDetected = snapshot.robloxForeground
    }

    private fun renderExecutionState() {
        val current = executionManager.snapshot()
        sessionText?.text = "Session: ${current.state.name.replace('_', ' ')}"
        previewText?.text = current.plan?.let(AnimationPlanFormatter::format)
            ?: when (current.state) {
                AnimationExecutionState.GENERATING -> "Contacting OpenRouter and validating its animation plan…"
                AnimationExecutionState.ERROR -> current.error ?: "The plan could not be generated."
                AnimationExecutionState.STOPPED -> "Session stopped. You can generate another plan or reset."
                else -> "Your validated summary, duration, body parts, and keyframes will appear here."
            }

        val frame = current.plan?.keyframes?.getOrNull(current.keyframeIndex)
        if (frame != null && current.state in setOf(
                AnimationExecutionState.RUNNING,
                AnimationExecutionState.PAUSED
            )
        ) {
            instructionText?.text = buildString {
                append("MANUAL ACTION — select ${frame.part} in Animate It!, choose ${frame.tool}, ")
                append("then adjust axis ${frame.axis} by ${formatNumber(frame.amount)} at ")
                append("${formatNumber(frame.timeSeconds)} seconds. ")
                append(frame.note)
            }
            progressText?.text =
                "Step ${current.keyframeIndex + 1} of ${current.plan.keyframes.size} • " +
                    "${formatNumber(frame.timeSeconds)}s"
        } else {
            progressText?.text = when (current.state) {
                AnimationExecutionState.READY ->
                    "Plan ready: ${current.plan?.keyframes?.size ?: 0} keyframes. Tap Start, then approve."
                AnimationExecutionState.WAITING_FOR_APPROVAL ->
                    "Review the plan. Approve to begin a manual guided session, or cancel."
                AnimationExecutionState.GENERATING -> "Generating and validating the plan…"
                AnimationExecutionState.ERROR -> current.error ?: "An error occurred."
                AnimationExecutionState.STOPPED -> "No work is running. Nothing was edited in Roblox."
                AnimationExecutionState.COMPLETED -> "Guided steps finished. This does not confirm that 3D edits or keyframes were made. Preview and save through Animate It!."
                AnimationExecutionState.IDLE -> "No guided session is active."
                else -> "No keyframe is selected."
            }
            if (current.state != AnimationExecutionState.RUNNING &&
                current.state != AnimationExecutionState.PAUSED
            ) {
                instructionText?.text = when (current.state) {
                    AnimationExecutionState.WAITING_FOR_APPROVAL ->
                        "Approval is required before the guided session starts. The user performs every edit manually."
                    AnimationExecutionState.ERROR -> current.error ?: "Could not generate a plan."
                    AnimationExecutionState.COMPLETED ->
                        "Guided instructions are complete. Press Animate It!'s Play control to preview and use its Save or Export controls manually."
                    else -> "Generate a plan to see manual instructions. The app does not click or edit Roblox."
                }
            }
        }

        generateButton?.isEnabled = current.state in setOf(
            AnimationExecutionState.IDLE,
            AnimationExecutionState.READY,
            AnimationExecutionState.WAITING_FOR_APPROVAL,
            AnimationExecutionState.STOPPED,
            AnimationExecutionState.ERROR,
            AnimationExecutionState.COMPLETED
        )
        startButton?.isEnabled = current.state == AnimationExecutionState.READY
        approvalRow?.visibility =
            if (current.state == AnimationExecutionState.WAITING_FOR_APPROVAL) View.VISIBLE else View.GONE
        navigationRow?.visibility =
            if (current.state == AnimationExecutionState.RUNNING) View.VISIBLE else View.GONE
        previousStepButton?.isEnabled =
            current.state == AnimationExecutionState.RUNNING && current.keyframeIndex > 0
        nextStepButton?.isEnabled =
            current.state == AnimationExecutionState.RUNNING &&
                current.plan != null && current.keyframeIndex < current.plan.keyframes.lastIndex
        sessionRow?.visibility = if (current.state in setOf(
                AnimationExecutionState.GENERATING,
                AnimationExecutionState.READY,
                AnimationExecutionState.WAITING_FOR_APPROVAL,
                AnimationExecutionState.RUNNING,
                AnimationExecutionState.PAUSED,
                AnimationExecutionState.STOPPED,
                AnimationExecutionState.COMPLETED,
                AnimationExecutionState.ERROR
            )
        ) View.VISIBLE else View.GONE
        sessionRow?.getChildAt(0)?.visibility =
            if (current.state == AnimationExecutionState.RUNNING) View.VISIBLE else View.GONE
        sessionRow?.getChildAt(1)?.visibility =
            if (current.state == AnimationExecutionState.PAUSED) View.VISIBLE else View.GONE
        sessionRow?.getChildAt(2)?.visibility =
            if (current.state !in setOf(
                    AnimationExecutionState.IDLE,
                    AnimationExecutionState.STOPPED,
                    AnimationExecutionState.COMPLETED,
                    AnimationExecutionState.ERROR
                )
            ) View.VISIBLE else View.GONE
        resetButton?.visibility =
            if (current.state in setOf(
                    AnimationExecutionState.STOPPED,
                    AnimationExecutionState.ERROR,
                    AnimationExecutionState.COMPLETED
                )
            ) {
                View.VISIBLE
            } else {
                View.GONE
            }
        completeButton?.visibility =
            if (current.state == AnimationExecutionState.RUNNING &&
                current.plan != null && current.keyframeIndex == current.plan.keyframes.lastIndex
            ) View.VISIBLE else View.GONE
        restartButton?.visibility =
            if (current.state in setOf(
                    AnimationExecutionState.STOPPED,
                    AnimationExecutionState.COMPLETED,
                    AnimationExecutionState.PAUSED
                )
            ) View.VISIBLE else View.GONE
        previewButton?.visibility =
            if (current.state in setOf(
                    AnimationExecutionState.RUNNING,
                    AnimationExecutionState.PAUSED,
                    AnimationExecutionState.COMPLETED
                )
            ) View.VISIBLE else View.GONE
    }

    private fun startVerifiedAutomationForKeyframe() {
        val snapshot = executionManager.snapshot()
        val plan = snapshot.plan ?: return
        if (snapshot.state != AnimationExecutionState.RUNNING) return
        val accessibility = AccessibilityMonitor.snapshot(this)
        if (!accessibility.serviceEnabled) {
            instructionText?.text =
                "Automatic controls are unavailable: enable the AI Animator accessibility helper, then approve the session again."
            return
        }
        if (!accessibility.serviceConnected) {
            instructionText?.text =
                "Automatic controls are unavailable: the accessibility helper is disconnected. Use the manual instructions below."
            return
        }
        if (!accessibility.robloxForeground) {
            instructionText?.text =
                "Automatic controls are paused because Roblox is not detected in the foreground. Open Roblox and Animate It!, then use Resume."
            executionManager.pause()
            renderExecutionState()
            return
        }

        automationSteps = VerifiedAutomationStepPlanner.build(plan, snapshot.keyframeIndex)
        automationStepIndex = 0
        if (automationSteps.isEmpty()) {
            instructionText?.text =
                "No verified keyframe step is available. Use the manual instructions for this keyframe."
            return
        }
        submitNextVerifiedAutomationStep()
    }

    private fun submitNextVerifiedAutomationStep() {
        if (automationStepIndex >= automationSteps.size) {
            val snapshot = executionManager.snapshot()
            val frame = snapshot.plan?.keyframes?.getOrNull(snapshot.keyframeIndex)
            instructionText?.text = if (frame == null) {
                "Verified controls were processed. Check Animate It! visually."
            } else {
                "Verified controls were activated where exposed. MANUAL STEP: apply ${frame.tool} on ${frame.part}, axis ${frame.axis} = ${formatNumber(frame.amount)}, at ${formatNumber(frame.timeSeconds)} seconds. The app cannot verify the 3D keyframe yet."
            }
            return
        }
        val step = automationSteps[automationStepIndex]
        activeAutomationCommandId = AccessibilityAutomationBridge.submit(
            this,
            step.type,
            step.label,
            step.progressPercent
        )
        pollVerifiedAutomation(activeAutomationCommandId!!, 0)
    }

    private fun pollVerifiedAutomation(commandId: String, attempts: Int) {
        if (activeAutomationCommandId != commandId) return
        val status = AccessibilityAutomationBridge.status(this, commandId)
        when (status?.state) {
            "verified" -> {
                AccessibilityAutomationBridge.clearCommand(this, commandId)
                activeAutomationCommandId = null
                automationStepIndex++
                mainHandler.postDelayed({ submitNextVerifiedAutomationStep() }, 350)
            }
            "failed", "unverified", "timed_out", "cancelled" -> {
                AccessibilityAutomationBridge.clearCommand(this, commandId)
                activeAutomationCommandId = null
                val message = status.failureReason ?: "The action was not verified."
                executionManager.pause()
                instructionText?.text =
                    "Automation paused: $message Use the manual instructions, then Resume only when it is safe."
                renderExecutionState()
            }
            "requested", "dispatched", "acknowledged", "verifying" -> {
                instructionText?.text = automationStatusText(status)
                if (attempts >= 30) {
                    AccessibilityAutomationBridge.timeout(
                        this,
                        commandId,
                        "The accessibility action did not complete verification within six seconds."
                    )
                    activeAutomationCommandId = null
                    executionManager.pause()
                    instructionText?.text =
                        "Automatic control step timed out. Use the manual instructions and press Resume."
                    renderExecutionState()
                } else {
                    mainHandler.postDelayed(
                        { pollVerifiedAutomation(commandId, attempts + 1) },
                        200
                    )
                }
            }
            else -> {
                if (attempts >= 30) {
                    cancelVerifiedAutomation()
                    executionManager.pause()
                    instructionText?.text =
                        "The accessibility helper did not return a result. Use the manual instructions and press Resume."
                    renderExecutionState()
                } else {
                    mainHandler.postDelayed(
                        { pollVerifiedAutomation(commandId, attempts + 1) },
                        200
                    )
                }
            }
        }
    }

    private fun cancelVerifiedAutomation() {
        activeAutomationCommandId?.let {
            AccessibilityAutomationBridge.cancel(this)
        }
        activeAutomationCommandId = null
        automationSteps = emptyList()
        automationStepIndex = 0
    }

    private fun previewAnimation() {
        val accessibility = AccessibilityMonitor.snapshot(this)
        if (!accessibility.serviceEnabled || !accessibility.serviceConnected ||
            !accessibility.robloxForeground
        ) {
            instructionText?.text =
                "To preview, open Roblox/Animate It!, enable the accessibility helper, and press Play in Animate It! manually."
            return
        }
        activeAutomationCommandId = AccessibilityAutomationBridge.submit(
            this,
            AccessibilityAutomationCommandType.PREVIEW,
            "Play"
        )
        pollPreviewStatus(activeAutomationCommandId!!, 0)
    }

    private fun pollPreviewStatus(commandId: String, attempts: Int) {
        if (activeAutomationCommandId != commandId) return
        val status = AccessibilityAutomationBridge.status(this, commandId)
        when (status?.state) {
            "verified" -> {
                AccessibilityAutomationBridge.clearCommand(this, commandId)
                activeAutomationCommandId = null
                instructionText?.text =
                    "Preview action verified: ${status.expectedResult}"
            }
            "failed", "unverified", "timed_out", "cancelled" -> {
                AccessibilityAutomationBridge.clearCommand(this, commandId)
                activeAutomationCommandId = null
                instructionText?.text =
                    "Preview could not be verified: ${status.failureReason ?: "No verification result."} Press Play manually in Animate It!."
            }
            "requested", "dispatched", "acknowledged", "verifying" -> {
                instructionText?.text = automationStatusText(status)
                if (attempts >= 30) {
                    AccessibilityAutomationBridge.timeout(
                        this,
                        commandId,
                        "Play did not produce a verifiable playback state within six seconds."
                    )
                    activeAutomationCommandId = null
                    instructionText?.text =
                        "Preview timed out. Press Play manually in Animate It!"
                } else {
                    mainHandler.postDelayed(
                        { pollPreviewStatus(commandId, attempts + 1) },
                        200
                    )
                }
            }
            else -> {
                if (attempts >= 30) {
                    cancelVerifiedAutomation()
                    instructionText?.text =
                        "The preview control did not return a result. Press Play manually in Animate It!"
                } else {
                    mainHandler.postDelayed(
                        { pollPreviewStatus(commandId, attempts + 1) },
                        200
                    )
                }
            }
        }
    }

    private fun automationStatusText(status: AccessibilityAutomationStatus?): String {
        if (status == null) return "Waiting for accessibility action status…"
        val phase = when (status.state) {
            "requested" -> "requested"
            "dispatched" -> "dispatched to Android accessibility"
            "acknowledged" -> "acknowledged by Android; awaiting UI verification"
            else -> "verifying UI state"
        }
        val detail = status.detail?.let { " $it" }.orEmpty()
        return "Automation: $phase. Expected: ${status.expectedResult}.$detail"
    }

    private fun cancelActiveGeneration() {
        synchronized(connectionLock) {
            generationCancelled = true
            activeGenerationId = null
            activeConnection?.disconnect()
            activeConnection = null
        }
        generationFuture?.cancel(true)
        generationFuture = null
    }

    private fun clearActiveGeneration(requestId: Long) {
        synchronized(connectionLock) {
            if (activeGenerationId == requestId) {
                activeGenerationId = null
                generationCancelled = false
            }
        }
    }

    private fun showErrorMessage(message: String) {
        instructionText?.text = message
    }

    private fun closeOverlay() {
        stopSession()
        stopSelf()
    }

    private fun statusLine(value: String) = TextView(this).apply {
        text = value
        textSize = 12f
        setTextColor(0xFFD1D5DB.toInt())
        setPadding(dp(3), dp(1), dp(3), dp(1))
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        textSize = 13f
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(dp(3), dp(3), dp(3), dp(2))
    }

    private fun makeButton(value: String, action: () -> Unit) =
        Button(this).apply {
            text = value
            textSize = 11f
            minHeight = dp(34)
            minimumHeight = dp(34)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(3), 0, dp(3), 0)
            setOnClickListener { action() }
        }

    private fun horizontalRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun weightedButton() = LinearLayout.LayoutParams(0, -2, 1f)

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun overlayWidth(): Int =
        minOf((resources.displayMetrics.widthPixels * OVERLAY_WIDTH_FRACTION).toInt(), dp(MAX_OVERLAY_WIDTH_DP))

    private fun overlayHeight(): Int =
        minOf((resources.displayMetrics.heightPixels * OVERLAY_HEIGHT_FRACTION).toInt(), dp(MAX_OVERLAY_HEIGHT_DP))

    private fun formatNumber(value: Double): String =
        String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')

    private inner class DragListener : View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var touchX = 0f
        private var touchY = 0f

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val params = panel?.layoutParams as? WindowManager.LayoutParams ?: return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - touchX).toInt()
                    params.y = startY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(panel, params)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
            }
            return false
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(statusRefresh)
        cancelActiveGeneration()
        cancelVerifiedAutomation()
        executionManager.stop()
        panel?.takeIf { it.isAttachedToWindow }?.let(windowManager::removeView)
        panel = null
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val overlay = panel?.takeIf { it.isAttachedToWindow } ?: return
        val params = overlay.layoutParams as? WindowManager.LayoutParams ?: return
        params.width = overlayWidth()
        params.height = overlayHeight()
        windowManager.updateViewLayout(overlay, params)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_HISTORY_ID = "history_entry_id"
        private const val NOTIFICATION_ID = 7
        private const val OVERLAY_WIDTH_FRACTION = 0.58f
        private const val OVERLAY_HEIGHT_FRACTION = 0.5f
        private const val MAX_OVERLAY_WIDTH_DP = 320
        private const val MAX_OVERLAY_HEIGHT_DP = 380
        private const val STATUS_REFRESH_INTERVAL_MS = 1_000L
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val READ_TIMEOUT_MS = 40_000
        private const val OPENROUTER_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
    }
}
