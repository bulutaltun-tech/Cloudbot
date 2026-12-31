package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test

class VisualReferenceTest {
    private val ref = VisualReference("sample","Sample label")
    private val match = VisionMatch(Region(2,4,24,24),.95,.96,1.0,14f,16f)

    @Test fun stableIdentityAndSeparation() {
        assertEquals(ref.id,VisualReference("sample","Sample label").id)
        assertNotEquals(ref.id,VisualReference("sample","Other label").id)
        assertNotEquals(ref.id,VisualReference("other","Sample label").id)
        assertTrue(ref.id.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun candidateOnlyAboveBothThresholds() {
        assertEquals(RecognitionStatus.MATCHED,observe(ref,VisionResult(match,12)).status)
        assertEquals(RecognitionStatus.UNKNOWN,observe(ref,VisionResult(match.copy(hsvScore = .91),12)).status)
        assertEquals(RecognitionStatus.UNKNOWN,observe(ref,VisionResult(match.copy(shapeScore = .89),12)).status)
        assertNull(observe(ref,VisionResult(match.copy(shapeScore = Double.NaN),12)).match)
        assertNull(observe(ref,VisionResult(null,12)).match)
    }

    @Test fun staleAndFailureRejectEvenHighScores() {
        val result = observe(ref,VisionResult(match,12,VisionFailure.STALE))
        assertEquals(RecognitionStatus.UNAVAILABLE,result.status)
        assertNull(result.match)
    }

    @Test(expected = IllegalArgumentException::class) fun rejectInvalidModuleIdentity() {
        VisualReference("../invalid","Sample")
    }
}
