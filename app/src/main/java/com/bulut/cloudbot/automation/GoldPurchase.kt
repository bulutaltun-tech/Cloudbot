package com.bulut.cloudbot.automation

import com.bulut.cloudbot.vision.*

/** Only an explicitly gold-denominated, item-bound offer can authorize a purchase.
 * Currency icon, generic "buy", price alone, or taught coordinates are not sufficient. */
data class GoldQuote(val quantity:Int,val price:Int,val balance:Int,val stock:Int) {
    fun valid()=quantity in 1..10 && price in 1..1_000_000 && balance>=price &&
        stock in 0..1_000_000-quantity
}
internal object GoldPurchase {
    private fun rf(o:SceneObject)=o.evidence==ObjectEvidence.RF_DETR_CANDIDATE && o.confidence>=.85
    internal fun semantic(objects:List<SceneObject>,prefix:String)=objects.filter {
        it.evidence==ObjectEvidence.CATALOG_LABEL && it.id?.startsWith("ui:"+prefix)==true }
    internal fun flagged(objects:List<SceneObject>)=semantic(objects,"blocked").isNotEmpty()
    internal fun value(objects:List<SceneObject>,prefix:String)=semantic(objects,prefix).singleOrNull()?.id?.substringAfterLast(':')?.toIntOrNull()
    internal fun item(objects:List<SceneObject>,allowed:Set<String>,within:Region?=null):String? {
        val names=objects.filter { it.evidence==ObjectEvidence.CATALOG_LABEL && it.id in allowed &&
            (within==null || BuiltInReflex.contains(within,it.bounds)) }.mapNotNull { it.id }.distinct()
        val icons=objects.filter { rf(it) && it.id in allowed && it.kind in setOf(ObjectKind.CROP,ObjectKind.PRODUCT) &&
            it.detectorClass?.startsWith("crop-")==false && (within==null || BuiltInReflex.contains(within,it.bounds)) }.mapNotNull { it.id }.distinct()
        return names.singleOrNull()?.takeIf { it==icons.singleOrNull() }
    }
    fun propose(objects:List<SceneObject>,w:Int,h:Int,crops:Set<String>,needed:Map<String,Int>,allowed:Set<String>):AgentPlan? {
        if(flagged(objects) || semantic(objects,"context:shop").size!=1)return null
        val offer=semantic(objects,"offer:").singleOrNull() ?: return null
        val parts=offer.id!!.split(':');if(parts.size!=4)return null
        val qty=parts[2].toIntOrNull() ?: return null
        val price=parts[3].toIntOrNull() ?: return null
        val balance=value(objects,"coins:") ?: return null
        val stock=value(objects,"stock:") ?: return null
        val crate=objects.filter { rf(it) && it.detectorClass=="rss-filled-crate" &&
            BuiltInReflex.contains(it.bounds,offer.bounds) }.singleOrNull() ?: return null
        if(!BuiltInReflex.contains(crate.bounds,semantic(objects,"stock:").single().bounds) ||
            BuiltInReflex.contains(crate.bounds,semantic(objects,"coins:").single().bounds))return null
        val id=item(objects,allowed,crate.bounds) ?: return null
        val deficit=if(id in crops && stock==0) maxOf(1,needed[id] ?: 0) else ((needed[id] ?: 0)-stock).coerceAtLeast(0)
        if(deficit==0)return null
        val q=GoldQuote(qty,price,balance,stock)
        if(!q.valid())return null
        val b=BuiltInReflex.box(offer.bounds,w,h) ?: return null
        if(objects.any { it.id?.startsWith(NEGATIVE_PREFIX)==true && sameObject(it.bounds,offer.bounds) })return null
        return AgentPlan(FarmGoal.BUY,"TAP",b,null,id,"coin restock","coin balance and stock verified",purchase=q).takeIf { it.targetLimits() }
    }
    fun verified(plan:AgentPlan,objects:List<SceneObject>):Boolean {
        val q=plan.purchase ?: return false
        if(!q.valid() || flagged(objects) || semantic(objects,"context:shop").size!=1)return false
        return item(objects,setOf(plan.item))==plan.item && value(objects,"coins:")==q.balance-q.price &&
            value(objects,"stock:")==q.stock+q.quantity && semantic(objects,"offer:").isEmpty()
    }
}

/** New explicit screen affordances complement existing taught visual transitions.
 * Generic animals, buildings and order boards alone are not proof of readiness. */
internal object VisibleRoutine {
    private data class Rule(val task:FarmTask,val token:String,val context:String,val cue:String)
    private val rules=listOf(
        Rule(FarmTask.ANIMAL_COLLECT,"animal_collect","animal","cow milk"),
        Rule(FarmTask.FEED,"feed","animal","farm animal feed"),
        Rule(FarmTask.MACHINE_COLLECT,"machine_collect","production","machine product"),
        Rule(FarmTask.PRODUCE,"produce","production","machine recipe"),
        Rule(FarmTask.TRUCK,"truck","truck","truck order"),
        Rule(FarmTask.BOAT_CRATE,"boat_crate","boat","boat crate"),
        Rule(FarmTask.BOAT_SEND,"boat_send","boat","send boat"))
    fun propose(objects:List<SceneObject>,w:Int,h:Int,
                items:Set<String>,stock:Map<String,Int>,ingredients:(String)->Map<String,Int>):List<Pair<FarmTask,AgentPlan>> {
        if(GoldPurchase.flagged(objects) || GoldPurchase.semantic(objects,"offer:").isNotEmpty())return emptyList()
        return rules.mapNotNull { r ->
            if(GoldPurchase.semantic(objects,"context:"+r.context).size!=1 || GoldPurchase.semantic(objects,"done:"+r.token).isNotEmpty())return@mapNotNull null
            val action=GoldPurchase.semantic(objects,"act:"+r.token).singleOrNull() ?: return@mapNotNull null
            val id=GoldPurchase.item(objects,items).orEmpty()
            // Inputs must be explicit; never infer that a blank queue or ordinary machine is ready.
            if(r.task==FarmTask.PRODUCE) {
                val req=ingredients(id)
                if(id.isBlank() || req.isEmpty() || req.any { (k,n) -> (stock[k] ?: -1)<n })return@mapNotNull null
            }
            if(r.task==FarmTask.FEED && (!id.endsWith("_feed") || (stock[id] ?: 0)<1))return@mapNotNull null
            if(r.task in setOf(FarmTask.TRUCK,FarmTask.BOAT_CRATE,FarmTask.BOAT_SEND) &&
                GoldPurchase.semantic(objects,"ready:"+r.token).size!=1)return@mapNotNull null
            if(r.task==FarmTask.BOAT_CRATE) {
                val required=GoldPurchase.value(objects,"required:") ?: return@mapNotNull null
                val available=GoldPurchase.value(objects,"stock:") ?: return@mapNotNull null
                if(id.isBlank() || available<required)return@mapNotNull null
            }
            if(r.task==FarmTask.ANIMAL_COLLECT && objects.none { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE && it.confidence>=.85 &&
                it.detectorClass in setOf("milk-collector","bacon-collector","wool-collector","pig-ready") })return@mapNotNull null
            if(r.task==FarmTask.MACHINE_COLLECT && objects.none { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE && it.confidence>=.85 && it.kind==ObjectKind.MACHINE })return@mapNotNull null
            if(objects.any { it.id?.startsWith(NEGATIVE_PREFIX)==true && sameObject(it.bounds,action.bounds) })return@mapNotNull null
            val b=BuiltInReflex.box(action.bounds,w,h) ?: return@mapNotNull null
            val plan=AgentPlan(r.task.goal,"TAP",b,null,id,r.cue,"visible "+r.token+" outcome")
            if(plan.targetLimits())r.task to plan else null
        }
    }
    fun verified(task:FarmTask,objects:List<SceneObject>):Boolean {
        val rule=rules.firstOrNull { it.task==task } ?: return false
        return !GoldPurchase.flagged(objects) && GoldPurchase.semantic(objects,"done:"+rule.token).size==1 &&
            GoldPurchase.semantic(objects,"act:"+rule.token).isEmpty()
    }
}
