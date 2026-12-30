package com.bulut.cloudbot.overlay

import org.junit.Assert.*
import org.junit.Test

class AutomationControlsTest {
    @Test fun unattachedEngineNeverRuns() {
        val c = AutomationControls()
        assertFalse(c.canStart)
        assertFalse(c.startOrResume())
        assertFalse(c.pause())
        assertFalse(c.stop())
        assertEquals(AutomationControls.State.IDLE,c.state)
    }

    @Test fun successfulCommandsAndRejectedCommands() {
        var accept = false
        val engine = object : AutomationBackend {
            override fun start() = accept
            override fun resume() = accept
            override fun pause() = accept
            override fun stop() = accept
        }
        val c = AutomationControls(engine)
        assertFalse(c.startOrResume())
        assertEquals(AutomationControls.State.IDLE,c.state)
        accept = true
        assertTrue(c.startOrResume())
        assertFalse(c.canStart)
        assertTrue(c.pause())
        accept = false
        assertFalse(c.startOrResume())
        assertEquals(AutomationControls.State.PAUSED,c.state)
        accept = true
        assertTrue(c.startOrResume())
        assertTrue(c.stop())
        assertEquals(AutomationControls.State.IDLE,c.state)
    }
}
