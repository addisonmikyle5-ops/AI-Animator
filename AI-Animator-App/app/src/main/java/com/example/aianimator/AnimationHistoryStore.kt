package com.example.aianimator

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AnimationHistoryEntry(
    val id: String,
    val name: String,
    val prompt: String,
    val plan: AnimationPlan,
    val createdAtMillis: Long,
    val executionStatus: String
)

object AnimationHistoryStore {
    private const val PREFS = "animation_history"
    private const val ENTRIES = "entries"
    private const val MAX_ENTRIES = 50

    @Synchronized
    fun save(context: Context, prompt: String, plan: AnimationPlan, status: String = "Ready"): String {
        val entries = load(context).toMutableList()
        val id = "plan_${System.currentTimeMillis()}"
        entries.add(
            0,
            AnimationHistoryEntry(
                id = id,
                name = plan.summary.ifBlank { "Animation plan" },
                prompt = prompt,
                plan = plan,
                createdAtMillis = System.currentTimeMillis(),
                executionStatus = status
            )
        )
        write(context, entries.take(MAX_ENTRIES))
        return id
    }

    @Synchronized
    fun updateStatus(context: Context, id: String, status: String) {
        val entries = load(context).map {
            if (it.id == id) it.copy(executionStatus = status) else it
        }
        write(context, entries)
    }

    @Synchronized
    fun load(context: Context): List<AnimationHistoryEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(ENTRIES, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val planJson = item.optString("plan", "")
                val plan = try {
                    AnimationPlanParser.parse(planJson)
                } catch (_: InvalidAnimationPlanException) {
                    null
                }
                plan?.let {
                    AnimationHistoryEntry(
                        id = item.optString("id"),
                        name = item.optString("name", it.summary),
                        prompt = item.optString("prompt"),
                        plan = it,
                        createdAtMillis = item.optLong("createdAt"),
                        executionStatus = item.optString("executionStatus", "Ready")
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        write(context, load(context).filterNot { it.id == id })
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(ENTRIES)
            .apply()
    }

    fun formatDate(createdAtMillis: Long): String =
        SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.US)
            .format(Date(createdAtMillis))

    private fun write(context: Context, entries: List<AnimationHistoryEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("name", entry.name)
                    .put("prompt", entry.prompt)
                    .put("plan", planJson(entry.plan))
                    .put("createdAt", entry.createdAtMillis)
                    .put("executionStatus", entry.executionStatus)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(ENTRIES, array.toString())
            .apply()
    }

    private fun planJson(plan: AnimationPlan): String =
        JSONObject()
            .put("summary", plan.summary)
            .put("duration_seconds", plan.durationSeconds)
            .put(
                "keyframes",
                JSONArray().apply {
                    plan.keyframes.forEach { frame ->
                        put(
                            JSONObject()
                                .put("time_seconds", frame.timeSeconds)
                                .put("part", frame.part)
                                .put("tool", frame.tool)
                                .put("axis", frame.axis)
                                .put("amount", frame.amount)
                                .put("note", frame.note)
                        )
                    }
                }
            )
            .toString()
}
