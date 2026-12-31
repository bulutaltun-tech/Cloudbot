package com.bulut.cloudbot.vision
import org.junit.Assert.*
import org.junit.Test

class VisionModelsTest {
    @Test fun regionAndThresholdLimits() {
        assertTrue(MatchOptions(Region(0,0,100,100)).valid(100,100))
        assertFalse(MatchOptions(Region(1,0,100,100)).valid(100,100))
        assertFalse(MatchOptions(Region(0,0,3000,3000)).valid(3000,3000))
        assertFalse(MatchOptions(Region(0,0,100,100),shapeThreshold=Double.NaN).valid(100,100))
        assertFalse(MatchOptions(Region(0,0,100,100),scales=listOf(3.0)).valid(100,100))
    }
    @Test fun hueWrapAndColorContrast() {
        fun hsv(h:Int,s:Int,v:Int)=byteArrayOf(h.toByte(),s.toByte(),v.toByte())
        assertEquals(1.0,hsvSimilarity(hsv(1,255,200),hsv(1,255,200)),.001)
        assertTrue(hsvSimilarity(hsv(179,255,200),hsv(1,255,200)) > .98)
        assertTrue(hsvSimilarity(hsv(0,255,255),hsv(90,255,255)) < .6)
        assertEquals(1.0,hsvSimilarity(hsv(0,0,200),hsv(90,0,200)),.001)
    }
}
