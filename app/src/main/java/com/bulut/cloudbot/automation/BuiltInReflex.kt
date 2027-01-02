package com.bulut.cloudbot.automation

import com.bulut.cloudbot.vision.*

/** RF-DETR semantic evidence + an independent OpenCV tile. Never act on an aggregate box.
 * All coordinates are recalculated from the current capture. */
internal object BuiltInReflex {
    private fun rf(o:SceneObject)=o.evidence==ObjectEvidence.RF_DETR_CANDIDATE && o.confidence>=.80
    private fun cx(r:Region)=r.x+r.width/2.0
    private fun cy(r:Region)=r.y+r.height/2.0
    internal fun contains(outer:Region,inner:Region)=cx(inner) in outer.x.toDouble()..(outer.x+outer.width).toDouble() &&
        cy(inner) in outer.y.toDouble()..(outer.y+outer.height).toDouble()
    internal fun box(r:Region,w:Int,h:Int):AgentBox? {
        if(!r.inside(w,h)) return null
        return AgentBox(r.x*1000/w,r.y*1000/h,(r.x+r.width)*1000/w,(r.y+r.height)*1000/h).takeIf { it.valid() }
    }
    private fun tile(b:AgentBox)=b.x2-b.x1<=180 && b.y2-b.y1<=220
    private fun negative(objects:List<SceneObject>,r:Region)=objects.any { it.id?.startsWith(NEGATIVE_PREFIX)==true && sameObject(it.bounds,r) }
    private fun control(objects:List<SceneObject>,name:String)=objects.filter { rf(it) && it.detectorClass==name }
    fun open(task:FarmTask,objects:List<SceneObject>,w:Int,h:Int,crops:Set<String>,previous:AgentPlan?=null):AgentPlan? =
        openAll(task,objects,w,h,crops,previous).firstOrNull()
    fun openAll(task:FarmTask,objects:List<SceneObject>,w:Int,h:Int,crops:Set<String>,previous:AgentPlan?=null,
                reject:(String)->Unit={}):List<AgentPlan> {
        if(task !in setOf(FarmTask.PLANT,FarmTask.HARVEST))return emptyList()
        if(GoldPurchase.flagged(objects) || Navigation.modal(objects)) { reject("MODAL_OR_PAYMENT");return emptyList() }
        val plans=mutableListOf<AgentPlan>()
        val planting=task==FarmTask.PLANT
        val state=if(planting) FieldState.EMPTY else FieldState.RIPE
        val fields=objects.filter { rf(it) && it.fieldState==state && it.detectorClass in
            (if(planting) setOf("empty-field","field-cell-empty") else setOf("field-cell-mature")) }
        val patterns=objects.filter { it.evidence==ObjectEvidence.FIELD_PATTERN && it.fieldState==state }
        // A grid hypothesis can open a picker, not authorize a harvest/plant drag.
        // RF-only fallback is limited to high-confidence individual cells.
        val direct=fields.filter { it.detectorClass!="empty-field" && it.confidence>=.90 }
        val proposals=(direct+patterns.filter { p -> direct.none { sameObject(p.bounds,it.bounds) } })
            .sortedWith(compareByDescending<SceneObject> { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE }
                .thenByDescending { it.confidence }.thenBy { it.bounds.y }.thenBy { it.bounds.x })
        if(proposals.isEmpty())reject("NO_FIELD_CANDIDATE")
        for(o in proposals) {
            val b=box(o.bounds,w,h)?.takeIf(::tile)
            if(b==null) { reject("FIELD_BOX");continue }
            if(negative(objects,o.bounds) || objects.any { rf(it) && it.fieldState!=null && it.fieldState!=state && sameObject(it.bounds,o.bounds) }) { reject("FIELD_CONFLICT");continue }
            val matched=fields.any { if(it.detectorClass=="empty-field") contains(it.bounds,o.bounds) else sameObject(it.bounds,o.bounds) }
            val farm=Navigation.farmContext(objects) ||
                (objects.any { rf(it) && it.kind==ObjectKind.MACHINE && it.confidence>=.90 } &&
                    repeatedFieldPatches(patterns.map { it.bounds }).any { sameObject(it,o.bounds) })
            val crop=objects.filter { rf(it) && it.id in crops && it.detectorClass?.startsWith("crop-")==true &&
                contains(it.bounds,o.bounds) }.mapNotNull { it.id }.distinct()
            if(crop.size>1) { reject("CROP_AMBIGUOUS");continue }
            val item=if(planting) "" else crop.singleOrNull().orEmpty()
            val individuallyDetected=fields.any { it.detectorClass!="empty-field" && it.confidence>=.90 && sameObject(it.bounds,o.bounds) }
            if(Navigation.intersectsStructure(objects,o.bounds) ||
                ((!matched || (!planting && item.isBlank())) && !farm && !individuallyDetected)) {
                reject(if(!matched)"NO_RF_FIELD_OR_FARM_CONTEXT" else "NO_CROP_OR_FARM_CONTEXT");continue
            }
            val probe=!matched || (!planting && item.isBlank())
            val cue=if(planting) "empty field" else if(item.isBlank()) "unidentified ripe field" else "ripe crop"
            val plan=AgentPlan(task.goal,"TAP",b,null,item,cue,if(probe)"open field picker probe" else "open field picker")
            if(plan.targetLimits() && (previous==null || fieldPlanAgrees(previous,plan)))plans.add(plan) else reject("PLAN_BOUNDS_OR_DISAGREEMENT")
            if(plans.size>=32)break
        }
        return plans
    }
    private fun fieldPlanAgrees(previous:AgentPlan,current:AgentPlan):Boolean =
        previous.goal==current.goal && previous.gesture==current.gesture && previous.item==current.item &&
            previous.box?.let { a -> current.box?.let { b ->
                val ra=Region(a.x1,a.y1,a.x2-a.x1,a.y2-a.y1)
                val rb=Region(b.x1,b.y1,b.x2-b.x1,b.y2-b.y1)
                sameObject(ra,rb) && kotlin.math.abs(a.x-b.x)<=minOf(ra.width,rb.width)*.40 &&
                    kotlin.math.abs(a.y-b.y)<=minOf(ra.height,rb.height)*.40
            } }==true
    /** Stock value is taken only from the visible picker, never an old manual count. */
    fun followup(tap:AgentPlan,objects:List<SceneObject>,w:Int,h:Int,stock:Map<String,Int>,
                 crops:Set<String>,sourceDiff:(AgentBox)->Double):AgentPlan? {
        val target=tap.box ?: return null
        if(GoldPurchase.flagged(objects))return null
        val planting=tap.goal==FarmGoal.PLANT
        val selected=control(objects,if(planting) "field-cell-first-empty" else "field-cell-first-mature")
        val matched=selected.filter { box(it.bounds,w,h)?.agrees(target)==true }
        if(matched.size!=1 || negative(objects,matched.single().bounds))return null
        val pickers=control(objects,if(planting) "field-tool-seed" else "field-tool-foice")
        if(pickers.size>1 || (planting && pickers.size!=1))return null
        if(objects.any { rf(it) && it.detectorClass=="close-button" })return null
        val picker=pickers.singleOrNull()
        val icons=if(planting) objects.filter { rf(it) && it.id in crops && it.detectorClass?.startsWith("crop-")==false &&
            (stock[it.id] ?: 0)>0 && contains(picker!!.bounds,it.bounds) }
            else control(objects,"harvest-tool").filter { picker==null || contains(picker.bounds,it.bounds) }.takeIf { it.size==1 }.orEmpty()
        for(icon in icons.sortedWith(compareByDescending<SceneObject> { if(planting) stock[it.id] ?: 0 else 0 }.thenBy {it.bounds.x})) {
            val source=box(icon.bounds,w,h) ?: continue
            if(negative(objects,icon.bounds) || !PickerGate.valid(source,target,sourceDiff(source)))continue
            val plan=AgentPlan(tap.goal,"DRAG",source,target,if(planting) icon.id!! else tap.item,
                if(planting) "visible seed" else "visible sickle",if(planting) "field planted" else "crop harvested","selected field")
            if(plan.targetLimits())return plan
        }
        return null
    }
    fun verified(plan:AgentPlan,objects:List<SceneObject>,w:Int,h:Int,diff:Double):Boolean {
        val target=plan.destination ?: return false
        if(!diff.isFinite() || diff<8.0)return false
        val planting=plan.goal==FarmGoal.PLANT
        val wanted=if(planting) FieldState.PLANTED else FieldState.EMPTY
        // Positive post-state, not simply disappearance of a detector box.
        if(objects.any { rf(it) && it.detectorClass in setOf("field-tool-seed","field-tool-foice","harvest-tool","close-button") })return false
        val pattern=objects.filter { it.evidence==ObjectEvidence.FIELD_PATTERN && it.fieldState==wanted &&
            box(it.bounds,w,h)?.agrees(target)==true }
        val targetRegion=learningRegion(target,w,h) ?: return false
        if(pattern.size>1 || negative(objects,targetRegion))return false
        val p=pattern.singleOrNull()?.bounds ?: targetRegion
        if(objects.any { it.evidence==ObjectEvidence.FIELD_PATTERN && it.fieldState!=wanted && it.fieldState!=FieldState.UNKNOWN && sameObject(it.bounds,p) })return false
        return if(planting) objects.none { rf(it) && it.fieldState==FieldState.EMPTY &&
            it.detectorClass!="empty-field" && sameObject(it.bounds,p) } &&
            objects.any { rf(it) && it.id==plan.item && it.detectorClass?.startsWith("crop-")==true && contains(it.bounds,p) } && pattern.size==1
        else objects.any { rf(it) && it.fieldState==FieldState.EMPTY &&
            (if(it.detectorClass=="empty-field") pattern.size==1 && contains(it.bounds,p) else sameObject(it.bounds,p) && (pattern.size==1 || it.confidence>=.90)) }

    }
}

/** Strict context and one-to-one number association. HUD counters are outside this path. */
internal object VisualStock {
    data class Reading(val context:String,val counts:Map<String,Int>)
    fun read(objects:List<SceneObject>,numbers:List<OcrCandidate>,w:Int,h:Int,items:Set<String>):Reading? {
        val rf=objects.filter { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE && it.confidence>=.80 }
        val picker=rf.filter { it.detectorClass=="field-tool-seed" }.singleOrNull()
        val headers=objects.filter { it.evidence==ObjectEvidence.CATALOG_LABEL &&
            it.id?.startsWith("visual:stock-header:")==true && it.bounds.y in (h/10)..(h/3) &&
            it.bounds.x in (w/5)..(w*4/5) }
        val close=rf.filter { it.detectorClass=="close-button" && it.bounds.y<h/3 && it.bounds.x>w/2 }.singleOrNull()
        val context=if(picker!=null && close==null) "seed-picker" else if(headers.size==1 && close!=null && picker==null) headers.single().id!! else return null
        val icons=rf.filter { it.id in items && it.detectorClass?.startsWith("crop-")==false &&
            it.kind in setOf(ObjectKind.CROP,ObjectKind.PRODUCT) && (if(picker!=null) it.kind==ObjectKind.CROP && BuiltInReflex.contains(picker.bounds,it.bounds)
            else it.bounds.y>headers.single().bounds.y+headers.single().bounds.height && it.bounds.y<h*4/5 && it.bounds.x>w/8 && it.bounds.x<w*7/8) }
        val pairs=icons.map { icon ->
            val b=icon.bounds
            icon to numbers.filter { n ->
                val r=n.bounds;val x=r.x+r.width/2.0;val y=r.y+r.height/2.0
                n.value.matches(Regex("[0-9]{1,6}")) && r.inside(w,h) && r.width<=b.width && r.height<=b.height/2 &&
                    x in (b.x-b.width*.15)..(b.x+b.width*1.15) &&
                    y in (b.y+b.height*.45)..(b.y+b.height*1.4) &&
                    (picker==null || BuiltInReflex.contains(picker.bounds,r))
            }
        }
        val counts=linkedMapOf<String,Int>()
        for((icon,ns) in pairs) {
            val n=ns.singleOrNull() ?: continue
            if(pairs.count { n in it.second }!=1 || icons.count { it.id==icon.id }!=1)continue
            val amount=n.value.toIntOrNull() ?: continue
            counts[icon.id!!]=amount
        }
        return Reading(context,counts).takeIf { counts.isNotEmpty() }
    }
    fun consensus(first:Reading?,second:Reading?):Map<String,Int> =
        if(first==null || second==null || first.context!=second.context) emptyMap()
        else first.counts.filter { (id,count) -> second.counts[id]==count }
}
