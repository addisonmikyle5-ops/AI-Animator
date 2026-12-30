package com.example.aianimator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationExecutionManagerTest {
    private val manager = AnimationExecutionManager()

    @Test
    fun generationMovesFromIdleToReady() {
        val requestId = manager.beginGeneration()
        assertNotNull(requestId)
        assertEquals(AnimationExecutionState.GENERATING, manager.snapshot().state)

        assertTrue(manager.generationSucceeded(requestId!!, testPlan()))
        assertEquals(AnimationExecutionState.READY, manager.snapshot().state)
    }

    @Test
    fun approvalIsRequiredBeforeGuidedSessionStarts() {
        val requestId = manager.beginGeneration()!!
        manager.generationSucceeded(requestId, testPlan())

        assertEquals(AnimationExecutionState.READY, manager.snapshot().state)
        assertFalse(manager.approve())
        assertTrue(manager.requestApproval())
        assertEquals(AnimationExecutionState.WAITING_FOR_APPROVAL, manager.snapshot().state)
        assertTrue(manager.approve())
        assertEquals(AnimationExecutionState.RUNNING, manager.snapshot().state)
        assertEquals(0, manager.snapshot().keyframeIndex)
    }

    @Test
    fun cancelingApprovalReturnsToReady() {
        generatePlan()
        assertTrue(manager.requestApproval())

        assertTrue(manager.cancelApproval())
        assertEquals(AnimationExecutionState.READY, manager.snapshot().state)
        assertNotNull(manager.snapshot().plan)
    }

    @Test
    fun pauseAndResumePreserveCurrentKeyframe() {
        startGuidedSession()
        assertTrue(manager.nextStep())
        assertEquals(1, manager.snapshot().keyframeIndex)

        assertTrue(manager.pause())
        assertEquals(AnimationExecutionState.PAUSED, manager.snapshot().state)
        assertEquals(1, manager.snapshot().keyframeIndex)
        assertTrue(manager.resume())
        assertEquals(AnimationExecutionState.RUNNING, manager.snapshot().state)
        assertEquals(1, manager.snapshot().keyframeIndex)
    }

    @Test
    fun stopInvalidatesPendingGeneration() {
        val requestId = manager.beginGeneration()!!

        assertTrue(manager.stop())
        assertEquals(AnimationExecutionState.STOPPED, manager.snapshot().state)
        assertFalse(manager.generationSucceeded(requestId, testPlan()))
        assertNull(manager.snapshot().plan)
    }

    @Test
    fun stopEndsApprovedGuidedSessionAndRejectsFurtherSteps() {
        startGuidedSession()
        assertTrue(manager.nextStep())
        assertTrue(manager.pause())

        assertTrue(manager.stop())
        assertEquals(AnimationExecutionState.STOPPED, manager.snapshot().state)
        assertEquals(1, manager.snapshot().keyframeIndex)
        assertFalse(manager.resume())
        assertFalse(manager.nextStep())
    }

    @Test
    fun generationFailureMovesToErrorAndResetReturnsToIdle() {
        val requestId = manager.beginGeneration()!!

        assertTrue(manager.generationFailed(requestId, "Network unavailable"))
        assertEquals(AnimationExecutionState.ERROR, manager.snapshot().state)
        assertEquals("Network unavailable", manager.snapshot().error)
        assertTrue(manager.reset())
        assertEquals(AnimationExecutionSnapshot(), manager.snapshot())
    }

    @Test
    fun invalidTransitionsAreRejected() {
        assertFalse(manager.pause())
        assertFalse(manager.resume())
        assertFalse(manager.requestApproval())
        assertFalse(manager.nextStep())

        val requestId = manager.beginGeneration()!!
        assertNull(manager.beginGeneration())
        assertFalse(manager.generationSucceeded(requestId + 1, testPlan()))
        assertFalse(manager.approve())
    }

    @Test
    fun completeAndRestartReturnToFirstKeyframe() {
        startGuidedSession()
        assertFalse(manager.complete())
        assertTrue(manager.nextStep())
        assertTrue(manager.complete())
        assertEquals(AnimationExecutionState.COMPLETED, manager.snapshot().state)

        assertTrue(manager.restart())
        assertEquals(AnimationExecutionState.RUNNING, manager.snapshot().state)
        assertEquals(0, manager.snapshot().keyframeIndex)
    }

    private fun generatePlan() {
        val requestId = manager.beginGeneration()!!
        assertTrue(manager.generationSucceeded(requestId, testPlan()))
    }

    private fun startGuidedSession() {
        generatePlan()
        assertTrue(manager.requestApproval())
        assertTrue(manager.approve())
    }

    private fun testPlan() = AnimationPlan(
        summary = "Wave",
        durationSeconds = 2.0,
        keyframes = listOf(
            AnimationKeyframe(0.0, "Right Arm", "Turn", "X", 0.0, "Start"),
            AnimationKeyframe(1.0, "Right Arm", "Turn", "X", 45.0, "Raise the arm")
        )
    )
}
