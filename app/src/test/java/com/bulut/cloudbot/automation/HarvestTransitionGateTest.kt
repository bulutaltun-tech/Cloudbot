package com.bulut.cloudbot.automation

import org.junit.Assert.*
import org.junit.Test

class HarvestTransitionGateTest {
    private val source=AgentBox(410,430,455,490)
    private val crop=AgentBox(500,500,550,560)
    @Test fun needsTwoDistinctChanges() {
        assertTrue(HarvestTransitionGate.distinct(source,crop,20.0,10.0))
        assertFalse(HarvestTransitionGate.distinct(source,crop,20.0,0.0))
        assertFalse(HarvestTransitionGate.distinct(source,crop,0.0,20.0))
        assertFalse(HarvestTransitionGate.distinct(source,crop,20.0,Double.NaN))
        assertFalse(HarvestTransitionGate.distinct(source,source,20.0,20.0))
        assertFalse(HarvestTransitionGate.distinct(source,AgentBox(500,500,800,800),20.0,20.0))
    }
}
