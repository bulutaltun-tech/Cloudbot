package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test

class YoloDecoderTest {
    @Test fun unpadsLandscapeAndRejectsPadding() {
        val t=YoloLetterbox(1280,640)
        assertEquals(160,t.top)
        assertEquals(Region(320,160,160,80),t.box(200f,260f,80f,40f))
        assertNull(t.box(100f,30f,20f,20f))
        assertNull(t.box(Float.NaN,320f,10f,10f))
    }
    @Test fun classChannelsWithoutObjectnessAndDuplicates() {
        val r=Array(7) { FloatArray(4) }
        listOf(100f,101f,300f,400f).forEachIndexed { i,v -> r[0][i]=v }
        for(i in 0..3) { r[1][i]=320f;r[2][i]=40f;r[3][i]=40f }
        r[5][0]=.9f;r[5][1]=.8f;r[6][2]=.7f;r[4][3]=.4f
        val result=YoloDecoder.decode(r,YoloLetterbox(640,640),3)
        assertEquals(listOf(1,2),result.map { it.classId })
        assertEquals(2,result.size)
    }
    @Test fun invalidShapeRejected() {
        try { YoloDecoder.decode(Array(5) { FloatArray(1) },YoloLetterbox(640,640),3);fail() }
        catch(_:IllegalArgumentException) {}
    }
}
