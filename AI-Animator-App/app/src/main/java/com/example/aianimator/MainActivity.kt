package com.example.aianimator

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private var accessibilityStatus: TextView? = null
    private var controlsStatus: TextView? = null
    private var overlayStatus: TextView? = null
    private var providerStatus: TextView? = null
    private var historyList: LinearLayout? = null
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusRefresh = object : Runnable {
        override fun run() {
            refreshStatuses()
            statusHandler.postDelayed(this, STATUS_REFRESH_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(24))
            setBackgroundColor(0xFF111827.toInt())
        }
        root.addView(heading("AI Animator", 28f))
        root.addView(subtitle("Roblox Animate It! guided animation assistant"))
        root.addView(
            card(
                "Final setup checklist",
                "Configure OpenRouter, enable the overlay and accessibility helper, open Roblox, then enter Animate It!. Automatic editing is not claimed unless the app has verified a real control."
            )
        )

        providerStatus = statusText("AI provider: key not checked")
        root.addView(providerStatus)
        overlayStatus = statusText("Overlay: permission not checked")
        root.addView(overlayStatus)
        accessibilityStatus = statusText("Accessibility: checking…")
        root.addView(accessibilityStatus)
        controlsStatus = statusText("Animate It!: not verified")
        root.addView(controlsStatus)

        root.addView(heading("1. Configure OpenRouter", 20f))
        val keyField = EditText(this).apply {
            hint = "OpenRouter API key"
            setSingleLine(true)
            inputType = 129
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9CA3AF.toInt())
        }
        root.addView(keyField)
        val keyRow = row()
        keyRow.addView(actionButton("Save key securely") {
            val value = keyField.text.toString().trim()
            if (!value.startsWith("sk-or-") || value.length < 20) {
                Toast.makeText(this, "Enter a valid OpenRouter key beginning with sk-or-.", Toast.LENGTH_LONG).show()
            } else {
                KeyVault.save(this, value)
                keyField.text.clear()
                Toast.makeText(this, "Key saved encrypted on this phone.", Toast.LENGTH_LONG).show()
                refreshStatuses()
            }
        }, weighted())
        keyRow.addView(actionButton("Forget key") {
            KeyVault.clear(this)
            keyField.text.clear()
            Toast.makeText(this, "Saved key removed.", Toast.LENGTH_SHORT).show()
            refreshStatuses()
        }, weighted())
        root.addView(keyRow)

        root.addView(heading("2. App permissions", 20f))
        root.addView(actionButton("Set up accessibility helper") {
            AlertDialog.Builder(this)
                .setTitle("Enable the accessibility helper")
                .setMessage(
                    "Turn on AI Animator in Android Accessibility settings. The helper only observes Roblox window changes and whitelisted control labels. It does not tap, gesture, capture the screen, or read unrelated apps."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .show()
        })
        root.addView(actionButton("Stop accessibility helper") {
            if (AccessibilityMonitor.isServiceEnabled(this)) {
                AccessibilityMonitor.requestStop(this)
                accessibilityStatus?.text = "Accessibility: stopping…"
            } else {
                Toast.makeText(this, "Accessibility helper is already disabled.", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(actionButton("Allow display over other apps") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                Toast.makeText(this, "Overlay permission is enabled.", Toast.LENGTH_SHORT).show()
            }
            refreshStatuses()
        })

        root.addView(heading("3. Open Roblox and Animate It!", 20f))
        root.addView(card(
            "Manual by design",
            "Open Roblox, enter Animate It!, and leave the floating panel available. AI Animator prepares approved plans and guides each keyframe; the app does not claim to create or save a Roblox project automatically."
        ))
        root.addView(actionButton("Start floating AI control center") {
            if (KeyVault.load(this).isNullOrBlank()) {
                Toast.makeText(this, "Save an OpenRouter API key first.", Toast.LENGTH_LONG).show()
            } else if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Enable display-over-other-apps permission first.", Toast.LENGTH_LONG).show()
            } else {
                startForegroundService(Intent(this, OverlayService::class.java))
                moveTaskToBack(true)
            }
        })

        root.addView(heading("Animation history", 20f))
        historyList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(historyList)
        root.addView(actionButton("Clear animation history") {
            AlertDialog.Builder(this)
                .setTitle("Clear history")
                .setMessage("Delete all saved animation plans from this phone?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ ->
                    AnimationHistoryStore.clear(this)
                    refreshHistory()
                }
                .show()
        })

        setContentView(ScrollView(this).apply { addView(root) }, ViewGroup.LayoutParams(-1, -1))
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
        refreshHistory()
        statusHandler.removeCallbacks(statusRefresh)
        statusHandler.postDelayed(statusRefresh, STATUS_REFRESH_INTERVAL_MS)
    }

    override fun onPause() {
        statusHandler.removeCallbacks(statusRefresh)
        super.onPause()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        moveTaskToBack(true)
    }

    private fun refreshStatuses() {
        providerStatus?.text =
            if (KeyVault.load(this).isNullOrBlank()) {
                "AI provider: OpenRouter key missing"
            } else {
                "AI provider: OpenRouter key saved securely"
            }
        overlayStatus?.text =
            if (Settings.canDrawOverlays(this)) {
                "Overlay: permission enabled"
            } else {
                "Overlay: permission required"
            }

        val snapshot = AccessibilityMonitor.snapshot(this)
        accessibilityStatus?.text = when {
            !snapshot.serviceEnabled -> "Accessibility: Disabled"
            !snapshot.serviceConnected -> "Accessibility: Enabled, disconnected"
            snapshot.recentWindowObservation -> "Accessibility: Enabled and connected"
            else -> "Accessibility: Enabled, waiting for a window change"
        }
        controlsStatus?.text = when {
            !snapshot.serviceEnabled -> "Animate It!: Not verified"
            !snapshot.serviceConnected -> "Animate It!: Unknown"
            !snapshot.robloxForeground -> "Roblox: Not detected • Animate It!: Not verified"
            snapshot.interactiveNodeCount == 0 ->
                "Animate It!: Editor controls unavailable"
            snapshot.recognizedControls.isEmpty() ->
                "Animate It!: Unknown • ${snapshot.interactiveNodeCount} accessible controls found"
            else ->
                "Animate It!: Possible editor detected • ${snapshot.recognizedControls.joinToString()}"
        }
    }

    private fun refreshHistory() {
        val list = historyList ?: return
        list.removeAllViews()
        val entries = AnimationHistoryStore.load(this)
        if (entries.isEmpty()) {
            list.addView(card(
                "No saved plans",
                "Generated animation plans will appear here on this phone."
            ))
            return
        }
        entries.forEach { entry ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setBackgroundColor(0xFF1F2937.toInt())
            }
            item.addView(heading(entry.name, 16f))
            item.addView(subtitle(
                "${entry.plan.keyframes.size} keyframes • " +
                    "${formatNumber(entry.plan.durationSeconds)} seconds • ${entry.executionStatus}"
            ))
            item.addView(subtitle(AnimationHistoryStore.formatDate(entry.createdAtMillis)))
            item.addView(subtitle("Prompt: ${entry.prompt}", 12f))
            val row = row()
            row.addView(actionButton("Reopen") {
                if (KeyVault.load(this).isNullOrBlank()) {
                    Toast.makeText(this, "Save an OpenRouter API key before reopening.", Toast.LENGTH_LONG).show()
                } else if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "Enable display-over-other-apps permission first.", Toast.LENGTH_LONG).show()
                } else {
                    startForegroundService(
                        Intent(this, OverlayService::class.java)
                            .putExtra(OverlayService.EXTRA_HISTORY_ID, entry.id)
                    )
                    moveTaskToBack(true)
                }
            }, weighted())
            row.addView(actionButton("Rename") {
                val nameInput = EditText(this).apply {
                    setSingleLine(true)
                    setText(entry.name)
                    setSelection(text.length)
                }
                AlertDialog.Builder(this)
                    .setTitle("Rename animation")
                    .setView(nameInput)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save") { _, _ ->
                        if (AnimationHistoryStore.rename(this, entry.id, nameInput.text.toString())) {
                            refreshHistory()
                        } else {
                            Toast.makeText(this, "Enter a name before saving.", Toast.LENGTH_LONG).show()
                        }
                    }
                    .show()
            }, weighted())
            row.addView(actionButton("Delete") {
                AnimationHistoryStore.delete(this, entry.id)
                refreshHistory()
            }, weighted())
            item.addView(row)
            val spacer = TextView(this).apply { setPadding(0, dp(8), 0, dp(8)); text = "" }
            list.addView(item)
            list.addView(spacer)
        }
    }

    private fun heading(text: String, size: Float) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(0, dp(8), 0, dp(6))
    }

    private fun subtitle(text: String, size: Float = 13f) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(0xFFD1D5DB.toInt())
        setPadding(0, dp(2), 0, dp(4))
    }

    private fun statusText(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(0xFFE5E7EB.toInt())
        setPadding(dp(10), dp(7), dp(10), dp(7))
        setBackgroundColor(0xFF1F2937.toInt())
    }

    private fun card(title: String, message: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(12))
        setBackgroundColor(0xFF1F2937.toInt())
        addView(heading(title, 15f))
        addView(subtitle(message))
    }

    private fun actionButton(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        setOnClickListener { action() }
    }

    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun weighted() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun formatNumber(value: Double): String =
        String.format(java.util.Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')

    companion object {
        private const val STATUS_REFRESH_INTERVAL_MS = 2_000L
    }
}
