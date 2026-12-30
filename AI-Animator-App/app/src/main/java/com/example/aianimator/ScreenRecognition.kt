package com.example.aianimator

enum class ScreenControlTarget {
    HEAD,
    TORSO,
    LEFT_ARM,
    RIGHT_ARM,
    LEFT_LEG,
    RIGHT_LEG,
    TURN_TOOL,
    MOVE_TOOL,
    X_AXIS,
    Y_AXIS,
    Z_AXIS,
    TIMELINE,
    PLAYHEAD,
    KEYFRAME,
    PLAY,
    PAUSE
}

data class ScreenControlEvidence(
    val target: ScreenControlTarget,
    val confidence: Float,
    val unique: Boolean,
    val visible: Boolean
)

data class ScreenFrame(
    val width: Int,
    val height: Int,
    val rgbaPixels: ByteArray,
    val capturedAtMillis: Long
)

fun interface VisualScreenRecognizer {
    fun recognize(frame: ScreenFrame): List<ScreenControlEvidence>
}

object ScreenRecognitionPolicy {
    private const val ACTION_CONFIDENCE_THRESHOLD = 0.98f

    fun mayTarget(evidence: ScreenControlEvidence): Boolean =
        evidence.visible &&
            evidence.unique &&
            evidence.confidence.isFinite() &&
            evidence.confidence >= ACTION_CONFIDENCE_THRESHOLD

    fun exactAccessibilityTarget(label: String): ScreenControlTarget? =
        ACCESSIBILITY_LABELS[label.trim().lowercase(java.util.Locale.ROOT)]

    fun unresolvedTargets(evidence: List<ScreenControlEvidence>): Set<ScreenControlTarget> {
        val confidentTargets = evidence.filter(::mayTarget).mapTo(mutableSetOf()) { it.target }
        return ScreenControlTarget.values().toSet() - confidentTargets
    }

    private val ACCESSIBILITY_LABELS = mapOf(
        "head" to ScreenControlTarget.HEAD,
        "torso" to ScreenControlTarget.TORSO,
        "left arm" to ScreenControlTarget.LEFT_ARM,
        "right arm" to ScreenControlTarget.RIGHT_ARM,
        "left leg" to ScreenControlTarget.LEFT_LEG,
        "right leg" to ScreenControlTarget.RIGHT_LEG,
        "turn" to ScreenControlTarget.TURN_TOOL,
        "move" to ScreenControlTarget.MOVE_TOOL,
        "x" to ScreenControlTarget.X_AXIS,
        "x axis" to ScreenControlTarget.X_AXIS,
        "y" to ScreenControlTarget.Y_AXIS,
        "y axis" to ScreenControlTarget.Y_AXIS,
        "z" to ScreenControlTarget.Z_AXIS,
        "z axis" to ScreenControlTarget.Z_AXIS,
        "timeline" to ScreenControlTarget.TIMELINE,
        "playhead" to ScreenControlTarget.PLAYHEAD,
        "keyframe" to ScreenControlTarget.KEYFRAME,
        "play" to ScreenControlTarget.PLAY,
        "pause" to ScreenControlTarget.PAUSE
    )
}
