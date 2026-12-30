package com.bulut.cloudbot.capture
import org.junit.Assert.*
import org.junit.Test

class CaptureGeometryTest {
    @Test fun mappingIncludesWindowOffsetAndScale() {
        val g = CaptureGeometry(100,200,400,200,200,100)
        assertTrue(g.valid())
        assertEquals(101f,g.toScreen(0f,0f)!!.first,0.01f)
        assertEquals(201f,g.toScreen(0f,0f)!!.second,0.01f)
        assertNull(g.toScreen(200f,0f))
        assertNull(g.toScreen(Float.NaN,0f))
    }
    @Test fun rejectsDistortedOrEmptyGeometry() {
        assertFalse(CaptureGeometry(0,0,200,100,100,100).valid())
        assertFalse(CaptureGeometry(0,0,0,100,100,100).valid())
    }
}
