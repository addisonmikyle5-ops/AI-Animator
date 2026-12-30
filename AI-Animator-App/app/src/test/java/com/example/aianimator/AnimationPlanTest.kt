package com.example.aianimator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AnimationPlanTest {
    @Test
    fun emptyAndShortPromptsAreRejected() {
        assertTrue(AnimationPromptValidator.validate("  ").orEmpty().isNotEmpty())
        assertTrue(AnimationPromptValidator.validate("sit").orEmpty().isNotEmpty())
        assertEquals(null, AnimationPromptValidator.validate("Make the character wave"))
    }
    @Test
    fun validPlanParsesAndKeepsChronologicalFrames() {
        val plan: AnimationPlan
        try {
            plan = AnimationPlanParser.parse(validJson())
        } catch (error: InvalidAnimationPlanException) {
            throw AssertionError("VALID_PLAN_REJECTED: ${error.message}", error)
        }

        assertEquals("Wave with the right arm", plan.summary)
        assertEquals(2.0, plan.durationSeconds, 0.001)
        assertEquals(3, plan.keyframes.size)
        assertEquals("Right Arm", plan.keyframes[1].part)
    }

    @Test
    fun invalidJsonIsRejected() {
        expectInvalid("valid JSON") { AnimationPlanParser.parse("{not-json") }
    }

    @Test
    fun unsupportedBodyPartIsRejected() {
        expectInvalid("body part") {
            AnimationPlanParser.parse(validJson().replace("\"Right Arm\"", "\"Right Hand\""))
        }
    }

    @Test
    fun unsupportedToolIsRejected() {
        expectInvalid("Turn or Move") {
            AnimationPlanParser.parse(validJson().replace("\"Turn\"", "\"Scale\""))
        }
    }

    @Test
    fun invalidTimelineAndAmountAreRejected() {
        expectInvalid("time") {
            AnimationPlanParser.parse(validJson().replace("\"time_seconds\":1", "\"time_seconds\":9"))
        }
        expectInvalid("numeric amount") {
            AnimationPlanParser.parse(validJson().replace("\"amount\":45", "\"amount\":\"far\""))
        }
        expectInvalid("supported Turn range") {
            AnimationPlanParser.parse(validJson().replace("\"amount\":45", "\"amount\":361"))
        }
    }

    @Test
    fun keyframeCountAndDurationAreValidated() {
        expectInvalid("2 to 8") {
            AnimationPlanParser.parse(
                """
                {"summary":"Short","duration_seconds":1,"keyframes":[
                  {"time_seconds":0,"part":"Head","tool":"Turn","axis":"X","amount":0,"note":"Start"}
                ]}
                """.trimIndent()
            )
        }
        expectInvalid("positive duration") {
            AnimationPlanParser.parse(validJson().replace("\"duration_seconds\":2", "\"duration_seconds\":0"))
        }
    }

    private fun expectInvalid(expectedText: String, action: () -> Unit) {
        try {
            action()
            fail("Expected InvalidAnimationPlanException")
        } catch (error: InvalidAnimationPlanException) {
            assertTrue(
                "Expected '$expectedText' but got '${error.message}'",
                error.message.orEmpty().contains(expectedText, ignoreCase = true)
            )
        }
    }

    private fun validJson() = """
        {
          "summary":"Wave with the right arm",
          "duration_seconds":2,
          "keyframes":[
            {"time_seconds":0,"part":"Right Arm","tool":"Turn","axis":"X","amount":0,"note":"Start position"},
            {"time_seconds":1,"part":"Right Arm","tool":"Turn","axis":"X","amount":45,"note":"Raise the arm"},
            {"time_seconds":2,"part":"Right Arm","tool":"Turn","axis":"X","amount":0,"note":"Lower the arm"}
          ]
        }
    """.trimIndent()
}
