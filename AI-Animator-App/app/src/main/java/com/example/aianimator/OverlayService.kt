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
            text = "Describe an action, such as: “Wave, turn around, and sit down.”"
            textSize = 13f; setTextColor(0xFFE5E7EB.toInt()); setPadding(5, 10, 5, 5)
        }
        root.addView(ScrollView(this).apply { addView(output) },
            LinearLayout.LayoutParams(-1, 210))

        generate.setOnClickListener {
            val request = prompt.text.toString().trim()
            if (request.isEmpty()) { output.text = "Type an animation first."; return@setOnClickListener }
            generate.isEnabled = false; output.text = "Generating animation plan..."
            worker.execute {
                val answer = try {
                    AnimationPlanFormatter.format(AnimationPlanParser.parse(callOpenRouter(request)))
                } catch (e: InvalidAnimationPlanException) {
                    e.message ?: "The AI returned an invalid animation plan. Please try again."
                } catch (e: java.io.IOException) {
                    "Network error while contacting OpenRouter: ${e.message ?: "check your connection and try again."}"
                } catch (e: org.json.JSONException) {
                    "OpenRouter returned an unreadable response. Please try again."
                } catch (e: IllegalStateException) {
                    e.message ?: "Could not generate an animation plan. Please try again."
                }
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
        val apiKey = KeyVault.load(this)
            ?: throw IllegalStateException("No saved API key. Reopen the app and save your OpenRouter key.")
        val conn = (URL("https://openrouter.ai/api/v1/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 20000; readTimeout = 40000; doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-Title", "AI Animator")
        }
        return try {
            val instructions = "Create a practical animation plan for the Roblox game Animate It! " +
                "Return ONLY one valid JSON object, with no markdown or extra text, using exactly these fields: " +
                "summary (string), duration_seconds (positive number), keyframes (array of 2 to 8 objects). " +
                "Each keyframe must have time_seconds (number), part (exactly Head, Torso, Left Arm, Right Arm, Left Leg, or Right Leg), " +
                "tool (exactly Turn or Move), axis (exactly X, Y, or Z), amount (number), and note (short beginner-friendly string). " +
                "Put keyframes in strictly increasing time_seconds order, from zero through duration_seconds. " +
                "Describe body-part adjustments, not screen coordinates. Do not invent interface controls or claim to operate Roblox. " +
                "Do not create sexual, hateful, graphic-violence, or self-harm content. If the request is unsafe or cannot be represented, " +
                "return the required JSON with a brief safe summary and simple, neutral keyframes."
            val body = JSONObject().put("model", "openrouter/free").put("temperature", 0.25)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", instructions))
                    .put(JSONObject().put("role", "user").put("content", userText)))
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            if (status !in 200..299) {
                throw IllegalStateException("OpenRouter returned HTTP $status. Check your API key, account limits, and network connection.")
            }
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val response = JSONObject(raw)
            response.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                ?.optString("content")?.takeIf { it.isNotBlank() }
                ?: throw InvalidAnimationPlanException("OpenRouter returned no animation plan. Please try again.")
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("The request timed out. Check your connection and try again.")
        } finally {
            conn.disconnect()
        }
    }

    override fun onDestroy() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null; worker.shutdownNow(); super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
