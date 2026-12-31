package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class FieldEvidenceTest {
    @Test fun mixedColorEvidenceNeverIdentifiesCrop() {
        assertEquals(FieldState.EMPTY,fieldState(.80,.06,.04))
        assertEquals(FieldState.PLANTED,fieldState(.35,.60,.05))
        assertEquals(FieldState.RIPE,fieldState(.08,.04,.80))
        assertEquals(FieldState.UNKNOWN,fieldState(.01,.99,0.0))
        assertEquals(FieldState.UNKNOWN,fieldState(.40,.30,.30))
    }
    @Test fun greenWithoutSoilRimIsNotAField() {
        val w=48; val h=30
        val green=ByteArray(w*h); val soil=ByteArray(w*h)
        val r=Region(4,4,40,22)
        for (y in 0 until r.height) for (x in 0 until r.width) {
            val d=abs((x+.5)/r.width-.5)+abs((y+.5)/r.height-.5)
            if (d<=.28) green[(r.y+y)*w+r.x+x]=255.toByte()
            else if (d<=.48) soil[(r.y+y)*w+r.x+x]=255.toByte()
        }
        assertTrue(plantedCellSupport(soil,green,w,h,r))
        assertFalse(plantedCellSupport(ByteArray(w*h),green,w,h,r))
        assertFalse(plantedCellSupport(soil,ByteArray(w*h),w,h,r))
        assertTrue(splitFieldMask(soil,w,h,listOf(r),green,soil).isEmpty())
    }
}
