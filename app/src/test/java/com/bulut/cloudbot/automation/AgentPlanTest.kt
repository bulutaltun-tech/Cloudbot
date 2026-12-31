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
}
