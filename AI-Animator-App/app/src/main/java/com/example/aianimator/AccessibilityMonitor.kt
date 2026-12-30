package com.example.aianimator

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.view.accessibility.AccessibilityManager

data class AccessibilitySnapshot(
    val serviceEnabled: Boolean,
    val serviceConnected: Boolean,
    val recentWindowObservation: Boolean,
    val robloxForeground: Boolean,
    val interactiveNodeCount: Int,
    val recognizedControls: List<String>
)

object AccessibilityMonitor {
    internal const val PREFERENCES = "accessibility_monitor"
    internal const val STOP_REQUESTED = "stop_requested"
    private const val SERVICE_CONNECTED = "service_connected"
    private const val SERVICE_CONNECTED_AT = "service_connected_at"
    private const val ROBLOX_FOREGROUND = "roblox_foreground"
    private const val OBSERVED_AT = "observed_at"
    private const val INTERACTIVE_NODE_COUNT = "interactive_node_count"
    private const val RECOGNIZED_CONTROLS = "recognized_controls"
    private const val OBSERVATION_MAX_AGE_MS = 60_000L

    fun isServiceEnabled(context: Context): Boolean {
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val serviceName = ComponentName(context, RobloxAccessibilityService::class.java).className
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { service ->
                val info = service.resolveInfo?.serviceInfo
                info?.packageName == context.packageName && info.name == serviceName
            }
    }

    fun snapshot(context: Context): AccessibilitySnapshot {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val observedAt = preferences.getLong(OBSERVED_AT, 0L)
        val now = System.currentTimeMillis()
        val recent = AccessibilityActionVerifier.isObservationRecent(
            observedAt,
            now,
            OBSERVATION_MAX_AGE_MS
        )
        val enabled = isServiceEnabled(context)
        val serviceConnectedAt = preferences.getLong(SERVICE_CONNECTED_AT, 0L)
        val connected = enabled && preferences.getBoolean(SERVICE_CONNECTED, false) &&
            System.currentTimeMillis() - serviceConnectedAt <= SERVICE_CONNECTION_MAX_AGE_MS
        val foreground = connected && recent && preferences.getBoolean(ROBLOX_FOREGROUND, false)
        return AccessibilitySnapshot(
            serviceEnabled = enabled,
            serviceConnected = connected,
            recentWindowObservation = recent,
            robloxForeground = foreground,
            interactiveNodeCount = if (foreground) preferences.getInt(INTERACTIVE_NODE_COUNT, 0) else 0,
            recognizedControls = if (foreground) {
                preferences.getStringSet(RECOGNIZED_CONTROLS, emptySet()).orEmpty().toList().sorted()
            } else {
                emptyList()
            }
        )
    }

    fun isRobloxForegroundFresh(context: Context, maxAgeMillis: Long = 5_000L): Boolean {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val observedAt = preferences.getLong(OBSERVED_AT, 0L)
        val now = System.currentTimeMillis()
        val snapshot = snapshot(context)
        return snapshot.serviceConnected &&
            snapshot.robloxForeground &&
            AccessibilityActionVerifier.isObservationRecent(observedAt, now, maxAgeMillis)
    }

    internal fun recordWindow(
        context: Context,
        robloxForeground: Boolean,
        interactiveNodeCount: Int = 0,
        recognizedControls: Set<String> = emptySet()
    ) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putBoolean(ROBLOX_FOREGROUND, robloxForeground)
            .putLong(OBSERVED_AT, System.currentTimeMillis())
            .putInt(INTERACTIVE_NODE_COUNT, if (robloxForeground) interactiveNodeCount else 0)
            .putStringSet(RECOGNIZED_CONTROLS, if (robloxForeground) recognizedControls else emptySet())
            .apply()
    }

    internal fun refreshRobloxForegroundObservation(context: Context) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.edit()
            .putBoolean(ROBLOX_FOREGROUND, true)
            .putLong(OBSERVED_AT, System.currentTimeMillis())
            .apply()
    }

    internal fun recordServiceConnection(context: Context, connected: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putBoolean(SERVICE_CONNECTED, connected)
            .putLong(SERVICE_CONNECTED_AT, if (connected) System.currentTimeMillis() else 0L)
            .apply()
    }

    fun requestStop(context: Context) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putBoolean(STOP_REQUESTED, true)
            .apply()
    }

    internal fun stopRequested(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getBoolean(STOP_REQUESTED, false)

    internal fun clearStopRequest(context: Context) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .remove(STOP_REQUESTED)
            .apply()
    }

    private const val SERVICE_CONNECTION_MAX_AGE_MS = 15_000L
}
