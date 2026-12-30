package com.example.aianimator

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusRefresh = object : Runnable {
        override fun run() {
            refreshAccessibilityStatus()
            statusHandler.postDelayed(this, STATUS_REFRESH_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 24)
            setBackgroundColor(0xFF111827.toInt())
        }
        fun text(s: String, size: Float = 16f) = TextView(this).apply {
            text = s; textSize = size; setTextColor(0xFFFFFFFF.toInt())
        }
        root.addView(text("AI Animator", 28f))
        root.addView(text("Animation instructions for Roblox Animate It!"))
        val info = text("Describe a movement to get a step-by-step plan with body parts, timeline times, and Turn or Move actions. The app does not directly control Roblox.")
        info.setPadding(0, 18, 0, 18); root.addView(info)

        root.addView(text("Accessibility helper", 20f))
        root.addView(text("This setup step only checks whether Roblox is open and whether it exposes accessible controls. It does not edit animations or read content from other apps."))
        accessibilityStatus = text("Accessibility status: checking…").also { root.addView(it) }
        controlsStatus = text("Open Roblox to check for accessible controls.").also { root.addView(it) }
        Button(this).apply {
            text = "Set up accessibility helper"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Turn on the accessibility helper")
                    .setMessage("In Android Accessibility settings, find AI Animator and turn on its service. The helper checks Roblox window changes and exposed control labels only; it does not tap controls or edit animations.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Open settings") { _, _ ->
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    .show()
            }
        }.also { root.addView(it) }
        Button(this).apply {
            text = "Stop accessibility helper"
            setOnClickListener {
                if (AccessibilityMonitor.isServiceEnabled(this@MainActivity)) {
                    AccessibilityMonitor.requestStop(this@MainActivity)
                    accessibilityStatus?.text = "Stopping the accessibility helper…"
                } else {
                    Toast.makeText(this@MainActivity, "The accessibility helper is already off.", Toast.LENGTH_SHORT).show()
                }
            }
        }.also { root.addView(it) }

        root.addView(text("OpenRouter API key"))
        val keyField = EditText(this).apply {
            hint = "Enter key on this phone"; setSingleLine(true); inputType = 129
            setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xFF9CA3AF.toInt())
        }
        root.addView(keyField)
        Button(this).apply {
            text = "Save key securely"
            setOnClickListener {
                val value = keyField.text.toString().trim()
                if (!value.startsWith("sk-or-") || value.length < 20) {
                    Toast.makeText(this@MainActivity, "Check that this is an OpenRouter API key.", Toast.LENGTH_LONG).show()
                } else {
                    KeyVault.save(this@MainActivity, value); keyField.text.clear()
                    Toast.makeText(this@MainActivity, "Key saved encrypted on this phone.", Toast.LENGTH_LONG).show()
                }
            }
        }.also { root.addView(it) }
        Button(this).apply {
            text = "Forget saved key"
            setOnClickListener { KeyVault.clear(this@MainActivity); keyField.text.clear() }
        }.also { root.addView(it) }
        Button(this).apply {
            text = "Allow display over other apps"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else Toast.makeText(this@MainActivity, "Permission is enabled.", Toast.LENGTH_SHORT).show()
            }
        }.also { root.addView(it) }
        Button(this).apply {
            text = "Start floating menu"
            setOnClickListener {
                if (KeyVault.load(this@MainActivity).isNullOrBlank()) {
                    Toast.makeText(this@MainActivity, "Save the API key first.", Toast.LENGTH_LONG).show()
                } else if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Enable display-over-apps permission first.", Toast.LENGTH_LONG).show()
                } else startForegroundService(Intent(this@MainActivity, OverlayService::class.java))
            }
        }.also { root.addView(it) }
        setContentView(ScrollView(this).apply { addView(root) }, ViewGroup.LayoutParams(-1, -1))
    }

    override fun onResume() {
        super.onResume()
        statusRefresh.run()
    }

    override fun onPause() {
        statusHandler.removeCallbacks(statusRefresh)
        super.onPause()
    }

    private fun refreshAccessibilityStatus() {
        val snapshot = AccessibilityMonitor.snapshot(this)
        accessibilityStatus?.text = when {
            !snapshot.serviceEnabled -> "Accessibility helper: Disabled. Enable it in Android Settings to monitor Roblox."
            !snapshot.serviceConnected -> "Accessibility helper: Enabled, but disconnected. Reopen or re-enable it in Android Settings."
            !snapshot.recentWindowObservation -> "Accessibility helper: on. Waiting for an app-window change."
            snapshot.robloxForeground -> "Roblox was observed in the foreground. This does not confirm Animate It! is open."
            else -> "Roblox is not currently observed in the foreground."
        }
        controlsStatus?.text = when {
            !snapshot.serviceEnabled -> "No app controls are inspected until you enable the helper."
            !snapshot.recentWindowObservation -> "Open Roblox and enter Animate It! to check which controls Android exposes."
            !snapshot.robloxForeground -> "No Roblox controls are inspected while another app is in the foreground."
            snapshot.interactiveNodeCount == 0 ->
                "Roblox exposes no interactive accessibility nodes in the current window. Its 3D controls may not be accessible; nothing will be clicked."
            snapshot.recognizedControls.isEmpty() ->
                "Found ${snapshot.interactiveNodeCount} interactive accessibility nodes, but no known Animate It! control labels."
            else ->
                "Found ${snapshot.interactiveNodeCount} interactive nodes. Recognized labels: ${snapshot.recognizedControls.joinToString()}."
        }
    }

    companion object {
        private const val STATUS_REFRESH_INTERVAL_MS = 1_000L
    }
}
