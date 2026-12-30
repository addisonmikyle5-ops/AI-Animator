package com.example.aianimator

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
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
        setContentView(root, ViewGroup.LayoutParams(-1, -1))
    }
}
