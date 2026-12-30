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
    val progressPercent: Int = 0
)

data class AccessibilityAutomationStatus(
    val commandId: String,
    val state: String,
    val message: String
)

object AccessibilityAutomationBridge {
    internal const val COMMAND_ID = "automation_command_id"
    private const val COMMAND_TYPE = "automation_command_type"
    private const val COMMAND_LABEL = "automation_command_label"
    private const val COMMAND_PROGRESS = "automation_command_progress"
    private const val STATUS_COMMAND_ID = "automation_status_command_id"
    private const val STATUS_STATE = "automation_status_state"
    private const val STATUS_MESSAGE = "automation_status_message"

    fun submit(
        context: Context,
        type: AccessibilityAutomationCommandType,
        label: String,
        progressPercent: Int = 0
    ): String {
        val id = UUID.randomUUID().toString()
        context.getSharedPreferences(AccessibilityMonitor.PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(COMMAND_ID, id)
            .putString(COMMAND_TYPE, type.name)
            .putString(COMMAND_LABEL, label.trim())
            .putInt(COMMAND_PROGRESS, progressPercent.coerceIn(0, 100))
            .putString(STATUS_COMMAND_ID, id)
            .putString(STATUS_STATE, "pending")
            .putString(STATUS_MESSAGE, "Waiting for the accessibility helper.")
            .apply()
        return id
    }

    fun pending(context: Context): AccessibilityAutomationCommand? {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        val id = preferences.getString(COMMAND_ID, null) ?: return null
        val state = preferences.getString(STATUS_STATE, null)
        if (state != "pending" && state != "running") return null
        val typeName = preferences.getString(COMMAND_TYPE, null) ?: return null
        val type = try {
            AccessibilityAutomationCommandType.valueOf(typeName)
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        return AccessibilityAutomationCommand(
            id = id,
            type = type,
            label = preferences.getString(COMMAND_LABEL, "").orEmpty(),
            progressPercent = preferences.getInt(COMMAND_PROGRESS, 0)
        )
    }

    fun status(context: Context, commandId: String): AccessibilityAutomationStatus? {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(STATUS_COMMAND_ID, null) != commandId) return null
        val state = preferences.getString(STATUS_STATE, null) ?: return null
        val message = preferences.getString(STATUS_MESSAGE, "").orEmpty()
        return AccessibilityAutomationStatus(commandId, state, message)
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
            .putString(STATUS_COMMAND_ID, commandId.orEmpty())
            .putString(STATUS_STATE, "cancelled")
            .putString(STATUS_MESSAGE, "Stopped by the user.")
            .apply()
    }

    internal fun markRunning(context: Context, commandId: String) {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(COMMAND_ID, null) != commandId) return
        preferences.edit()
            .putString(STATUS_STATE, "running")
            .putString(STATUS_MESSAGE, "Executing one verified control action.")
            .apply()
    }

    internal fun finish(context: Context, commandId: String, success: Boolean, message: String) {
        val preferences = context.getSharedPreferences(
            AccessibilityMonitor.PREFERENCES,
            Context.MODE_PRIVATE
        )
        if (preferences.getString(COMMAND_ID, null) != commandId) return
        preferences.edit()
            .putString(STATUS_STATE, if (success) "success" else "failed")
            .putString(STATUS_MESSAGE, message)
            .apply()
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
            .apply()
    }
}
