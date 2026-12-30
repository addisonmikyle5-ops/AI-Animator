package com.example.aianimator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenRecognitionTest {
    @Test
    fun exactAccessibilityLabelsMapToSupportedEditorTargets() {
        assertEquals(ScreenControlTarget.RIGHT_ARM, ScreenRecognitionPolicy.exactAccessibilityTarget("Right Arm"))
        assertEquals(ScreenControlTarget.TURN_TOOL, ScreenRecognitionPolicy.exactAccessibilityTarget("Turn"))
        assertEquals(ScreenControlTarget.X_AXIS, ScreenRecognitionPolicy.exactAccessibilityTarget("X Axis"))
        assertEquals(ScreenControlTarget.TIMELINE, ScreenRecognitionPolicy.exactAccessibilityTarget("Timeline"))
        assertEquals(ScreenControlTarget.KEYFRAME, ScreenRecognitionPolicy.exactAccessibilityTarget("Keyframe"))
        assertEquals(ScreenControlTarget.PAUSE, ScreenRecognitionPolicy.exactAccessibilityTarget("Pause"))
        assertNull(ScreenRecognitionPolicy.exactAccessibilityTarget("Right arm wave"))
    }

    @Test
    fun visualEvidenceMustBeVisibleUniqueAndVeryHighConfidence() {
        val verified = ScreenControlEvidence(
            target = ScreenControlTarget.MOVE_TOOL,
            confidence = 0.99f,
            unique = true,
            visible = true
        )
        assertTrue(ScreenRecognitionPolicy.mayTarget(verified))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(confidence = 0.97f)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(unique = false)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(visible = false)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(confidence = Float.NaN)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(confidence = Float.POSITIVE_INFINITY)))
    }

    @Test
    fun missingOrUncertainEvidenceLeavesTargetsUnresolved() {
        val evidence = listOf(
            ScreenControlEvidence(ScreenControlTarget.HEAD, 0.99f, true, true),
            ScreenControlEvidence(ScreenControlTarget.KEYFRAME, 0.99f, false, true)
        )

        assertEquals(
            ScreenControlTarget.values().toSet() - ScreenControlTarget.HEAD,
            ScreenRecognitionPolicy.unresolvedTargets(evidence)
        )
        assertEquals(
            ScreenControlTarget.values().toSet(),
            ScreenRecognitionPolicy.unresolvedTargets(emptyList())
        )
    }
}
