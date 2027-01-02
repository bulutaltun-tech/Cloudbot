package com.bulut.cloudbot.automation

import com.bulut.cloudbot.vision.*
import org.junit.Assert.*
import org.junit.Test

class GoldPurchaseTest {
    private fun text(t:String,r:Region=Region(120,100,200,30)):SceneObject {
        val l=ActionText.resolve(t) ?: error("Unknown token")
        return SceneObject(l.kind,l.id,l.name,r,0f,0f,.80,ObjectEvidence.CATALOG_LABEL)
    }
    private fun icon(id:String,r:Region=Region(430,420,70,70),kind:ObjectKind=ObjectKind.CROP)=
        SceneObject(kind,id,id,r,0f,0f,.95,ObjectEvidence.RF_DETR_CANDIDATE,detectorClass=id)
    private fun name(id:String,r:Region=Region(420,370,100,25),kind:ObjectKind=ObjectKind.CROP)=
        SceneObject(kind,id,id,r,0f,0f,.80,ObjectEvidence.CATALOG_LABEL)
    private val offer=Region(420,530,160,35)
    private val crops=setOf("wheat")
    private val ids=setOf("wheat","chicken_feed","bread")
    private fun before(stock:Int=0,price:Int=10,balance:Int=100)=listOf(
        text("Roadside shop"),text("Coins: $balance",Region(750,100,120,30)),
        icon("rss-filled-crate",Region(360,320,280,300),ObjectKind.DETECTED_UNKNOWN),
        icon("wheat"),name("wheat"),text("Stock: $stock",Region(420,500,100,25)),text("Buy 2 for $price coins",offer))
    private fun propose(o:List<SceneObject>)=GoldPurchase.propose(o,1000,1000,crops,emptyMap(),ids)
    @Test fun onlyExplicitCoinsAndNeededStock() {
        val plan=propose(before())!!
        assertEquals(FarmGoal.BUY,plan.goal);assertEquals("wheat",plan.item)
        assertEquals(GoldQuote(2,10,100,0),plan.purchase);assertTrue(plan.targetLimits())
        assertNull(propose(before(stock=1)))
        assertNull(propose(before(balance=9)))
        assertNull(propose(before().dropLast(1)))
        assertNull(propose(before()+text("Buy 2 for 2 diamonds")))
        assertNull(propose(before()+text("Buy now")))
        assertNull(propose(before()+text("Coins: 101")))
        assertNull(propose(before().filterNot { it.evidence==ObjectEvidence.CATALOG_LABEL && it.id=="wheat" }))
        assertFalse(plan.copy(goal=FarmGoal.SELL).targetLimits())
        assertFalse(plan.copy(purchase=null).targetLimits())
        assertTrue(TaskPolicy.permits(FarmTask.RESTOCK,plan,"crop",false))
    }
    @Test fun goldAndStockMustBothConfirm() {
        val plan=propose(before())!!
        val after=listOf(text("Roadside shop"),icon("wheat"),name("wheat"),text("Coins: 90"),text("Stock: 2"))
        assertTrue(GoldPurchase.verified(plan,after))
        assertFalse(GoldPurchase.verified(plan,after.dropLast(1)+text("Stock: 1")))
        assertFalse(GoldPurchase.verified(plan,after+text("Buy 2 for 10 coins")))
        assertFalse(GoldPurchase.verified(plan,after+text("Real money")))
        assertFalse(plan.agrees(plan.copy(purchase=GoldQuote(2,11,100,0))))
    }
    @Test fun learnedOrBarePriceNeverAuthorizesPurchase() {
        assertNull(ActionText.resolve("100"))
        assertEquals("ui:blocked",ActionText.resolve("Buy for 10")?.id)
        assertEquals("ui:offer:2:10",ActionText.resolve("2 adet 10 altına satın al")?.id)
        assertEquals("ui:blocked",ActionText.resolve("10 elmas")?.id)
        assertEquals("ui:blocked",ActionText.resolve("10 $")?.id)
        assertEquals("ui:offer:3:27",ActionText.resolve("3 adet 27 altına satın al")?.id)
        assertEquals("ui:blocked",ActionText.resolve("Google Play payment")?.id)
    }
    @Test fun explicitOrderReadinessAndOutcomeRequired() {
        val initial=listOf(text("Truck orders"),text("Send truck",offer))
        fun actions(o:List<SceneObject>)=VisibleRoutine.propose(o,1000,1000,ids,emptyMap()){emptyMap()}
        assertTrue(actions(initial).isEmpty())
        val ready=initial+text("Order ready")
        assertEquals(FarmTask.TRUCK,actions(ready).single().first)
        assertTrue(actions(ready+text("Buy for 3 diamonds")).isEmpty())
        assertFalse(VisibleRoutine.verified(FarmTask.TRUCK,ready))
        assertTrue(VisibleRoutine.verified(FarmTask.TRUCK,listOf(text("Truck sent"))))
        val boat=listOf(text("Boat orders"),text("Send boat",offer),text("Boat ready"))
        assertEquals(FarmTask.BOAT_SEND,actions(boat).single().first)
    }
    @Test fun recipeRequiresVerifiedIngredients() {
        val scene=listOf(text("Production"),text("Start production",offer),icon("bread",kind=ObjectKind.PRODUCT),name("bread",kind=ObjectKind.PRODUCT))
        fun plans(stock:Map<String,Int>)=VisibleRoutine.propose(scene,1000,1000,ids,stock){id -> if(id=="bread")mapOf("wheat" to 2) else emptyMap()}
        assertTrue(plans(emptyMap()).isEmpty())
        assertTrue(plans(mapOf("wheat" to 1)).isEmpty())
        assertEquals(FarmTask.PRODUCE,plans(mapOf("wheat" to 2)).single().first)
    }
}
