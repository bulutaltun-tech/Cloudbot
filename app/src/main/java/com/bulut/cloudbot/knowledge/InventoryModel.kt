package com.bulut.cloudbot.knowledge

data class InventoryObservation(val itemId: String,val amount: Int,val observedAt: Long) {
    init { require(itemId.matches(Regex("[a-z][a-z0-9_]*")) && amount in 0..MAX_STOCK && observedAt > 0) }
    companion object { const val MAX_STOCK = 1_000_000 }
}

enum class IngredientState { SUFFICIENT, SHORTAGE, UNKNOWN }
data class IngredientAvailability(val itemId: String,val required: Int,val observed: Int?,val state: IngredientState)

/** A manual snapshot estimates direct ingredient availability only; never authorizes an action. */
object InventoryAssessment {
    const val MAX_AGE_MS = 5*60*1000L
    fun assess(ingredients: List<CatalogIngredient>, inventory: Map<String,InventoryObservation>,
               now: Long): List<IngredientAvailability> = ingredients.map { ingredient ->
        val observation = inventory[ingredient.itemId]
        val amount = observation?.takeIf {
            it.itemId == ingredient.itemId && now >= it.observedAt && now-it.observedAt <= MAX_AGE_MS
        }?.amount
        IngredientAvailability(ingredient.itemId,ingredient.quantity,amount,when {
            amount == null -> IngredientState.UNKNOWN
            amount < ingredient.quantity -> IngredientState.SHORTAGE
            else -> IngredientState.SUFFICIENT
        })
    }
}
