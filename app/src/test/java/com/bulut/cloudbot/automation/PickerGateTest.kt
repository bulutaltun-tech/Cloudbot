package com.bulut.cloudbot.automation

import org.junit.Assert.*
import org.junit.Test

class PickerGateTest {
    private val crop=AgentBox(500,500,550,560)
    private val sickle=AgentBox(410,430,455,490)
    @Test fun onlyDistinctNewBoundedIcon() {
        assertTrue(PickerGate.valid(sickle,crop,20.0))
        assertFalse(PickerGate.valid(sickle,crop,0.0))
        assertFalse(PickerGate.valid(sickle,crop,Double.NaN))
        assertFalse(PickerGate.valid(crop,crop,20.0))
        assertFalse(PickerGate.valid(AgentBox(400,400,600,600),crop,20.0))
        assertFalse(PickerGate.valid(AgentBox(0,0,10,10),crop,20.0))
        assertFalse(PickerGate.valid(AgentBox(480,480,520,520),crop,20.0))
    }
}
