package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test

class HudConsensusTest {
    private fun r(kind: HudKind,value: Long) = HudReading(kind,value,Region(0,0,20,10),.85)
    @Test fun separateFramesConfirmOnlyConsistentFields() {
        val s=HudConsensus()
        val gold=r(HudKind.GOLD,352227)
        val diamond=r(HudKind.DIAMOND,34)
        val level=r(HudKind.LEVEL,72)
        val event=r(HudKind.EVENT,425)
        assertTrue(s.add(100,listOf(gold,diamond,level,event)))
        assertFalse(s.add(100,listOf(gold,diamond,level,event)))
        assertFalse(s.add(99,listOf(gold)))
        assertTrue(s.add(200,listOf(gold,diamond,r(HudKind.LEVEL,71))))
        assertTrue(s.confirmed().isEmpty())
        assertTrue(s.add(300,listOf(gold,diamond,level)))
        assertEquals(listOf(gold,diamond),s.confirmed())
        assertFalse(s.add(400,listOf(event)))
    }
    @Test fun missingIsNotZeroAndOneVoteIsNotConfirmation() {
        val s=HudConsensus()
        assertTrue(s.add(1,listOf(r(HudKind.GOLD,0))))
        assertTrue(s.add(2,emptyList()))
        assertTrue(s.add(3,listOf(r(HudKind.GOLD,0),r(HudKind.EVENT,425))))
        assertEquals(listOf(r(HudKind.GOLD,0)),s.confirmed())
    }
    @Test fun duplicateAndLowConfidenceVotesAreIgnored() {
        val s=HudConsensus()
        val gold=r(HudKind.GOLD,42)
        s.add(1,listOf(gold,gold))
        s.add(2,listOf(gold.copy(confidence=.5)))
        s.add(3,listOf(gold))
        assertTrue(s.confirmed().isEmpty())
    }
}
