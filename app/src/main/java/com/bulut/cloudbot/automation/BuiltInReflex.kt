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
        return AgentBox((r.x.toLong()*1000/w).toInt(),(r.y.toLong()*1000/h).toInt(),
            (((r.x.toLong()+r.width)*1000+w-1)/w).toInt(),
            (((r.y.toLong()+r.height)*1000+h-1)/h).toInt()).takeIf { it.valid() }
    }
    private fun tile(b:AgentBox)=b.x2-b.x1<=180 && b.y2-b.y1<=220
    private fun negative(objects:List<SceneObject>,r:Region)=objects.any { it.id?.startsWith(NEGATIVE_PREFIX)==true && sameObject(it.bounds,r) }
    private fun control(objects:List<SceneObject>,name:String)=objects.filter { rf(it) && it.detectorClass==name }
    fun open(task:FarmTask,objects:List<SceneObject>,w:Int,h:Int,crops:Set<String>,previous:AgentPlan?=null):AgentPlan? =
        openAll(task,objects,w,h,crops,previous).firstOrNull()
    fun openAll(task:FarmTask,objects:List<SceneObject>,w:Int,h:Int,crops:Set<String>,previous:AgentPlan?=null,
                reject:(String)->Unit={}):List<AgentPlan> {
        if(task !in setOf(FarmTask.PLANT,FarmTask.HARVEST))return emptyList()
        if(GoldPurchase.flagged(objects) || GoldPurchase.semantic(objects,"offer:").isNotEmpty()) { reject("PAYMENT_GUARD");return emptyList() }
        if(Navigation.fieldPicker(objects)) { reject("FIELD_PICKER_ALREADY_OPEN");return emptyList() }
        if(Navigation.nonFieldModal(objects)) { reject("OTHER_VIEW_VISIBLE");return emptyList() }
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
    /** The merged dataset has two sickle labels. Prefer the actual icon; the compact
     * field-tool-foice class is an alternative only when unique and near a ripe cell.
     * An existing open picker is not payment and must not require a new tap. */
    private fun sickles(objects:List<SceneObject>,w:Int,h:Int):List<SceneObject> {
        val icons=control(objects,"harvest-tool")
        val panels=control(objects,"field-tool-foice")
        if(icons.size>1 || panels.size>1)return emptyList()
        if(icons.isNotEmpty())return icons.filter { panels.isEmpty() || contains(panels.single().bounds,it.bounds) }
        return panels.filter { o ->
            val b=box(o.bounds,w,h) ?: return@filter false
            val ratio=o.bounds.width.toDouble()/o.bounds.height
            o.confidence>=.85 && ratio in .65..1.55 && b.x2-b.x1<=110 && b.y2-b.y1<=190
        }
    }
    fun ripeAt(target:AgentBox,objects:List<SceneObject>,w:Int,h:Int):Boolean =
        objects.any { it.fieldState==FieldState.RIPE &&
            (it.evidence==ObjectEvidence.FIELD_PATTERN || rf(it)) &&
            box(it.bounds,w,h)?.let { b -> target.agrees(b) || b.agrees(target) }==true }
    fun resumeHarvest(objects:List<SceneObject>,w:Int,h:Int,previous:AgentPlan?=null,
                      reject:(String)->Unit={}):List<AgentPlan> {
        if(!Navigation.harvestPicker(objects) || Navigation.harvestBlocked(objects))return emptyList()
        val tool=sickles(objects,w,h).singleOrNull() ?: run { reject("SICKLE_NOT_UNIQUE");return emptyList() }
        if(negative(objects,tool.bounds))return emptyList()
        val source=box(tool.bounds,w,h) ?: return emptyList()
        val model=objects.filter { rf(it) && it.fieldState==FieldState.RIPE &&
            it.detectorClass in setOf("field-cell-first-mature","field-cell-mature") }
        val patterns=objects.filter { it.evidence==ObjectEvidence.FIELD_PATTERN && it.fieldState==FieldState.RIPE }
        val grid=if(Navigation.farmAnchors(objects)) patterns.map { it.bounds }.filter { a ->
            // The source itself is independently detected by the trained model; a pair
            // of similarly sized nearby ripe plots plus two captures supports the destination.
            patterns.any { p -> val b=p.bounds
                !sameObject(a,b) && a.width.toDouble()/b.width in .72..1.38 &&
                    a.height.toDouble()/b.height in .72..1.38 &&
                    kotlin.math.abs(cx(a)-cx(b))<=a.width*3.0 &&
                    kotlin.math.abs(cy(a)-cy(b))<=a.height*2.0 &&
                    (kotlin.math.abs(cx(a)-cx(b))>=a.width*.45 || kotlin.math.abs(cy(a)-cy(b))>=a.height*.45)
            }
        } else emptyList()
        val candidates=model+patterns.filter { p -> model.none { sameObject(p.bounds,it.bounds) } &&
            grid.any { sameObject(it,p.bounds) } }
        val plans=candidates.mapNotNull { o ->
            val target=box(o.bounds,w,h)?.takeIf(::tile) ?: return@mapNotNull null
            if(!PickerGate.geometryValid(source,target) || negative(objects,o.bounds) ||
                Navigation.intersectsStructure(objects,o.bounds) ||
                objects.any { it.fieldState in setOf(FieldState.EMPTY,FieldState.PLANTED) &&
                    (rf(it) || it.evidence==ObjectEvidence.FIELD_PATTERN) && sameObject(it.bounds,o.bounds) })return@mapNotNull null
            // Restrict the drag to nearby tiles, never arbitrary screen positions.
            val dx=kotlin.math.abs(source.x-target.x);val dy=kotlin.math.abs(source.y-target.y)
            if(dx>220 || dy>260 || dx+dy>310)return@mapNotNull null
            AgentPlan(FarmGoal.HARVEST,"DRAG",source,target,"","visible sickle","crop harvested","selected field")
                .takeIf { p -> p.targetLimits() && (previous==null || previous.agrees(p)) }
        }.sortedBy { p -> kotlin.math.abs(source.x-p.destination!!.x)+kotlin.math.abs(source.y-p.destination!!.y) }
        if(plans.isEmpty())reject("OPEN_SICKLE_NO_SAFE_RIPE_TARGET")
        return plans.take(12)
    }
    /** Continue an already open seed picker, but only with a recognized individual
     * empty plot, matched positive stock, and a distinct seed icon. */
    fun resumePlant(objects:List<SceneObject>,w:Int,h:Int,stock:Map<String,Int>,crops:Set<String>,
                    previous:AgentPlan?=null):List<AgentPlan> {
        if(GoldPurchase.flagged(objects) || GoldPurchase.semantic(objects,"offer:").isNotEmpty() ||
            Navigation.nonFieldModal(objects) || Navigation.harvestPicker(objects))return emptyList()
        val picker=control(objects,"field-tool-seed").singleOrNull() ?: return emptyList()
        val targets=objects.filter { rf(it) && it.fieldState==FieldState.EMPTY &&
            it.detectorClass in setOf("field-cell-first-empty","field-cell-empty") && it.confidence>=.85 }
        val icons=objects.filter { rf(it) && it.id in crops && (stock[it.id] ?: 0)>0 &&
            it.detectorClass?.startsWith("crop-")==false && contains(picker.bounds,it.bounds) }
        return targets.flatMap { o ->
            val target=box(o.bounds,w,h)?.takeIf(::tile) ?: return@flatMap emptyList()
            if(negative(objects,o.bounds) || Navigation.intersectsStructure(objects,o.bounds) ||
                objects.any { it.fieldState in setOf(FieldState.RIPE,FieldState.PLANTED) &&
                    (rf(it) || it.evidence==ObjectEvidence.FIELD_PATTERN) && sameObject(it.bounds,o.bounds) })return@flatMap emptyList()
            icons.mapNotNull { icon ->
                val source=box(icon.bounds,w,h) ?: return@mapNotNull null
                if(negative(objects,icon.bounds) || !PickerGate.geometryValid(source,target))return@mapNotNull null
                val dx=kotlin.math.abs(source.x-target.x);val dy=kotlin.math.abs(source.y-target.y)
                if(dx>220 || dy>260 || dx+dy>310)return@mapNotNull null
                AgentPlan(FarmGoal.PLANT,"DRAG",source,target,icon.id!!,"visible seed","field planted","selected field")
                    .takeIf { it.targetLimits() && (previous==null || previous.agrees(it)) }
            }
        }.sortedByDescending { stock[it.item] ?: 0 }.take(12)
    }
    /** Stock value is taken only from the visible picker, never an old manual count. */
    fun followup(tap:AgentPlan,objects:List<SceneObject>,w:Int,h:Int,stock:Map<String,Int>,
                 crops:Set<String>,sourceDiff:(AgentBox)->Double):AgentPlan? {
        val target=tap.box ?: return null
        if(GoldPurchase.flagged(objects) || GoldPurchase.semantic(objects,"offer:").isNotEmpty() || Navigation.nonFieldModal(objects))return null
        val planting=tap.goal==FarmGoal.PLANT
        val selected=control(objects,if(planting) "field-cell-first-empty" else "field-cell-first-mature")
        val matched=selected.filter { box(it.bounds,w,h)?.agrees(target)==true }
        if(matched.size>1 || (matched.size==1 && negative(objects,matched.single().bounds)))return null
        if(matched.isEmpty() && (planting || !ripeAt(target,objects,w,h)))return null
        if(!planting && Navigation.harvestBlocked(objects))return null
        val pickers=control(objects,if(planting) "field-tool-seed" else "field-tool-foice")
        if(pickers.size>1 || (planting && pickers.size!=1))return null
        if(objects.any { rf(it) && it.detectorClass=="close-button" })return null
        val picker=pickers.singleOrNull()
        val icons=if(planting) objects.filter { rf(it) && it.id in crops && it.detectorClass?.startsWith("crop-")==false &&
            (stock[it.id] ?: 0)>0 && contains(picker!!.bounds,it.bounds) }
            else sickles(objects,w,h)
        for(icon in icons.sortedWith(compareByDescending<SceneObject> { if(planting) stock[it.id] ?: 0 else 0 }.thenBy {it.bounds.x})) {
            val source=box(icon.bounds,w,h) ?: continue
            if(negative(objects,icon.bounds) || !PickerGate.valid(source,target,sourceDiff(source)))continue
            val plan=AgentPlan(tap.goal,"DRAG",source,target,if(planting) icon.id!! else tap.item,
                if(planting) "visible seed" else "visible sickle",if(planting) "field planted" else "crop harvested","selected field")
            if(plan.targetLimits())return plan
        }
        return null
    }
    fun verified(plan:AgentPlan,objects:List<SceneObject>,w:Int,h:Int,diff:Double,allowPatternOnly:Boolean=false):Boolean {
        val target=plan.destination ?: return false
        if(!diff.isFinite() || diff<8.0)return false
        val planting=plan.goal==FarmGoal.PLANT
        val wanted=if(planting) FieldState.PLANTED else FieldState.EMPTY
        // Positive post-state, not simply disappearance of a detector box.
        if(GoldPurchase.flagged(objects) || GoldPurchase.semantic(objects,"offer:").isNotEmpty() || Navigation.nonFieldModal(objects))return false
        if(planting && Navigation.fieldPicker(objects) || !planting && Navigation.harvestBlocked(objects))return false
        val pattern=objects.filter { it.evidence==ObjectEvidence.FIELD_PATTERN && it.fieldState==wanted &&
            box(it.bounds,w,h)?.agrees(target)==true }
        val targetRegion=learningRegion(target,w,h) ?: return false
        if(pattern.size>1 || negative(objects,targetRegion))return false
        val p=pattern.singleOrNull()?.bounds ?: targetRegion
        if(objects.any { it.evidence==ObjectEvidence.FIELD_PATTERN && it.fieldState!=wanted && it.fieldState!=FieldState.UNKNOWN && sameObject(it.bounds,p) })return false
        return if(planting) objects.none { rf(it) && it.fieldState==FieldState.EMPTY &&
            it.detectorClass!="empty-field" && sameObject(it.bounds,p) } &&
            objects.any { rf(it) && it.id==plan.item && it.detectorClass?.startsWith("crop-")==true && contains(it.bounds,p) } && pattern.size==1
        else if(objects.any { rf(it) && it.fieldState==FieldState.RIPE && sameObject(it.bounds,p) }) false
        else objects.any { rf(it) && it.fieldState==FieldState.EMPTY &&
            (if(it.detectorClass=="empty-field") pattern.size==1 && contains(it.bounds,p) else sameObject(it.bounds,p) && (pattern.size==1 || it.confidence>=.90)) } ||
            (allowPatternOnly && pattern.size==1 && (Navigation.farmAnchors(objects) || Navigation.harvestPicker(objects)))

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
