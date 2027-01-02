package com.bulut.cloudbot.automation

import com.bulut.cloudbot.vision.*

/** Navigation only opens known read-only views or dismisses a confirmed in-game view.
 * Never a payment, order submission, or a general-purpose tap. */
internal object Navigation {
    private val anchors=setOf("house","barn","silo","truck","orderboard","rss","rss-sold","chicken-coop")
    private val opens=setOf("orderboard","barn","silo","rss")
    private val picker=setOf("field-tool-seed","field-tool-foice","harvest-tool")
    private fun rf(o:SceneObject)=o.evidence==ObjectEvidence.RF_DETR_CANDIDATE && o.confidence>=.80
    fun farmAnchors(objects:List<SceneObject>)=objects.filter { rf(it) && it.detectorClass in anchors }.map { it.detectorClass }.distinct().size>=2
    fun farmContext(objects:List<SceneObject>)=farmAnchors(objects) && !modal(objects) && !GoldPurchase.flagged(objects)
    fun harvestPicker(objects:List<SceneObject>)=objects.any { rf(it) && it.detectorClass in setOf("field-tool-foice","harvest-tool") }
    fun fieldPicker(objects:List<SceneObject>)=objects.any { rf(it) && it.detectorClass in picker }
    fun nonFieldModal(objects:List<SceneObject>)=objects.any { rf(it) && it.detectorClass=="close-button" } ||
        listOf("shop","truck","boat","animal","production").any { GoldPurchase.semantic(objects,"context:"+it).isNotEmpty() } ||
        objects.any { it.id?.startsWith("visual:stock-header:")==true || (rf(it) && it.detectorClass in setOf("rss-empty-crate","rss-filled-crate","rss-sold-crate")) }
    fun modal(objects:List<SceneObject>)=fieldPicker(objects) || nonFieldModal(objects)
    fun harvestBlocked(objects:List<SceneObject>)=GoldPurchase.flagged(objects) ||
        GoldPurchase.semantic(objects,"offer:").isNotEmpty() || nonFieldModal(objects) ||
        objects.any { rf(it) && it.detectorClass=="field-tool-seed" }
    private fun overlaps(a:Region,b:Region)=a.x<b.x+b.width && b.x<a.x+a.width && a.y<b.y+b.height && b.y<a.y+a.height
    fun intersectsStructure(objects:List<SceneObject>,r:Region)=objects.any { rf(it) && (it.detectorClass in anchors || it.kind==ObjectKind.MACHINE) && overlaps(it.bounds,r) }
    private fun close(objects:List<SceneObject>,w:Int,h:Int)=objects.filter { rf(it) && it.detectorClass=="close-button" &&
        it.bounds.x>w/2 && it.bounds.y<h/3 }.singleOrNull()
    private fun knownView(objects:List<SceneObject>)=objects.any { it.id?.startsWith("visual:stock-header:")==true } ||
        listOf("truck","boat","animal","production","shop").any { GoldPurchase.semantic(objects,"context:"+it).size==1 } ||
        objects.count { rf(it) && it.detectorClass in setOf("rss-empty-crate","rss-filled-crate","rss-sold-crate") }>=2
    fun permits(plan:AgentPlan)=plan.goal==FarmGoal.NAVIGATE && plan.gesture=="TAP" && plan.item.isBlank() &&
        plan.expected in setOf("inspect view","return to farm") && (plan.evidence=="close view" || plan.evidence.removePrefix("inspect ") in opens) && plan.targetLimits()
    fun propose(objects:List<SceneObject>,w:Int,h:Int,ownedView:Boolean):List<AgentPlan> {
        if(GoldPurchase.flagged(objects) || GoldPurchase.semantic(objects,"offer:").isNotEmpty() || fieldPicker(objects))return emptyList()
        if(knownView(objects) || ownedView && modal(objects)) {
            val c=close(objects,w,h) ?: return emptyList()
            val b=BuiltInReflex.box(c.bounds,w,h) ?: return emptyList()
            return listOf(AgentPlan(FarmGoal.NAVIGATE,"TAP",b,null,"","close view","return to farm")).filter(::permits)
        }
        if(!farmContext(objects))return emptyList()
        return objects.filter { rf(it) && it.confidence>=.85 && it.detectorClass in opens }.mapNotNull { o ->
            if(objects.any { it.id?.startsWith(NEGATIVE_PREFIX)==true && sameObject(it.bounds,o.bounds) })return@mapNotNull null
            val b=BuiltInReflex.box(o.bounds,w,h) ?: return@mapNotNull null
            AgentPlan(FarmGoal.NAVIGATE,"TAP",b,null,"","inspect "+o.detectorClass,"inspect view").takeIf(::permits)
        }.distinctBy { it.evidence }
    }
    fun verified(plan:AgentPlan,objects:List<SceneObject>,w:Int,h:Int,screenDiff:Double):Boolean {
        if(!permits(plan) || GoldPurchase.flagged(objects) || screenDiff<4.0)return false
        return if(plan.evidence=="close view") farmContext(objects) && close(objects,w,h)==null
        else {
            if(fieldPicker(objects))return false
            val expected=when(plan.evidence) {
                "inspect orderboard" -> GoldPurchase.semantic(objects,"context:truck").size==1
                "inspect barn" -> objects.count { it.id=="visual:stock-header:barn" }==1
                "inspect silo" -> objects.count { it.id=="visual:stock-header:silo" }==1
                "inspect rss" -> GoldPurchase.semantic(objects,"context:shop").size==1 ||
                    objects.count { rf(it) && it.detectorClass in setOf("rss-empty-crate","rss-filled-crate","rss-sold-crate") }>=2
                else -> false
            }
            expected || (close(objects,w,h)!=null && (knownView(objects) || !farmContext(objects)))
        }
    }
}
