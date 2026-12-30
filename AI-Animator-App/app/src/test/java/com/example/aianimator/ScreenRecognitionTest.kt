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
        assertEquals(ScreenControlTarget.X_AXIS, ScreenRecognitionPolicy.exactAccessibilityTarget("x"))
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
            visible = true,
            boundingBox = ScreenBoundingBox(5, 6, 25, 30),
            spatiallyValidated = true
        )
        assertTrue(ScreenRecognitionPolicy.mayTarget(verified))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(confidence = 0.97f)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(unique = false)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(visible = false)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(confidence = Float.NaN)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(confidence = Float.POSITIVE_INFINITY)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(boundingBox = null)))
        assertFalse(ScreenRecognitionPolicy.mayTarget(verified.copy(spatiallyValidated = false)))
    }

    @Test
    fun missingOrUncertainEvidenceLeavesTargetsUnresolved() {
        val evidence = listOf(
            ScreenControlEvidence(
                ScreenControlTarget.HEAD,
                0.99f,
                true,
                true,
                boundingBox = ScreenBoundingBox(5, 6, 25, 30),
                spatiallyValidated = true
            ),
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

    @Test
    fun textEvidenceRequiresRepeatedSpatiallyConsistentFramesAndNeverAuthorizesGestures() {
        val consensus = TemporalScreenRecognitionConsensus(windowSize = 2)
        val label = ScreenTextCandidate(
            ScreenControlTarget.TURN_TOOL,
            "turn",
            ScreenBoundingBox(10, 10, 40, 30)
        )

        val firstFrame = consensus.observe(listOf(label)).single()
        val secondFrame = consensus.observe(listOf(label)).single()

        assertEquals(0.5f, firstFrame.confidence, 0f)
        assertEquals(1f, secondFrame.confidence, 0f)
        assertEquals(RecognitionScoreKind.TEMPORAL_STABILITY, secondFrame.scoreKind)
        assertFalse(secondFrame.spatiallyValidated)
        assertFalse(ScreenRecognitionPolicy.mayTarget(secondFrame))
    }

    @Test
    fun duplicateLabelsAreNotUniqueAndInvalidOrAmbiguousBoundsCannotBeTargeted() {
        val consensus = TemporalScreenRecognitionConsensus(windowSize = 1)
        val candidates = listOf(
            ScreenTextCandidate(
                ScreenControlTarget.MOVE_TOOL,
                "move",
                ScreenBoundingBox(10, 10, 40, 30)
            ),
            ScreenTextCandidate(
                ScreenControlTarget.MOVE_TOOL,
                "move",
                ScreenBoundingBox(50, 10, 80, 30)
            )
        )

        assertTrue(consensus.observe(candidates).none { it.unique })
        assertFalse(ScreenBoundingBox(-1, 0, 10, 10).isValidFor(100, 100))
        assertFalse(ScreenBoundingBox(5, 5, 101, 10).isValidFor(100, 100))
    }

    @Test
    fun evidenceCodecPreservesBoundsAndRejectsMalformedRecords() {
        val evidence = ScreenControlEvidence(
            target = ScreenControlTarget.RIGHT_ARM,
            confidence = 0.75f,
            unique = true,
            visible = true,
            boundingBox = ScreenBoundingBox(1, 2, 3, 4),
            scoreKind = RecognitionScoreKind.TEMPORAL_STABILITY
        )

        assertEquals(listOf(evidence), ScreenRecognitionCodec.decode(ScreenRecognitionCodec.encode(listOf(evidence))))
        assertTrue(ScreenRecognitionCodec.decode("not-json").isEmpty())
    }

    @Test
    fun formattedResultsIdentifyTemporalStabilityAndPixelBounds() {
        val evidence = ScreenControlEvidence(
            target = ScreenControlTarget.TURN_TOOL,
            confidence = 0.67f,
            unique = false,
            visible = true,
            boundingBox = ScreenBoundingBox(10, 20, 40, 50)
        )

        assertEquals(
            "TURN_TOOL - stability 67% - box [10,20,40,50] (ambiguous)",
            evidence.toDisplaySummary()
        )
    }

    @Test
    fun recognitionImageSizeStaysWithinMemoryBoundWithoutChangingSmallFrames() {
        assertEquals(
            ScreenRecognitionImageSize(1080, 1920),
            ScreenRecognitionImageSize.fitWithin(1080, 1920, 3_000_000)
        )
        val reduced = ScreenRecognitionImageSize.fitWithin(2160, 3840, 3_000_000)
        assertTrue(reduced.width.toLong() * reduced.height <= 3_000_000)
        assertTrue(reduced.width < 2160)
        assertTrue(reduced.height < 3840)
    }

    @Test
    fun resizedOcrBoxesMapBackToOriginalFramePixels() {
        val imageSize = ScreenRecognitionImageSize(1000, 1500)
        assertEquals(
            ScreenBoundingBox(199, 299, 600, 900),
            imageSize.toFrameBounds(
                ScreenBoundingBox(100, 150, 300, 450),
                frameWidth = 1999,
                frameHeight = 2999
            )
        )
    }

    @Test
    fun captureAndLayoutPolicyRejectsRevokedStaleOrRotatedFrames() {
        assertTrue(ScreenRecognitionPolicy.mayProcessFrame(true, true, true))
        assertFalse(ScreenRecognitionPolicy.mayProcessFrame(false, true, true))
        assertFalse(ScreenRecognitionPolicy.mayProcessFrame(true, false, true))
        assertFalse(ScreenRecognitionPolicy.mayProcessFrame(true, true, false))

        assertTrue(ScreenRecognitionPolicy.layoutMatches(1080, 2400, 0, 1080, 2400, 0))
        assertFalse(ScreenRecognitionPolicy.layoutMatches(2400, 1080, 1, 1080, 2400, 0))
        assertTrue(ScreenRecognitionPolicy.isLayoutObservationFresh(9_000, 10_000))
        assertFalse(ScreenRecognitionPolicy.isLayoutObservationFresh(1_000, 10_000))
    }
}
