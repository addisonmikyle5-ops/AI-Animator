package com.example.aianimator

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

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
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        entries.add(
            0,
            AnimationHistoryEntry(
                id = id,
                name = plan.summary.ifBlank { "Animation plan" },
                prompt = prompt,
                plan = plan,
                createdAtMillis = now,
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
    fun rename(context: Context, id: String, name: String): Boolean {
        val normalizedName = name.trim().take(MAX_NAME_LENGTH)
        if (normalizedName.isEmpty()) return false
        val entries = load(context)
        if (entries.none { it.id == id }) return false
        write(context, entries.map {
            if (it.id == id) it.copy(name = normalizedName) else it
        })
        return true
    }

    @Synchronized
    fun load(context: Context): List<AnimationHistoryEntry> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(ENTRIES, null)
            ?.let(AnimationHistoryCodec::decode)
            .orEmpty()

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
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(ENTRIES, AnimationHistoryCodec.encode(entries))
            .apply()
    }

    private const val MAX_NAME_LENGTH = 80
}

internal object AnimationHistoryCodec {
    fun decode(raw: String): List<AnimationHistoryEntry> = try {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val plan = try {
                AnimationPlanParser.parse(item.optString("plan", ""))
            } catch (_: InvalidAnimationPlanException) {
                null
            }
            plan?.takeIf { item.optString("id").isNotBlank() }?.let {
                val storedName = item.optString("name", it.summary).trim()
                AnimationHistoryEntry(
                    id = item.optString("id"),
                    name = storedName.ifEmpty { it.summary },
                    prompt = item.optString("prompt"),
                    plan = it,
                    createdAtMillis = item.optLong("createdAt"),
                    executionStatus = item.optString("executionStatus", "Ready")
                )
            }
        }
    } catch (_: JSONException) {
        emptyList()
    }

    fun encode(entries: List<AnimationHistoryEntry>): String =
        JSONArray().apply {
            entries.forEach { entry ->
                put(
                    JSONObject()
                        .put("id", entry.id)
                        .put("name", entry.name)
                        .put("prompt", entry.prompt)
                        .put("plan", planJson(entry.plan))
                        .put("createdAt", entry.createdAtMillis)
                        .put("executionStatus", entry.executionStatus)
                )
            }
        }.toString()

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
