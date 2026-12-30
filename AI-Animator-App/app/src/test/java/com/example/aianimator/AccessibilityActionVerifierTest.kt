package com.example.aianimator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityActionVerifierTest {
    @Test
    fun selectionRequiresSelectedOrCheckedState() {
        assertTrue(AccessibilityActionVerifier.isSelected(selected = true, checked = false))
        assertTrue(AccessibilityActionVerifier.isSelected(selected = false, checked = true))
        assertFalse(AccessibilityActionVerifier.isSelected(selected = false, checked = false))
    }

    @Test
    fun timelineVerificationChecksTheReportedPosition() {
        assertTrue(AccessibilityActionVerifier.timelineMatches(50f, 0f, 100f, 50))
        assertFalse(AccessibilityActionVerifier.timelineMatches(40f, 0f, 100f, 50))
        assertFalse(AccessibilityActionVerifier.timelineMatches(Float.NaN, 0f, 100f, 50))
        assertFalse(AccessibilityActionVerifier.timelineMatches(0f, 1f, 1f, 50))
    }

    @Test
    fun previewRequiresAnObservedPauseControl() {
        assertTrue(AccessibilityActionVerifier.isPreviewPlaying(pauseControlFound = true))
        assertFalse(AccessibilityActionVerifier.isPreviewPlaying(pauseControlFound = false))
    }

    @Test
    fun duplicateOrMissingControlsAreNotAcceptedAsUniqueTargets() {
        assertTrue(AccessibilityActionVerifier.isUnambiguousCandidateCount(1))
        assertFalse(AccessibilityActionVerifier.isUnambiguousCandidateCount(0))
        assertFalse(AccessibilityActionVerifier.isUnambiguousCandidateCount(2))
        assertTrue(
            AccessibilityAutomationCommandSpec.expectedResult(
                AccessibilityAutomationCommandType.SELECT_LABEL,
                "Right Arm"
            ) != null
        )
        assertTrue(
            AccessibilityAutomationCommandSpec.expectedResult(
                AccessibilityAutomationCommandType.SELECT_LABEL,
                "Payment"
            ) == null
        )
    }

    @Test
    fun verificationRetriesUntilSuccessOrTimeout() {
        assertTrue(
            AccessibilityActionVerifier.verificationDecision(true, 0, 3) ==
                AccessibilityActionVerifier.Decision.VERIFIED
        )
        assertTrue(
            AccessibilityActionVerifier.verificationDecision(false, 1, 3) ==
                AccessibilityActionVerifier.Decision.RETRY
        )
        assertTrue(
            AccessibilityActionVerifier.verificationDecision(false, 3, 3) ==
                AccessibilityActionVerifier.Decision.TIMED_OUT
        )
    }

    @Test
    fun foregroundObservationMustBeFreshAndNotFromTheFuture() {
        assertTrue(AccessibilityActionVerifier.isObservationRecent(9_000, 10_000, 1_000))
        assertFalse(AccessibilityActionVerifier.isObservationRecent(8_999, 10_000, 1_000))
        assertFalse(AccessibilityActionVerifier.isObservationRecent(10_001, 10_000, 1_000))
        assertFalse(AccessibilityActionVerifier.isObservationRecent(0, 10_000, 1_000))
    }
}
