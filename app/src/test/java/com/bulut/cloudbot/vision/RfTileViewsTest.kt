package com.bulut.cloudbot.vision
import org.junit.Assert.*
import org.junit.Test
class RfTileViewsTest {
    @Test fun detailIsBoundedAndRemembersUsefulTile() {
        assertFalse(RfTileViews.needsDetail(setOf("field-tool-foice","rss")))
        assertFalse(RfTileViews.needsDetail(setOf("harvest-tool")))
        assertTrue(RfTileViews.needsDetail(setOf("rss","orderboard")))
        assertTrue(RfTileViews.needsDetail(setOf("field-tool-seed")))
        assertEquals(2,RfTileViews.nextTile(2,true))
        assertEquals(3,RfTileViews.nextTile(2,false))
        assertEquals(0,RfTileViews.nextTile(3,false))
    }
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
