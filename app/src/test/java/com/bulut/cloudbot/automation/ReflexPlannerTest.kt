package com.bulut.cloudbot.automation

import org.junit.Assert.*
import org.junit.Test

class ReflexPlannerTest {
    @Test fun transitionsRequireTargetAndExpectedResult() {
        assertFalse(TransitionGate.distinct(30.0,0.1))
        assertFalse(TransitionGate.distinct(0.0,30.0))
        assertTrue(TransitionGate.distinct(4.0,12.0))
        assertFalse(TransitionGate.matchesResult(8.0,1.0,1.0))
        assertFalse(TransitionGate.matchesResult(2.0,10.0,1.0))
        assertTrue(TransitionGate.matchesResult(2.0,3.0,4.0))
    }
}
