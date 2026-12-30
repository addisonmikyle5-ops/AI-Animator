package com.example.aianimator

data class VerifiedAutomationStep(
    val type: AccessibilityAutomationCommandType,
    val label: String,
    val progressPercent: Int = 0
)

object VerifiedAutomationStepPlanner {
    fun build(plan: AnimationPlan, keyframeIndex: Int): List<VerifiedAutomationStep> {
        val frame = plan.keyframes.getOrNull(keyframeIndex) ?: return emptyList()
        val progress = if (plan.durationSeconds <= 0.0) {
            0
        } else {
            ((frame.timeSeconds / plan.durationSeconds) * 100.0).toInt().coerceIn(0, 100)
        }
        return listOf(
            VerifiedAutomationStep(
                AccessibilityAutomationCommandType.SET_TIMELINE,
                "Timeline",
                progress
            ),
            VerifiedAutomationStep(
                AccessibilityAutomationCommandType.SELECT_LABEL,
                frame.part
            ),
            VerifiedAutomationStep(
                AccessibilityAutomationCommandType.SELECT_LABEL,
                frame.tool
            )
        )
    }
}
