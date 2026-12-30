package com.example.aianimator

import android.content.Context
import java.util.UUID

enum class AccessibilityAutomationCommandType {
    SELECT_LABEL,
    SET_TIMELINE,
    PREVIEW
}

data class AccessibilityAutomationCommand(
    val id: String,
    val type: AccessibilityAutomationCommandType,
    val label: String,
    val progressPercent: Int = 0,
    val expectedResult: String
)

data class AccessibilityAutomationStatus(
    val commandId: String,
    val state: String,
    val dispatched: Boolean,
    val acknowledged: Boolean,
    val verificationStatus: String,
    val expectedResult: String,
    val detail: String?,
    val failureReason: String?
)

object AccessibilityAutomationBridge {
    internal const val COMMAND_ID = "automation_command_id"
    private const val COMMAND_TYPE = "automation_command_type"
    private const val COMMAND_LABEL = "automation_command_label"
    private const val COMMAND_PROGRESS = "automation_command_progress"
    private const val COMMAND_EXPECTED_RESULT = "automation_command_expected_result"
    private const val COMMAND_CREATED_AT = "automation_command_created_at"
    private const val STATUS_COMMAND_ID = "automation_status_command_id"
    private const val STATUS_STATE = "automation_status_state"
    private const val STATUS_DISPATCHED = "automation_status_dispatched"
    private const val STATUS_ACKNOWLEDGED = "automation_status_acknowledged"
    private const val STATUS_VERIFICATION = "automation_status_verification"
    private const val STATUS_EXPECTED_RESULT = "automation_status_expected_result"
    private const val STATUS_DETAIL = "automation_status_detail"
    private const val STATUS_FAILURE_REASON = "automation_status_failure_reason"

    fun submit(
        context: Context,
        type: AccessibilityAutomationCommandType,
        label: String,
        progressPercent: Int = 0
    ): String {
        val id = UUID.randomUUID().toString()
        val expectedResult = requireNotNull(AccessibilityAutomationCommandSpec.expectedResult(type, label)) {
            "Unsupported accessibility automation target."
        }
        context.getSharedPreferences(AccessibilityMonitor.PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(COMMAND_ID, id)
            .putString(COMMAND_TYPE, type.name)
            .putString(COMMAND_LABEL, label.trim())
            .putInt(COMMAND_PROGRESS, progressPercent.coerceIn(0, 100))
            .putString(COMMAND_EXPECTED_RESULT, expectedResult)
            .putLong(COMMAND_CREATED_AT, System.currentTimeMillis())
            .putString(STATUS_COMMAND_ID, id)
            .putString(STATUS_STATE, "requested")
            .putBoolean(STATUS_DISPATCHED, false)
            .putBoolean(STATUS_ACKNOWLEDGED, false)
            .putString(STATUS_VERIFICATION, "pending")
            .putString(STATUS_EXPECTED_RESULT, expectedResult)
            .remove(STATUS_DETAIL)
            .remove(STATUS_FAILURE_REASON)
            .apply()
        return id
    }

    fun pending(context: Context): AccessibilityAutomationCommand? {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        val id = preferences.getString(COMMAND_ID, null) ?: return null
        val createdAt = preferences.getLong(COMMAND_CREATED_AT, 0L)
        if (createdAt <= 0L || System.currentTimeMillis() - createdAt > COMMAND_MAX_AGE_MS) {
            timeout(context, id, "The accessibility command expired before execution.")
            return null
        }
        val state = preferences.getString(STATUS_STATE, null)
        if (state != "requested") return null
        val typeName = preferences.getString(COMMAND_TYPE, null) ?: run {
            finishFailed(context, id, "The command type is missing.")
            return null
        }
        val type = try {
            AccessibilityAutomationCommandType.valueOf(typeName)
        } catch (_: IllegalArgumentException) {
            null
        } ?: run {
            finishFailed(context, id, "The command type is invalid.")
            return null
        }
        return AccessibilityAutomationCommand(
            id = id,
            type = type,
            label = preferences.getString(COMMAND_LABEL, "").orEmpty(),
            progressPercent = preferences.getInt(COMMAND_PROGRESS, 0),
            expectedResult = preferences.getString(COMMAND_EXPECTED_RESULT, "").orEmpty()
        )
    }

    fun isActive(context: Context, commandId: String): Boolean {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(COMMAND_ID, null) != commandId) return false
        val createdAt = preferences.getLong(COMMAND_CREATED_AT, 0L)
        if (createdAt <= 0L || System.currentTimeMillis() - createdAt > COMMAND_MAX_AGE_MS) {
            timeout(context, commandId, "The accessibility command expired before verification completed.")
            return false
        }
        return preferences.getString(STATUS_STATE, null) in ACTIVE_COMMAND_STATES
    }

    fun status(context: Context, commandId: String): AccessibilityAutomationStatus? {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(STATUS_COMMAND_ID, null) != commandId) return null
        val state = preferences.getString(STATUS_STATE, null) ?: return null
        return AccessibilityAutomationStatus(
            commandId = commandId,
            state = state,
            dispatched = preferences.getBoolean(STATUS_DISPATCHED, false),
            acknowledged = preferences.getBoolean(STATUS_ACKNOWLEDGED, false),
            verificationStatus = preferences.getString(STATUS_VERIFICATION, "pending").orEmpty(),
            expectedResult = preferences.getString(STATUS_EXPECTED_RESULT, "").orEmpty(),
            detail = preferences.getString(STATUS_DETAIL, null),
            failureReason = preferences.getString(STATUS_FAILURE_REASON, null)
        )
    }

    fun cancel(context: Context) {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        val commandId = preferences.getString(COMMAND_ID, null)
        preferences.edit()
            .remove(COMMAND_ID)
            .remove(COMMAND_TYPE)
            .remove(COMMAND_LABEL)
            .remove(COMMAND_PROGRESS)
            .remove(COMMAND_EXPECTED_RESULT)
            .remove(COMMAND_CREATED_AT)
            .putString(STATUS_COMMAND_ID, commandId.orEmpty())
            .putString(STATUS_STATE, "cancelled")
            .putString(STATUS_VERIFICATION, "unverified")
            .remove(STATUS_DETAIL)
            .putString(STATUS_FAILURE_REASON, "Stopped by the user.")
            .apply()
    }

    internal fun timeout(context: Context, commandId: String, reason: String) {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(COMMAND_ID, null) != commandId) return
        preferences.edit()
            .remove(COMMAND_ID)
            .remove(COMMAND_TYPE)
            .remove(COMMAND_LABEL)
            .remove(COMMAND_PROGRESS)
            .remove(COMMAND_EXPECTED_RESULT)
            .remove(COMMAND_CREATED_AT)
            .putString(STATUS_STATE, "timed_out")
            .putString(STATUS_VERIFICATION, "unverified")
            .putString(STATUS_FAILURE_REASON, reason)
            .apply()
    }

    internal fun markDispatched(context: Context, commandId: String) {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(COMMAND_ID, null) != commandId) return
        preferences.edit()
            .putString(STATUS_STATE, "dispatched")
            .putBoolean(STATUS_DISPATCHED, true)
            .apply()
    }

    internal fun markAcknowledged(context: Context, commandId: String) {
        updateStatus(context, commandId) {
            putString(STATUS_STATE, "acknowledged")
            putBoolean(STATUS_ACKNOWLEDGED, true)
        }
    }

    internal fun markVerifying(context: Context, commandId: String, message: String) {
        updateStatus(context, commandId) {
            putString(STATUS_STATE, "verifying")
            putString(STATUS_DETAIL, message)
        }
    }

    internal fun finishVerified(context: Context, commandId: String) {
        updateStatus(context, commandId) {
            putString(STATUS_STATE, "verified")
            putString(STATUS_VERIFICATION, "verified")
            remove(STATUS_DETAIL)
            remove(STATUS_FAILURE_REASON)
        }
    }

    internal fun finishUnverified(
        context: Context,
        commandId: String,
        reason: String,
        timedOut: Boolean = false
    ) {
        updateStatus(context, commandId) {
            putString(STATUS_STATE, if (timedOut) "timed_out" else "unverified")
            putString(STATUS_VERIFICATION, "unverified")
            remove(STATUS_DETAIL)
            putString(STATUS_FAILURE_REASON, reason)
        }
    }

    internal fun finishFailed(context: Context, commandId: String, reason: String) {
        updateStatus(context, commandId) {
            putString(STATUS_STATE, "failed")
            putString(STATUS_VERIFICATION, "not_verified")
            remove(STATUS_DETAIL)
            putString(STATUS_FAILURE_REASON, reason)
        }
    }

    internal fun clearCommand(context: Context, commandId: String) {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(COMMAND_ID, null) != commandId) return
        preferences.edit()
            .remove(COMMAND_ID)
            .remove(COMMAND_TYPE)
            .remove(COMMAND_LABEL)
            .remove(COMMAND_PROGRESS)
            .remove(COMMAND_EXPECTED_RESULT)
            .remove(COMMAND_CREATED_AT)
            .apply()
    }

    private inline fun updateStatus(
        context: Context,
        commandId: String,
        update: android.content.SharedPreferences.Editor.() -> Unit
    ) {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(COMMAND_ID, null) != commandId) return
        val editor = preferences.edit()
        editor.update()
        editor.apply()

    }

    private val ACTIVE_COMMAND_STATES = setOf(
        "requested",
        "dispatched",
        "acknowledged",
        "verifying"
    )

    private const val COMMAND_MAX_AGE_MS = 15_000L
}

object AccessibilityAutomationCommandSpec {
    private val selectableLabels = setOf(
        "Head", "Torso", "Left Arm", "Right Arm", "Left Leg", "Right Leg", "Turn", "Move"
    )

    fun expectedResult(type: AccessibilityAutomationCommandType, label: String): String? =
        when (type) {
            AccessibilityAutomationCommandType.SELECT_LABEL ->
                if (label.trim() in selectableLabels) "'${label.trim()}' is reported selected." else null
            AccessibilityAutomationCommandType.SET_TIMELINE ->
                if (label.trim() == "Timeline") {
                    "The timeline reports a value within tolerance of the requested position."
                } else {
                    null
                }
            AccessibilityAutomationCommandType.PREVIEW ->
                if (label.trim() == "Play") {
                    "Playback state changes and a Pause control is exposed."
                } else {
                    null
                }
        }
}
