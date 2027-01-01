package com.bulut.cloudbot.automation

import com.bulut.cloudbot.capture.CaptureGeometry
import org.junit.Assert.*
import org.junit.Test

class AgentPlanTest {
    private val box=AgentBox(100,200,200,300)
    @Test fun normalizedBoundsAndStableConfirmation() {
        assertTrue(box.valid())
        assertFalse(AgentBox(-1,0,200,200).valid())
        assertFalse(AgentBox(100,100,900,900).valid())
        assertTrue(box.agrees(AgentBox(108,208,208,308)))
        assertFalse(box.agrees(AgentBox(500,200,600,300)))
        val g=CaptureGeometry(10,20,1000,500,1000,500)
        val p=AgentPlan(FarmGoal.HARVEST,"TAP",box,null,"","ripe crop","crop removed")
        val spec=p.spec(g)!!
        assertEquals(160f,spec.x,.01f)
        assertEquals(145f,spec.y,.01f)
        assertFalse(p.agrees(p.copy(goal=FarmGoal.SELL)))
        assertFalse(p.agrees(p.copy(box=AgentBox(500,200,600,300))))
    }
    @Test fun localPixelChangeGate() {
        assertEquals(0.0,AgentFingerprint.difference(intArrayOf(0xff00),intArrayOf(0xff00)),.001)
        assertEquals(255.0,AgentFingerprint.difference(intArrayOf(0),intArrayOf(0xffffff)),.001)
    }
    @Test fun smallTargetPhysicalSizeAndWheatEvidence() {
        val small=AgentBox(100,200,108,208)
        assertTrue(small.valid())
        assertNull(small.screen(CaptureGeometry(0,0,1000,500,1000,500)))
        assertNotNull(small.screen(CaptureGeometry(0,0,3000,1500,3000,1500)))
        assertTrue(WheatCue.supports(IntArray(25){0xffcf32}))
        assertFalse(WheatCue.supports(IntArray(25){0x5eaf37}))
        assertFalse(WheatCue.supports(IntArray(25){0xdedede}))
    }
    @Test fun invalidGesturesAndDestinationsAreBlocked() {
        val source=AgentBox(100,200,200,300)
        val destination=AgentBox(500,200,600,300)
        val g=CaptureGeometry(0,0,2400,1080,2400,1080)
        val p=AgentPlan(FarmGoal.HARVEST,"DRAG",source,destination,"wheat","visible sickle","crop harvested","ripe wheat")
        assertNotNull(p.spec(g))
        assertNull(p.copy(destination=null).spec(g))
        assertNull(p.copy(destination=source).spec(g))
        assertNull(p.copy(gesture="TAP").spec(g))
        assertNull(p.copy(gesture="UNKNOWN").spec(g))
        assertNull(p.copy(destinationEvidence="premium diamond").spec(g))
        assertNull(p.copy(destination=AgentBox(100,100,400,500)).spec(g))
        assertFalse(p.agrees(p.copy(destination=AgentBox(700,200,800,300))))
    }
}
