package com.example.aianimator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationHistoryCodecTest {
    @Test
    fun encodeDecodePreservesValidHistoryEntry() {
        val entry = AnimationHistoryEntry(
            id = "history-id",
            name = "Wave",
            prompt = "Wave with the right arm",
            plan = AnimationPlan(
                summary = "A wave",
                durationSeconds = 2.0,
                keyframes = listOf(
                    AnimationKeyframe(0.0, "Right Arm", "Turn", "Z", -25.0, "Raise the arm."),
                    AnimationKeyframe(1.0, "Right Arm", "Turn", "Z", 25.0, "Wave outward.")
                )
            ),
            createdAtMillis = 1_700_000_000_000L,
            executionStatus = "Ready"
        )

        assertEquals(listOf(entry), AnimationHistoryCodec.decode(AnimationHistoryCodec.encode(listOf(entry))))
    }

    @Test
    fun decodeSkipsIncompleteAndInvalidPlans() {
        val decoded = AnimationHistoryCodec.decode(
            """[
                {"id":"","name":"Missing id","plan":"{}"},
                {"id":"bad-plan","name":"Invalid","plan":"{}"},
                {"id":"valid","name":"","prompt":"","createdAt":0,"plan":"{\"summary\":\"Move\",\"duration_seconds\":1,\"keyframes\":[{\"time_seconds\":0,\"part\":\"Head\",\"tool\":\"Turn\",\"axis\":\"X\",\"amount\":0,\"note\":\"Start\"},{\"time_seconds\":1,\"part\":\"Head\",\"tool\":\"Turn\",\"axis\":\"X\",\"amount\":1,\"note\":\"End\"}]}"}
            ]"""
        )

        assertEquals(1, decoded.size)
        assertEquals("Move", decoded.single().name)
    }

    @Test
    fun decodeHandlesMalformedStorage() {
        assertTrue(AnimationHistoryCodec.decode("not-json").isEmpty())
    }
}
