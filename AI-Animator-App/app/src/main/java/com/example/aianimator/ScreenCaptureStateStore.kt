package com.example.aianimator

import android.content.Context

data class ScreenCaptureSnapshot(
    val state: String,
    val message: String,
    val frameCount: Long,
    val recognizedTargets: List<String>,
    val updatedAtMillis: Long
)

object ScreenCaptureStateStore {
    private const val PREFERENCES = "screen_capture_state"

    fun snapshot(context: Context): ScreenCaptureSnapshot {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val state = preferences.getString("state", "inactive").orEmpty()
        val message = preferences.getString("message", "Screen recognition is off.").orEmpty()
        val updatedAt = preferences.getLong("updated_at", 0L)
        if (state in ACTIVE_STATES &&
            !AccessibilityActionVerifier.isObservationRecent(
                updatedAt,
                System.currentTimeMillis(),
                ACTIVE_STATE_MAX_AGE_MS
            )
        ) {
            return ScreenCaptureSnapshot(
                state = "stale",
                message = "The previous capture session stopped reporting status. Start a new consented session.",
                frameCount = preferences.getLong("frame_count", 0L),
                recognizedTargets = emptyList(),
                updatedAtMillis = updatedAt
            )
        }
        return ScreenCaptureSnapshot(
            state = state,
            message = message,
            frameCount = preferences.getLong("frame_count", 0L),
            recognizedTargets = preferences.getStringSet("recognized_targets", emptySet())
                .orEmpty().toList().sorted(),
            updatedAtMillis = updatedAt
        )
    }

    internal fun update(
        context: Context,
        state: String,
        message: String,
        frameCount: Long = 0L,
        recognizedTargets: Set<String> = emptySet()
    ) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString("state", state)
            .putString("message", message)
            .putLong("frame_count", frameCount)
            .putStringSet("recognized_targets", recognizedTargets)
            .putLong("updated_at", System.currentTimeMillis())
            .apply()
    }

    private val ACTIVE_STATES = setOf(
        ScreenCaptureService.STATE_WAITING_FOR_ROBLOX,
        ScreenCaptureService.STATE_ACTIVE_NO_MODEL
    )

    private const val ACTIVE_STATE_MAX_AGE_MS = 10_000L
}
