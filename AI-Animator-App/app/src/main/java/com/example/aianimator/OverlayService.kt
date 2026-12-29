package com.example.aianimator

import android.app.*
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var panel: LinearLayout? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler()

    override fun onCreate() {
        super.onCreate()
        val channel = "animator_running"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "AI Animator", NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
                      else Notification.Builder(this)
        startForeground(7, builder.setContentTitle("AI Animator running")
            .setContentText("Floating animation menu is active.")
            .setSmallIcon(android.R.drawable.ic_media_play).build())
        showPanel()
    }

    private fun showPanel() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(14, 10, 14, 10)
            setBackgroundColor(0xF01B2432.toInt())
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val heading = TextView(this).apply {
            text = "AI ANIMATOR  •  drag here"; textSize = 15f
            setTextColor(0xFFFFFFFF.toInt()); setPadding(5, 8, 5, 8)
        }
        val close = Button(this).apply { text = "×"; setOnClickListener { stopSelf() } }
        bar.addView(heading, LinearLayout.LayoutParams(0, -2, 1f)); bar.addView(close); root.addView(bar)

        val prompt = EditText(this).apply {
            hint = "Describe the animation you want..."
            minLines = 2; maxLines = 4
            setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xFFB8C1CF.toInt())
        }
        root.addView(prompt)
        val generate = Button(this).apply { text = "Generate with AI" }
        root.addView(generate)
        val output = TextView(this).apply {
            text = "Example: Sit down, check a phone, stand up, and wave."
            textSize = 13f; setTextColor(0xFFE5E7EB.toInt()); setPadding(5, 10, 5, 5)
        }
        root.addView(ScrollView(this).apply { addView(output) },
            LinearLayout.LayoutParams(-1, 210))

        generate.setOnClickListener {
            val request = prompt.text.toString().trim()
            if (request.isEmpty()) { output.text = "Type an animation first."; return@setOnClickListener }
            generate.isEnabled = false; output.text = "Generating animation plan..."
            worker.execute {
                val answer = callOpenRouter(request)
                main.post { if (panel != null) { output.text = answer; generate.isEnabled = true } }
            }
        }

        var x0 = 0; var y0 = 0; var rawX = 0f; var rawY = 0f
        bar.setOnTouchListener { _, e ->
            val lp = panel?.layoutParams as? WindowManager.LayoutParams
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x0 = lp?.x ?: 0; y0 = lp?.y ?: 0; rawX = e.rawX; rawY = e.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    lp?.let { it.x = x0 + (e.rawX - rawX).toInt(); it.y = y0 + (e.rawY - rawY).toInt(); wm.updateViewLayout(panel, it) }
                    true
                }
                else -> false
            }
        }
        panel = root
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.88f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 10; y = 90 }
        wm.addView(root, params)
    }

    private fun callOpenRouter(userText: String): String {
        val apiKey = KeyVault.load(this) ?: return "No saved API key. Reopen the app and save it."
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://openrouter.ai/api/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 40000; doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("X-Title", "AI Animator")
            }
            val instructions = "You plan safe, non-inappropriate animations for a blocky game character. " +
                "Refuse sexual, hateful, graphic-violence, or self-harm requests. " +
                "Return a short JSON object with summary, duration_seconds, and keyframes. " +
                "Each keyframe has time, pose, and note. Allowed pose values: idle, walk, run, wave, phone, text, turn, sit, jump, dance, point. " +
                "Do not claim you have controlled Roblox; only provide an animation plan."
            val body = JSONObject().put("model", "openrouter/free").put("temperature", 0.25)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", instructions))
                    .put(JSONObject().put("role", "user").put("content", userText)))
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val raw = stream.bufferedReader().use { it.readText() }
            if (status !in 200..299) "OpenRouter error HTTP $status. Check key, account limits, and model access.\n$raw"
            else {
                val content = JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content")
                "AI animation plan:\n$content\n\nThis is a plan only. Roblox control is the next development stage."
            }
        } catch (e: Exception) { "Connection problem: ${e.message ?: "unknown error"}" }
        finally { conn?.disconnect() }
    }

    override fun onDestroy() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null; worker.shutdownNow(); super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
