package com.example.aianimator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifiedAutomationStepPlannerTest {
    @Test
    fun plannerUsesTimelinePartAndToolOnly() {
        val plan = AnimationPlan(
            "Wave",
            4.0,
            listOf(
                AnimationKeyframe(0.0, "Right Arm", "Turn", "X", 0.0, "Start"),
                AnimationKeyframe(2.0, "Right Arm", "Turn", "X", 45.0, "Raise")
            )
        )

        val steps = VerifiedAutomationStepPlanner.build(plan, 1)
        assertEquals(3, steps.size)
        assertEquals(AccessibilityAutomationCommandType.SET_TIMELINE, steps[0].type)
        assertEquals(50, steps[0].progressPercent)
        assertEquals("Right Arm", steps[1].label)
        assertEquals("Turn", steps[2].label)
    }

    @Test
    fun missingKeyframeReturnsNoSteps() {
        val plan = AnimationPlan(
            "Point",
            1.0,
            listOf(AnimationKeyframe(0.0, "Left Arm", "Move", "Z", 2.0, "Start"))
        )
        assertTrue(VerifiedAutomationStepPlanner.build(plan, 5).isEmpty())
    }
}
