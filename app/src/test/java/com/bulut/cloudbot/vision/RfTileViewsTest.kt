package com.bulut.cloudbot.vision
import org.junit.Assert.*
import org.junit.Test
class RfTileViewsTest {
    @Test fun overlappingViewsMapBackAndRejectClipping() {
        val r=RfTileViews.regions(2400,1200).last()
        assertEquals(Region(960,480,1440,720),r)
        val local=RfDetection(1,.95f,Region(100,100,50,30))
        val mapped=RfTileViews.remap(local,r,2400,1200)!!
        assertEquals(Region(1060,580,50,30),mapped.bounds)
        assertNull(RfTileViews.remap(local.copy(bounds=Region(0,50,50,30)),r,2400,1200))
        assertEquals(listOf(mapped),RfTileViews.merge(listOf(mapped,mapped.copy(score=.85f))))
    }
}
