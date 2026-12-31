package com.bulut.cloudbot.knowledge

import org.junit.Assert.*
import org.junit.Test

class InventoryModelTest {
    private val needs = listOf(CatalogIngredient("wheat",3,"fixture"))
    @Test fun absentAndExpiredAreUnknownNotZero() {
        val now = 600_000L
        assertEquals(IngredientState.UNKNOWN,InventoryAssessment.assess(needs,emptyMap(),now).single().state)
        assertEquals(IngredientState.UNKNOWN,InventoryAssessment.assess(needs,mapOf("wheat" to InventoryObservation("wheat",9,1)),now).single().state)
        assertEquals(IngredientState.UNKNOWN,InventoryAssessment.assess(needs,mapOf("wheat" to InventoryObservation("wheat",9,now+1)),now).single().state)
    }
    @Test fun zeroIsKnownAndDistinguishedFromEnough() {
        val now = 600_000L
        fun assess(amount: Int) = InventoryAssessment.assess(needs,mapOf("wheat" to InventoryObservation("wheat",amount,now)),now).single()
        assertEquals(IngredientState.SHORTAGE,assess(0).state)
        assertEquals(0,assess(0).observed)
        assertEquals(IngredientState.SUFFICIENT,assess(3).state)
    }
    @Test(expected=IllegalArgumentException::class)
    fun negativeInventoryRejected() { InventoryObservation("wheat",-1,1) }
}
