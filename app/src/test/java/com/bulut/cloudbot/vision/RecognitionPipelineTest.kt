package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test

class RecognitionPipelineTest {
    private fun match(x: Int,y: Int,w: Int,h: Int,score: Double = .95) =
        VisionMatch(Region(x,y,w,h),score,.97,1.0,x+w/2f,y+h/2f)

    @Test fun multipleInstancesRemainButScaleVariantsMerge() {
        val original = match(20,30,40,40)
        val duplicate = match(17,27,46,46,.96)
        val other = match(80,30,40,40)
        val kept = suppressDuplicates(listOf(original,other,duplicate))
        assertEquals(listOf(duplicate,other),kept)
        assertTrue(overlappingIdentities(listOf(original,duplicate)))
        assertFalse(overlappingIdentities(listOf(original,other)))
    }

    @Test fun nonOverlappingAndTouchingBoxesAreDifferent() {
        assertFalse(sameObject(Region(0,0,20,20),Region(20,0,20,20)))
        assertFalse(sameObject(Region(0,0,20,20),Region(0,0,0,0)))
        assertTrue(sameObject(Region(10,10,20,20),Region(5,5,30,30)))
    }

    @Test fun calibrationUsesSimilarAspectOnly() {
        val source = ReferenceCalibration(2000,1000)
        assertEquals(.75,source.scales(1500,750)[1],.0001)
        assertEquals(listOf(.85,1.0,1.15),source.scales(1000,2000))
        assertEquals(listOf(.85,1.0,1.15),ReferenceCalibration(0,0).scales(1000,2000))
        assertTrue(source.scales(4000,2000).all { it in .5..2.0 })
        assertFalse(ReferenceCalibration(8192,8192).valid())
    }

    @Test fun constrainedReferenceCropRejectsOversizeAndOutside() {
        assertTrue(validReferenceCrop(Region(100,100,200,200),2000,1000))
        assertFalse(validReferenceCrop(Region(100,100,800,800),2000,1000))
        assertFalse(validReferenceCrop(Region(1990,100,40,40),2000,1000))
        assertFalse(validReferenceCrop(Region(0,0,15,20),2000,1000))
    }

    @Test fun ocrOnlyReturnsNumericCandidatesNotArbitraryText() {
        assertEquals("02:17",numericOcrValue(" 02:17 "))
        assertEquals("12/100",numericOcrValue("12/100"))
        assertEquals("1.234",numericOcrValue("1.234"))
        assertNull(numericOcrValue("Player 123"))
        assertNull(numericOcrValue("1234567890123456789"))
        assertNull(numericOcrValue("12::34"))
    }

    @Test fun highShapeWrongColorDoesNotBecomeRecognized() {
        val ref = VisualReference("sample","Reference")
        val wrong = match(0,0,20,20).copy(shapeScore=.99,hsvScore=.70)
        assertEquals(RecognitionStatus.UNKNOWN,observe(ref,VisionResult(wrong,10)).status)
        assertEquals(RecognitionStatus.UNAVAILABLE,observe(ref,VisionResult(wrong,10,VisionFailure.STALE)).status)
    }
}
