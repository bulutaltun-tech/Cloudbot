package com.bulut.cloudbot.knowledge

import org.junit.Assert.assertEquals
import org.junit.Test

class FarmKnowledgeTest {
    private val base = FarmModule("base","Base","Test",10,emptyList(),false,listOf("s"),listOf("a"),listOf("b"))
    private val event = base.copy(id = "event", minFarmLevel = null, requires = listOf("base"), seasonal = true)
    private val catalog = FarmKnowledge("2026-12-31", mapOf("s" to "https://example.org"), listOf(base,event))

    @Test fun levelAloneIsNotAccess() {
        assertEquals(AccessState.UNKNOWN,catalog.access("base",FarmSnapshot(farmLevel = 100)))
    }
    @Test fun lowerLevelLocksPrerequisite() {
        assertEquals(AccessState.LOCKED,catalog.access("event",FarmSnapshot(farmLevel = 5)))
    }
    @Test fun seasonalRequiresObservationAndActiveSeason() {
        val observed = FarmSnapshot(farmLevel = 100, observedAccessible = setOf("base","event"))
        assertEquals(AccessState.UNKNOWN,catalog.access("event",observed))
        assertEquals(AccessState.AVAILABLE,catalog.access("event",observed.copy(activeSeasonal = setOf("event"))))
        assertEquals(AccessState.LOCKED,catalog.access("event",observed.copy(observedLocked = setOf("base"))))
    }
    @Test(expected = IllegalArgumentException::class)
    fun cyclicDependenciesRejected() {
        FarmKnowledge("2026-12-31",mapOf("s" to "https://example.org"),listOf(base.copy(requires = listOf("event")),event))
    }
}
