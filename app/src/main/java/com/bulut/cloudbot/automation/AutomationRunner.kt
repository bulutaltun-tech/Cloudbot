package com.bulut.cloudbot.automation

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.access.CloudAccessService
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.knowledge.InventoryAssessment
import com.bulut.cloudbot.vision.*

/** Scene-driven autonomy; a task exists only for the lifetime of a grounded transaction. */
class AutomationRunner(
    private val app: CloudBotApplication,
    private val canTap: (Float,Float)->Boolean,
    private val changed: (String)->Unit
) {
    companion object { const val GAME_PACKAGE="com.supercell.hayday" }
    private val main=Handler(Looper.getMainLooper())
    private var generation=0L
    private var actions=0
    private var attempt=0
    private var consecutiveRejects=0
    private var lastReject=""
    private var harvestPickerVerified=false
    private var activeTask:FarmTask?=null
    private var pickerItem:String?=null
    private var harvestOpenedAt=0L
    private val worldTracker=WorldTracker()
    private val autonomous=VisualSelector()
    private var activePlan:AgentPlan?=null
    private var activeRoute:OpportunityRoute?=null
    private var dispatchedInTransaction=false
    private var ownedView=false
    private var navigations=0
    private val neededMaterials=linkedMapOf<String,Pair<Int,Long>>()
    private var memoryAction=false
    private var builtinAction=false
    private var lastStock:VisualStock.Reading?=null
    private var lastStockGeometry:com.bulut.cloudbot.capture.CaptureGeometry?=null
    private var lastStockAt=0L
    private val cropIds by lazy { app.farmCatalog?.items.orEmpty().filter { it.kind=="crop" }.map { it.id }.toSet() }
    private val stockIds by lazy { app.farmCatalog?.items.orEmpty().filter { it.kind!="machine" }.map { it.id }.toSet() }
    private fun stockReading(frame:DebugSnapshot)=VisualStock.read(frame.objects,frame.numbers,frame.sourceWidth,frame.sourceHeight,stockIds)
    private fun observeStock(frame:DebugSnapshot):Map<String,Int> {
        val reading=stockReading(frame)
        val now=System.currentTimeMillis()
        val agreed=if(lastStockGeometry==frame.geometry && now-lastStockAt in 0..10_000L)
            VisualStock.consensus(lastStock,reading) else emptyMap()
        lastStock=reading;lastStockGeometry=frame.geometry;lastStockAt=now
        if(agreed.isNotEmpty()) {
            for((id,count) in agreed) {
                val item=app.farmCatalog?.item(id) ?: continue
                runCatching { app.inventory.saveVisual(item,count,now) }.onFailure { app.errors.record(ErrorCode.DECISION_FAILED,it) }
            }
        }
        val stockContext=frame.objects.any { it.detectorClass=="field-tool-seed" || it.id?.startsWith("visual:stock-header:")==true }
        trace("STOCK",if(agreed.isNotEmpty()) "TWO_FRAME_MATCH" else if(reading!=null) "AWAIT_SECOND" else if(stockContext) "NO_CONTEXT_PAIR" else "NOT_APPLICABLE",
            metrics="context=${reading?.context ?: "none"} picker=${frame.objects.count { it.detectorClass=="field-tool-seed" }} headers=${frame.objects.count { it.id?.startsWith("visual:stock-header:")==true }} close=${frame.objects.count { it.detectorClass=="close-button" }} numbers=${frame.numbers.size} pairs=${reading?.counts?.size ?: 0} confirmed=${agreed.size} ids=${agreed.entries.take(8).joinToString(",") { "${it.key}:${it.value}" }}")
        return agreed
    }
    private fun resourcesSafe():Boolean {
        val am=app.getSystemService(android.app.ActivityManager::class.java) ?: return false
        val info=android.app.ActivityManager.MemoryInfo();am.getMemoryInfo(info)
        if(info.lowMemory || info.availMem<768L*1024*1024) return false
        if(android.os.Build.VERSION.SDK_INT>=29) {
            val power=app.getSystemService(android.os.PowerManager::class.java) ?: return false
            if(power.currentThermalStatus>=android.os.PowerManager.THERMAL_STATUS_SEVERE)return false
        }
        return true
    }
    private fun stage(value:ActionStage) { trace("STAGE",value.name,activePlan) }
    private fun clearAction() {
        activeTask=null;activePlan=null;activeRoute=null;dispatchedInTransaction=false
        harvestPickerVerified=false;pickerItem=null;memoryAction=false;builtinAction=false
    }
    private fun recordFailure(dispatched:Boolean=dispatchedInTransaction) {
        val task=activeTask;val plan=activePlan
        if(task!=null && plan!=null) {
            autonomous.failed(task,plan,SystemClock.elapsedRealtime(),dispatched)
            trace("AUTO","OPPORTUNITY_COOLDOWN",plan,"dispatched=$dispatched")
        }
        clearAction()
    }
    private fun recipe(id:String)=app.farmCatalog?.ingredients(id).orEmpty().associate { it.itemId to it.quantity }
    private fun needed(now:Long):Map<String,Int> {
        neededMaterials.entries.removeAll { now-it.value.second !in 0..300_000L }
        return neededMaterials.mapValues { it.value.first }
    }
    private fun observeNeeds(objects:List<SceneObject>,stock:Map<String,Int>,now:Long) {
        val product=GoldPurchase.item(objects,stockIds) ?: return
        if(GoldPurchase.semantic(objects,"context:production").size==1 && GoldPurchase.semantic(objects,"act:produce").size==1) {
            recipe(product).forEach { (id,quantity) ->
                if(stock[id]?.let { it<quantity }==true)neededMaterials[id]=quantity to now
            }
        }
        if(GoldPurchase.semantic(objects,"context:boat").size==1 && GoldPurchase.semantic(objects,"act:boat_crate").size==1) {
            val count=GoldPurchase.value(objects,"stock:");val req=GoldPurchase.value(objects,"required:")
            if(count!=null && req!=null && count<req)neededMaterials[product]=req to now
        }
        while(neededMaterials.size>64)neededMaterials.remove(neededMaterials.keys.first())
    }
    private var index:SceneCatalog.Index?=null
    private var templates=emptyList<SceneTemplate>()
    private var offset=0
    private val frames=mutableSetOf<DebugSnapshot>()
    var running=false
        private set
    private val behavior get()=app.harvestMemory
    private val prefs=app.getSharedPreferences("reflex_agent_history",android.content.Context.MODE_PRIVATE)

    fun start() {
        if(running) return
        if(!app.detectorVision.enabled) { changed("Eğitilmiş görsel motor etkin değil.");return }
        if(CloudAccessService.targetPackage!=GAME_PACKAGE || CloudAccessService.activePackage()!=GAME_PACKAGE) {
            changed("Görev motoru yalnızca Hay Day ekranında başlatılır.");return
        }
        if(!resourcesSafe()) { trace("RESOURCE","START_LIMIT",metrics="freeThresholdMB=768");changed("En az 768 MB boş RAM ve güvenli sıcaklık gerekli.");return }
        running=true;actions=0;attempt=0;consecutiveRejects=0;lastReject="";harvestPickerVerified=false;offset=0
        clearAction();ownedView=false;navigations=0;autonomous.reset();worldTracker.reset();neededMaterials.clear();lastStock=null;lastStockGeometry=null;lastStockAt=0
        val token=++generation
        changed("Refleks görev motoru hazırlanıyor…")
        prepare(token)
        watchdog(token)
    }
    fun stop(message:String="Görev motoru durduruldu.") {
        if(!running) return
        trace("SESSION","STOP",metrics="attempts=$attempt verified=$actions")
        stage(ActionStage.INTERRUPTED);clearAction()
        running=false;generation++
        frames.toList().forEach { it.release() };frames.clear()
        templates.forEach { if(!it.bitmap.isRecycled) it.bitmap.recycle() };templates=emptyList();index=null
        changed(message)
    }
    private fun live(token:Long):Boolean {
        if(!running || generation!=token) return false
        val foreground=CloudAccessService.activePackage()
        val reason=when {
            !CloudAccessService.connected -> "SERVICE_DISCONNECTED"
            CloudAccessService.targetPackage!=GAME_PACKAGE -> "SESSION_LOST"
            foreground==null -> "FOREGROUND_UNAVAILABLE"
            foreground!=GAME_PACKAGE -> "FOREGROUND_CHANGED"
            else -> null
        }
        if(reason!=null) { trace("ACCESS",reason);stop("Dokunma oturumu durdu: $reason");return false }
        return true
    }
    private fun watchdog(token:Long) {
        if(!live(token)) return
        if(!resourcesSafe()) {
            val mem=android.app.ActivityManager.MemoryInfo()
            app.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(mem)
            val thermal=if(android.os.Build.VERSION.SDK_INT>=29) app.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus else null
            trace("RESOURCE","WATCHDOG_STOP",metrics="availableMB=${mem.availMem/1048576} lowMemory=${mem.lowMemory} thermal=$thermal")
            stop("RAM veya sıcaklık sınırı.");return
        }
        main.postDelayed({ watchdog(token) },1000)
    }
    private fun prepare(token:Long) {
        app.visualReferences.worker.execute {
            val built=runCatching { SceneCatalog.index(app) }.getOrNull()
            val hints=mutableListOf<SceneTemplate>()
            val preferred=built?.let { catalog ->
                val scores=catalog.learned.associate { example -> example.reference.id to
                    (if(example.negative) Int.MAX_VALUE else if(example.state==LearningState.RIPE) prefs.getInt("harvest_success_"+example.label.id,0) else 0) }
                catalog.references.sortedByDescending { scores[it.reference.id] ?: -1 }
            }.orEmpty()
            if(built!=null) for(entry in scenePage(preferred,offset)) {
                try { hints.add(SceneTemplate(entry.label,entry.reference,app.visualReferences.load(entry.reference),app.visualReferences.calibration(entry.reference))) }
                catch(e:Exception) { app.errors.record(ErrorCode.REFERENCE_FAILED,e) }
                catch(e:OutOfMemoryError) { app.errors.record(ErrorCode.REFERENCE_FAILED,e);break }
            }
            main.post {
                if(!live(token)) { hints.forEach { it.bitmap.recycle() };return@post }
                if(built==null) { stop("Katalog okunamadı.");return@post }
                templates.forEach { it.bitmap.recycle() };templates=hints;index=built
                cycle(token)
            }
        }
    }
    private fun trace(phase:String, reason:String, plan:AgentPlan?=null, metrics:String="") {
        fun box(b:AgentBox?)=b?.let { "[${it.x1},${it.y1},${it.x2},${it.y2}]" } ?: "none"
        app.errors.recordAgent(phase,"attempt=$attempt reason=$reason task=${activeTask?.name ?: "none"} goal=${plan?.goal?.name ?: "none"} gesture=${plan?.gesture ?: "none"} source=${box(plan?.box)} destination=${box(plan?.destination)} ${if(plan!=null) "coord=normalized1000" else ""} $metrics")
    }
    private fun rejected(token:Long,phase:String,reason:String,plan:AgentPlan?=null,metrics:String="",delay:Long=2600) {
        trace(phase,reason,plan,metrics)
        lastReject="$phase/$reason"
        consecutiveRejects++
        changed("Görev motoru: $lastReject • dokunulmadı")
        recordFailure()
        // No global stop for ordinary missing evidence. Critical foreground/thermal/dispatch errors
        // continue to stop immediately through their existing gates.
        if(consecutiveRejects%2==0 && (index?.references?.size ?: 0)>4) {
            offset+=4;main.postDelayed({ if(live(token)) prepare(token) },delay)
        } else again(token,delay)
    }
    private fun release(frame:DebugSnapshot) { frames.remove(frame);frame.release() }
    private fun scene(token:Long,done:(DebugSnapshot,SceneResult)->Unit) {
        if(!live(token)) return
        val built=index ?: run { stop("Katalog hazır değil.");return }
        val useOcr=true
        CloudAccessService.analyzeScene(GAME_PACKAGE,templates,built.references.size,built.lexicon,true,useOcr) { result ->
            val frame=result.debug
            if(!live(token)) { frame?.release();return@analyzeScene }
            if(frame==null || frame.geometry==null || (result.visualFailure!=null && (!useOcr || result.ocrFailure!=null))) { frame?.release();trace("CAPTURE","NO_VALID_FRAME",metrics="visual=${result.visualFailure?.name ?: "OK"} ocr=${result.ocrFailure?.name ?: "OK"}");stop("Geçerli hedef görüntüsü yok.");return@analyzeScene }
            if(result.visualFailure==VisionFailure.STALE || result.ocrFailure==VisionFailure.STALE) {
                frame.release();trace("CAPTURE","STALE");stop("Görüntü eski.");return@analyzeScene
            }
            if(result.ocrFailure!=null) {
                frame.release()
                trace("OCR","UNAVAILABLE_FOR_SAFE_ACTION",metrics="reason=${result.ocrFailure.name}")
                if(activeTask!=null) {
                    val paid=activeRoute==OpportunityRoute.PURCHASE && dispatchedInTransaction
                    recordFailure()
                    if(paid) { stop("Altın sonucu okunamadı; tekrar engellendi.");return@analyzeScene }
                }
                // Release any transaction snapshots left by the cancelled callback.
                frames.toList().forEach { release(it) }
                again(token,autonomous.waitMs());return@analyzeScene
            }
            frames.add(frame)
            val fields=result.objects.filter { it.evidence==ObjectEvidence.FIELD_PATTERN }
            trace("SCENE","READY",metrics="ms=${result.elapsedMs} capture=${frame.sourceWidth}x${frame.sourceHeight} candidates=${result.objects.size} rf=${result.objects.count { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE }} fields=${FieldState.entries.joinToString(",") { state -> "${state.name}:${fields.count { it.fieldState==state }}" }} refs=${result.scannedReferences} ocr=$useOcr")
            if(fields.isNotEmpty()) trace("FIELD_OBJECTS","PATTERNS",metrics="coord=capturePixels "+fields.take(12).joinToString(" ") { "${it.fieldState}@${it.bounds.x},${it.bounds.y},${it.bounds.width},${it.bounds.height}" })
            if(useOcr) observeStock(frame)
            done(frame,result)
        }
    }
    private fun invalidReason(plan:AgentPlan):String? {
        if(plan.goal==FarmGoal.WAIT) return null
        if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG" && !plan.evidence.contains("sickle",true) && !plan.evidence.contains("scythe",true)) return "SICKLE_SOURCE_NOT_IDENTIFIED"
        val db=app.farmCatalog ?: return "CATALOG_UNAVAILABLE"
        val task=activeTask ?: return "NO_ACTIVE_OPPORTUNITY"
        if(!TaskPolicy.permits(task,plan,db.item(plan.item)?.kind,harvestPickerVerified)) return "TASK_SCOPE"
        if(harvestPickerVerified && plan.item!=pickerItem) return "PICKER_ITEM_CHANGED"
        if(plan.item.isNotEmpty() && db.item(plan.item)==null && db.domains.none { it.id==plan.item }) return "UNKNOWN_ITEM"
        if(plan.goal==FarmGoal.BUY && activeRoute!=OpportunityRoute.PURCHASE)return "PURCHASE_ROUTE_REQUIRED"
        if(plan.goal==FarmGoal.NAVIGATE && activeRoute!=OpportunityRoute.NAVIGATION)return "NAV_ROUTE_REQUIRED"
        if(plan.goal==FarmGoal.HARVEST && plan.item.isBlank() && activeRoute!=OpportunityRoute.FIELD)return "UNIDENTIFIED_CROP"
        if(plan.goal==FarmGoal.PRODUCE && plan.item.isNotEmpty()) {
            val availability=InventoryAssessment.assess(db.ingredients(plan.item),app.inventory.snapshot(),System.currentTimeMillis())
            if(availability.any { it.state==com.bulut.cloudbot.knowledge.IngredientState.SHORTAGE }) return "STOCK_SHORTAGE"
        }
        return null
    }
    private fun again(token:Long,delay:Long=1800) { main.postDelayed({ if(live(token)) cycle(token) },delay) }
    private fun wheatTarget(plan:AgentPlan):Boolean =
        plan.goal==FarmGoal.HARVEST && (plan.item=="wheat" || (plan.item.isEmpty() && (plan.evidence+" "+plan.destinationEvidence).contains("wheat",true)))
    private fun wheatSupported(bitmap:Bitmap,plan:AgentPlan):Boolean {
        if(!wheatTarget(plan)) return true
        val box=(if(plan.gesture=="DRAG") plan.destination else plan.box) ?: return false
        val samples=IntArray(25) { i ->
            val x=(box.x+(i%5-2)*(box.x2-box.x1)*.06)*bitmap.width/1000
            val y=(box.y+(i/5-2)*(box.y2-box.y1)*.06)*bitmap.height/1000
            bitmap.getPixel(x.toInt().coerceIn(0,bitmap.width-1),y.toInt().coerceIn(0,bitmap.height-1))
        }
        return WheatCue.supports(samples)
    }
    private fun cycle(token:Long) {
        if(!live(token)) return
        clearAction();attempt++
        changed("Otonom çiftlik • sahne değerlendiriliyor • $actions doğrulandı")
        scene(token) { first,result ->
            val now=SystemClock.elapsedRealtime();val wall=System.currentTimeMillis()
            val finger=AgentFingerprint.screen(first.bitmap)
            val stock=app.inventory.freshVisual(wall)
            val currentStockReading=stockReading(first)
            if(!GoldPurchase.flagged(result.objects))observeNeeds(result.objects,stock,now)
            val options=mutableListOf<Opportunity>()
            val rejects=linkedMapOf<String,Int>()
            fun reject(reason:String) { rejects[reason]=(rejects[reason] ?: 0)+1 }
            val modelSeen=result.objects.any { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE && it.confidence>=.80 }
            if(!modelSeen) reject("TRAINED_MODEL_NO_EVIDENCE")
            val commerce=GoldPurchase.semantic(result.objects,"context:shop").isNotEmpty() ||
                GoldPurchase.semantic(result.objects,"offer:").isNotEmpty()
            if(modelSeen && !GoldPurchase.flagged(result.objects)) {
                if(commerce) {
                    GoldPurchase.propose(result.objects,first.sourceWidth,first.sourceHeight,cropIds,needed(now),stockIds)?.let {
                        options.add(Opportunity(FarmTask.RESTOCK,it,OpportunityRoute.PURCHASE,115))
                    }
                } else if(Navigation.harvestPicker(result.objects)) {
                    BuiltInReflex.resumeHarvest(result.objects,first.sourceWidth,first.sourceHeight,reject=::reject).forEach {
                        options.add(Opportunity(FarmTask.HARVEST,it,OpportunityRoute.FIELD,125))
                    }
                } else if(Navigation.fieldPicker(result.objects)) {
                    BuiltInReflex.resumePlant(result.objects,first.sourceWidth,first.sourceHeight,currentStockReading?.counts.orEmpty(),cropIds).forEach {
                        options.add(Opportunity(FarmTask.PLANT,it,OpportunityRoute.FIELD,120))
                    }
                    if(options.isEmpty())reject("SEED_PICKER_NEEDS_POSITIVE_STOCK_AND_EMPTY_TILE")
                } else {
                    BuiltInReflex.openAll(FarmTask.HARVEST,result.objects,first.sourceWidth,first.sourceHeight,cropIds,reject=::reject).forEach {
                        options.add(Opportunity(FarmTask.HARVEST,it,OpportunityRoute.FIELD,if(it.expected.endsWith("probe")) 92 else 98))
                    }
                    BuiltInReflex.openAll(FarmTask.PLANT,result.objects,first.sourceWidth,first.sourceHeight,cropIds,reject=::reject).forEach {
                        options.add(Opportunity(FarmTask.PLANT,it,OpportunityRoute.FIELD,if(it.expected.endsWith("probe")) 86 else 94))
                    }
                    learnedHarvest(first)?.takeIf { plan ->
                        result.objects.any { o -> o.evidence==ObjectEvidence.RF_DETR_CANDIDATE && o.confidence>=.80 &&
                            (o.fieldState==FieldState.RIPE || o.id==plan.item) &&
                            BuiltInReflex.box(o.bounds,first.sourceWidth,first.sourceHeight)?.let { b -> plan.box?.agrees(b)==true }==true }
                    }?.let { options.add(Opportunity(FarmTask.HARVEST,it,OpportunityRoute.LEARNED_HARVEST,89)) }
                    VisibleRoutine.propose(result.objects,first.sourceWidth,first.sourceHeight,stockIds,stock,::recipe).forEach { (task,plan) ->
                        options.add(Opportunity(task,plan,OpportunityRoute.VISIBLE,urgency(task)))
                    }
                    app.taskBehavior.opportunities(first).forEach { (task,plan) ->
                        // Old demonstrations are observation-based, never an authority to purchase.
                        if(result.objects.any { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE && it.confidence>=.80 } &&
                            task !in setOf(FarmTask.RESTOCK,FarmTask.HARVEST,FarmTask.EXPLORE) &&
                            !(task==FarmTask.PLANT && plan.gesture=="DRAG") &&
                            TaskPolicy.permits(task,plan,app.farmCatalog?.item(plan.item)?.kind,false))
                            options.add(Opportunity(task,plan,OpportunityRoute.MEMORY,urgency(task)-8))
                    }
                }
            }
            if(modelSeen && !GoldPurchase.flagged(result.objects)) Navigation.propose(result.objects,first.sourceWidth,first.sourceHeight,ownedView).forEach {
                options.add(Opportunity(FarmTask.EXPLORE,it,OpportunityRoute.NAVIGATION,
                    if(it.evidence=="close view") 15 else if(it.evidence=="inspect orderboard") 52 else 45))
            }
            if(GoldPurchase.flagged(result.objects))reject("PAYMENT_OR_PREMIUM_TEXT")
            if(Navigation.nonFieldModal(result.objects))reject("OTHER_VIEW_VISIBLE")
            if(Navigation.harvestPicker(result.objects) && options.isEmpty())reject("OPEN_HARVEST_PICKER_WAITING_FOR_TARGET")
            if(stock.isEmpty() && Navigation.nonFieldModal(result.objects) &&
                result.objects.any { it.id?.startsWith("visual:stock-header:")==true })reject("INVENTORY_STOCK_UNREADABLE")
            val world=worldTracker.observe(FarmTask.STOCK_AUDIT,wall,finger,result.objects,app.inventory.snapshot(),false,false)
            // Scope is assigned only after the visible candidates compete. Check plan validity before ranking.
            val viable=options.filter { option ->
                activeTask=option.task;activeRoute=option.route
                harvestPickerVerified=option.route==OpportunityRoute.FIELD && option.plan.goal==FarmGoal.HARVEST && option.plan.gesture=="DRAG"
                pickerItem=if(harvestPickerVerified) option.plan.item else null
                val reason=invalidReason(option.plan) ?: (if(option.plan.spec(first.geometry!!)==null) "GESTURE_GEOMETRY" else null)
                if(reason!=null)reject(option.task.name+":"+reason)
                reason==null
            }
            clearAction()
            val winner=autonomous.choose(viable,now)
            trace("AUTO",if(winner==null) "NO_ELIGIBLE_OPPORTUNITY" else "RANKED",winner?.plan,
                "options=${options.size} viable=${viable.size} stockKnown=${world.stockKnown} changed=${world.sceneChanged} winner=${winner?.task?.name ?: "none"}")
            trace("AUTO_REJECTS","COUNTS",metrics=rejects.entries.joinToString(" ") { "${it.key}=${it.value}" })
            release(first)
            if(winner==null) {
                val delay=autonomous.waitMs(world.sceneChanged,Navigation.harvestPicker(result.objects))
                changed("Güvenli hedef yok • ${rejects.keys.firstOrNull() ?: "tekrar sınırı"} • ${delay/1000} sn")
                trace("AUTO","IDLE_BACKOFF",metrics="ms=$delay")
                // Rotate references during idle without another immediate scan.
                if((index?.references?.size ?: 0)>4 && attempt%3==0) {
                    offset+=4;main.postDelayed({ if(live(token)) prepare(token) },delay)
                } else again(token,delay)
                return@scene
            }
            activeTask=winner.task;activePlan=winner.plan;activeRoute=winner.route
            builtinAction=winner.route==OpportunityRoute.FIELD;memoryAction=winner.route==OpportunityRoute.MEMORY
            // Resume candidate is gated again in confirmBuiltin before dispatch.
            harvestPickerVerified=builtinAction && winner.plan.goal==FarmGoal.HARVEST && winner.plan.gesture=="DRAG"
            pickerItem=if(harvestPickerVerified) winner.plan.item else null
            autonomous.active()
            trace("VISUAL_SELECTOR",winner.route.name,winner.plan,"opportunity=${winner.route.name}")
            // The selected visual opportunity directly enters the bounded executor.
            // No second GOAP or behavior-tree decision can veto it.
            stage(ActionStage.CONFIRM)
            main.postDelayed({ if(live(token)) when(winner.route) {
                OpportunityRoute.FIELD -> confirmBuiltin(token,winner.task,winner.plan,currentStockReading)
                OpportunityRoute.LEARNED_HARVEST -> confirmLearned(token,winner.plan)
                OpportunityRoute.MEMORY -> confirmBehavior(token,winner.task,winner.plan)
                OpportunityRoute.VISIBLE,OpportunityRoute.PURCHASE -> confirmVisible(token,winner)
                OpportunityRoute.NAVIGATION -> confirmNavigation(token,winner.plan)
            } },350)
        }
    }
    private fun urgency(task:FarmTask):Int=when(task) {
        FarmTask.BOAT_SEND,FarmTask.BOAT_CRATE -> 96
        FarmTask.ANIMAL_COLLECT,FarmTask.MACHINE_COLLECT -> 92
        FarmTask.FEED,FarmTask.PET_FEED -> 88
        FarmTask.TRUCK -> 86
        FarmTask.PRODUCE,FarmTask.FEED_MILL,FarmTask.QUEUE -> 72
        FarmTask.HARVEST -> 94
        FarmTask.PLANT -> 90
        else -> 60
    }
    private fun confirmNavigation(token:Long,old:AgentPlan) {
        scene(token) { frame,_ ->
            val plan=Navigation.propose(frame.objects,frame.sourceWidth,frame.sourceHeight,ownedView).firstOrNull { old.agrees(it) && old.evidence==it.evidence }
            if(plan==null || invalidReason(plan)!=null) { release(frame);rejected(token,"NAV","TWO_FRAME_DISAGREEMENT",old);return@scene }
            fresh(token,frame,plan)
        }
    }
    private fun confirmVisible(token:Long,op:Opportunity) {
        scene(token) { frame,_ ->
            val plan=if(op.route==OpportunityRoute.PURCHASE)
                GoldPurchase.propose(frame.objects,frame.sourceWidth,frame.sourceHeight,cropIds,needed(SystemClock.elapsedRealtime()),stockIds)
            else VisibleRoutine.propose(frame.objects,frame.sourceWidth,frame.sourceHeight,stockIds,
                app.inventory.freshVisual(System.currentTimeMillis()),::recipe).firstOrNull { it.first==op.task && op.plan.agrees(it.second) }?.second
            if(plan==null || !op.plan.agrees(plan) || invalidReason(plan)!=null) {
                release(frame);rejected(token,"CONFIRM","VISIBLE_DISAGREEMENT",op.plan);return@scene
            }
            trace("CONFIRM","VISIBLE_TWO_FRAMES",plan)
            fresh(token,frame,plan)
        }
    }
    private fun confirmBuiltin(token:Long,task:FarmTask,first:AgentPlan,firstStock:VisualStock.Reading?) {
        scene(token) { frame,_ ->
            val resume=task==FarmTask.HARVEST && first.gesture=="DRAG"
            val resumePlant=task==FarmTask.PLANT && first.gesture=="DRAG"
            val plan=if(resume) BuiltInReflex.resumeHarvest(frame.objects,frame.sourceWidth,frame.sourceHeight,first).firstOrNull()
                else if(resumePlant) BuiltInReflex.resumePlant(frame.objects,frame.sourceWidth,frame.sourceHeight,
                    VisualStock.consensus(firstStock,stockReading(frame)),cropIds,first).firstOrNull()
                else BuiltInReflex.open(task,frame.objects,frame.sourceWidth,frame.sourceHeight,cropIds,first)
            if(plan==null || invalidReason(plan)!=null) {
                release(frame);rejected(token,"CONFIRM","BUILTIN_DISAGREEMENT",first);return@scene
            }
            if(resume) {
                harvestPickerVerified=true;pickerItem=plan.item
                stage(ActionStage.PICKER_VERIFIED)
            }
            trace("CONFIRM",if(resume) "OPEN_SICKLE_TWO_FRAMES" else "BUILTIN_TWO_FRAMES",plan)
            fresh(token,frame,plan)
        }
    }
    private fun builtinPicker(token:Long,before:DebugSnapshot,tap:AgentPlan) {
        stage(ActionStage.FOLLOWUP)
        scene(token) { first,_ ->
            if(before.geometry!=first.geometry) { release(before);release(first);stop("Seçim geometrisi değişti.");return@scene }
            val firstReading=stockReading(first)
            val firstSource:(AgentBox)->Double={ box -> AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,box),AgentFingerprint.local(first.bitmap,box)) }
            val initial=BuiltInReflex.followup(tap,first.objects,first.sourceWidth,first.sourceHeight,firstReading?.counts.orEmpty(),cropIds,firstSource)
            release(first)
            main.postDelayed({ if(live(token)) scene(token) { frame,_ ->
                val stocks=VisualStock.consensus(firstReading,stockReading(frame))
                val sourceDiff:(AgentBox)->Double={ box -> AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,box),AgentFingerprint.local(frame.bitmap,box)) }
                val drag=BuiltInReflex.followup(tap,frame.objects,frame.sourceWidth,frame.sourceHeight,stocks,cropIds,sourceDiff)
                val safe=before.geometry==frame.geometry && initial!=null && drag!=null && initial.agrees(drag)
                release(before)
                if(!safe || drag==null) {
                    trace("PICKER","BUILTIN_UNCONFIRMED",tap,"stockConfirmed=${stocks.size} initial=${initial!=null} current=${drag!=null} selected=${frame.objects.count { it.detectorClass in setOf("field-cell-first-mature","field-cell-first-empty") }} tools=${frame.objects.count { it.detectorClass in setOf("harvest-tool","field-tool-foice","field-tool-seed") }}")
                    release(frame);recordFailure(true);changed("Araç/stok belirsiz; bu hedef askıya alındı.");again(token,4000);return@scene
                }
                if(tap.goal==FarmGoal.HARVEST) { harvestPickerVerified=true;pickerItem=tap.item }
                stage(ActionStage.PICKER_VERIFIED)
                trace("PICKER","BUILTIN_TWO_FRAMES",drag,"stockConfirmed=${stocks.size}")
                fresh(token,frame,drag)
            } },350)
        }
    }
    private fun confirmBehavior(token:Long,task:FarmTask,first:AgentPlan) {
        scene(token) { frame,_ ->
            val plan=app.taskBehavior.candidate(task,frame,first)
            if(plan==null || invalidReason(plan)!=null) {
                memoryAction=false;release(frame);rejected(token,"CONFIRM","MEMORY_DISAGREEMENT",first);return@scene
            }
            trace("CONFIRM","TASK_MEMORY",plan)
            fresh(token,frame,plan)
        }
    }
    private fun learnedHarvest(frame:DebugSnapshot,previous:AgentPlan?=null):AgentPlan? {
        val db=app.farmCatalog ?: return null
        val g=frame.geometry ?: return null
        val examples=index?.learned.orEmpty()
        val w=frame.sourceWidth;val h=frame.sourceHeight
        if(w<=0 || h<=0) return null
        val detected=frame.objects.filter { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE }
        // RF-DETR only prioritizes an already approved OpenCV match; it never authorizes a gesture.
        for(obj in frame.objects.sortedByDescending { candidate -> candidate.confidence +
            if(detected.any { it.id==candidate.id && com.bulut.cloudbot.vision.sameObject(it.bounds,candidate.bounds) }) 1.0 else 0.0 }) {
            if(obj.evidence!=ObjectEvidence.LOCAL_REFERENCE || obj.confidence<.96) continue
            val ex=examples.firstOrNull { it.reference.id==obj.referenceId && !it.negative && it.state==LearningState.RIPE } ?: continue
            val id=ex.label.id
            if(db.item(id)?.kind!="crop") continue
            val b=obj.bounds
            if(!b.inside(w,h) || learningMatch(examples,frame.objects,id,LearningState.RIPE,b)!=LearningMatch.APPROVED) continue
            val box=AgentBox(b.x*1000/w,b.y*1000/h,(b.x+b.width)*1000/w,(b.y+b.height)*1000/h)
            val plan=AgentPlan(FarmGoal.HARVEST,"TAP",box,null,id,"ripe crop $id","Harvest tool picker appears near selected ripe tile")
            if(behavior.hasPickerExample(id,box,frame) && plan.spec(g)!=null && TaskPolicy.permits(FarmTask.HARVEST,plan,"crop",false) && wheatSupported(frame.bitmap,plan) && (previous==null || previous.agrees(plan))) return plan
        }
        return null
    }
    private fun confirmLearned(token:Long,first:AgentPlan) {
        scene(token) { frame,_ ->
            val plan=learnedHarvest(frame,first)
            if(plan==null) { release(frame);rejected(token,"CONFIRM","OPENCV_DISAGREEMENT",first);return@scene }
            trace("CONFIRM","OPENCV_OK",plan)
            main.postDelayed({ if(live(token)) fresh(token,frame,plan) },550)
        }
    }
    private fun clearPath(g:com.bulut.cloudbot.access.GestureSpec):Boolean {
        val steps=kotlin.math.ceil(kotlin.math.max(kotlin.math.abs(g.endX-g.x),kotlin.math.abs(g.endY-g.y))/8.0).toInt().coerceAtLeast(1)
        return (0..steps).all { i -> val t=i.toFloat()/steps;canTap(g.x+(g.endX-g.x)*t,g.y+(g.endY-g.y)*t) }
    }
    private fun fresh(token:Long,before:DebugSnapshot,plan:AgentPlan) {
        if(!live(token)) return
        if(GoldPurchase.flagged(before.objects) || (plan.goal!=FarmGoal.BUY &&
            (GoldPurchase.semantic(before.objects,"offer:").isNotEmpty() || (plan.goal!=FarmGoal.NAVIGATE && GoldPurchase.semantic(before.objects,"context:shop").isNotEmpty())))) {
            release(before);rejected(token,"FRESH","CURRENCY_OR_SHOP_GUARD",plan);return
        }
        val problem=invalidReason(plan)
        if(problem!=null) { release(before);rejected(token,"FRESH",problem,plan);return }
        val g=before.geometry ?: run { release(before);stop("Geometri yok.");return }
        val box=plan.box ?: run { release(before);stop("Koordinat yok.");return }
        val screen=AgentFingerprint.screen(before.bitmap)
        val area=AgentFingerprint.local(before.bitmap,box)
        val end=plan.destination?.let { AgentFingerprint.local(before.bitmap,it) }
        CloudAccessService.capture(GAME_PACKAGE) { frame,reason ->
            if(!live(token)) return@capture
            val at=SystemClock.elapsedRealtime()
            if(frame==null || frame.geometry!=g) {
                release(before);rejected(token,"FRESH",if(frame==null) "CAPTURE_${reason?.name ?: "UNKNOWN"}" else "GEOMETRY_CHANGED",plan);return@capture
            }
            val screenDiff=AgentFingerprint.difference(screen,AgentFingerprint.screen(frame.bitmap))
            val areaDiff=AgentFingerprint.difference(area,AgentFingerprint.local(frame.bitmap,box))
            val endDiff=if(end!=null && plan.destination!=null) AgentFingerprint.difference(end,AgentFingerprint.local(frame.bitmap,plan.destination)) else 0.0
            val metrics="screenDiff=${(screenDiff*100).toInt()/100.0} targetDiff=${(areaDiff*100).toInt()/100.0} endDiff=${(endDiff*100).toInt()/100.0}"
            if(!wheatSupported(frame.bitmap,plan)) { release(before);rejected(token,"FRESH","WHEAT_CENTER_UNSUPPORTED",plan,metrics);return@capture }
            if(screenDiff>(if(plan.goal==FarmGoal.BUY) 3.0 else 11.0) || areaDiff>(if(plan.goal==FarmGoal.BUY) 3.0 else 13.0) || endDiff>13.0) {
                release(before);rejected(token,"FRESH","PIXELS_CHANGED",plan,metrics,1600);return@capture
            }
            val gesture=plan.spec(g)
            if(gesture==null || !clearPath(gesture) || !resourcesSafe()) {
                release(before);trace("FRESH",if(gesture==null) "INVALID_COORDINATE" else if(!resourcesSafe()) "RESOURCE_LIMIT" else "OVERLAY_PATH_BLOCKED",plan,metrics)
                stop("Hedef güvenli değil; dokunulmadı.");return@capture
            }
            trace("FRESH","OK",plan,metrics+" screen=${g.width}x${g.height} xy=${gesture.x},${gesture.y} end=${gesture.endX},${gesture.endY}")
            // Dispatch from a fresh screenshot callback, after capture gate released.
            main.post {
                if(!live(token)) return@post
                if(SystemClock.elapsedRealtime()-at>500 || !clearPath(gesture) || !resourcesSafe()) {
                    release(before);rejected(token,"DISPATCH","STALE_OR_OVERLAY",plan);return@post
                }
                if(invalidReason(plan)!=null) { release(before);stop("Görev kapsamı değişti.");return@post }
                // Quarantine an uncertain actual drag, not only the earlier picker-opening TAP.
                if(plan.goal in setOf(FarmGoal.HARVEST,FarmGoal.PLANT) && plan.gesture=="DRAG")activePlan=plan
                stage(ActionStage.ACTION_PENDING)
                var answered=false
                val timeout=Runnable { if(!answered && live(token)) { trace("DISPATCH","CALLBACK_TIMEOUT",plan);stop("Erişilebilirlik yanıtı yok; işlem tekrar edilmedi.") } }
                main.postDelayed(timeout,3000)
                val accepted=CloudAccessService.dispatch(gesture,GAME_PACKAGE) { ok ->
                    if(answered) return@dispatch
                    answered=true;main.removeCallbacks(timeout)
                    if(!live(token)) return@dispatch
                    if(!ok) { release(before);trace("DISPATCH","CANCELLED",plan);stop("Dokunma başarısız.");return@dispatch }
                    trace("DISPATCH","COMPLETED",plan)
                    main.postDelayed({ if(live(token)) verify(token,before,plan) },if(plan.harvestTap()) 650 else 1000)
                }
                if(!accepted) { answered=true;main.removeCallbacks(timeout);release(before);trace("DISPATCH","REJECTED",plan);stop("Dokunma reddedildi.") }
                else { dispatchedInTransaction=true;trace("DISPATCH","ACCEPTED",plan) }
            }
        }
    }
    /** A completed TAP is not a harvest. Ground the newly appeared tool directly,
     * keep the already approved crop as the destination, never plan another TAP. */
    private fun picker(token:Long,before:DebugSnapshot,tap:AgentPlan) {
        changed("Orak aranıyor • hasat ikinci aşama")
        scene(token) { frame,_ ->
            val original=tap.box
            if(original==null || before.geometry!=frame.geometry) {
                release(before);release(frame);stop("Orak için ekran geometrisi değişti.");return@scene
            }
            val remembered=behavior.picker(tap.item,original,before,frame)
            if(remembered!=null) {
                val drag=AgentPlan(FarmGoal.HARVEST,"DRAG",remembered,original,tap.item,"visible sickle","Selected ripe crop harvested","ripe crop ${tap.item}")
                if(drag.spec(frame.geometry!!)!=null && wheatSupported(frame.bitmap,drag)) {
                    release(before)
                    harvestPickerVerified=true;pickerItem=tap.item;stage(ActionStage.PICKER_VERIFIED)
                    trace("REFLEX","MEMORY_PICKER",drag)
                    if(invalidReason(drag)!=null) { release(frame);stop("Hasat görevi kapsam dışı.");return@scene }
                    main.postDelayed({ if(live(token)) fresh(token,frame,drag) },550)
                    return@scene
                }
            }
            release(before);release(frame)
            trace("PICKER","NO_TAUGHT_PICKER",tap)
            recordFailure(true);changed("Orak doğrulanamadı; bu hedef askıya alındı.");again(token,4000)
        }
    }
    private fun verificationFrame(token:Long,done:(DebugSnapshot)->Unit) {
        if(!live(token)) return
        val at=SystemClock.elapsedRealtime()
        CloudAccessService.capture(GAME_PACKAGE) { captured,reason ->
            if(!live(token)) return@capture
            val frame=captured?.let { DebugSnapshot.copy(it) }
            if(frame==null) { trace("VERIFY_CAPTURE",reason?.name ?: "COPY_FAILED");stop("Sonuç görüntüsü alınamadı.");return@capture }
            frames.add(frame)
            trace("VERIFY_CAPTURE","OK",metrics="ms=${SystemClock.elapsedRealtime()-at}")
            done(frame)
        }
    }
    private fun verify(token:Long,before:DebugSnapshot,plan:AgentPlan) {
        if(activeRoute==OpportunityRoute.NAVIGATION) {
            fun valid(frame:DebugSnapshot)=before.geometry==frame.geometry && Navigation.verified(plan,frame.objects,frame.sourceWidth,frame.sourceHeight,
                AgentFingerprint.difference(AgentFingerprint.screen(before.bitmap),AgentFingerprint.screen(frame.bitmap)))
            scene(token) { one,_ ->
                val first=valid(one);release(one)
                main.postDelayed({ if(live(token)) scene(token) { two,_ ->
                    val ok=first && valid(two)
                    // No unverified opening is treated as a task success.
                    trace("NAV",if(ok) "TWO_FRAME_VIEW_CONFIRMED" else "VIEW_UNCONFIRMED",plan,"requested=${plan.evidence.replace(" ","_")} first=$first picker=${Navigation.fieldPicker(two.objects)}")
                    release(before);release(two)
                    if(ok) {
                        ownedView=plan.evidence!="close view";navigations++
                        autonomous.succeeded(FarmTask.EXPLORE,plan,SystemClock.elapsedRealtime(),if(ownedView) 120_000L else 2500L)
                        clearAction();changed("Ekran keşfi • $navigations • $actions işlem");again(token,1200)
                    } else {
                        recordFailure(true);changed("Ekran geçişi doğrulanamadı");again(token,3000)
                    }
                } },350)
            }
            return
        }
        if(activeRoute in setOf(OpportunityRoute.VISIBLE,OpportunityRoute.PURCHASE)) {
            fun matches(frame:DebugSnapshot):Boolean {
                if(before.geometry!=frame.geometry)return false
                val box=plan.box ?: return false
                val diff=AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,box),AgentFingerprint.local(frame.bitmap,box))
                return diff>=8.0 && if(plan.goal==FarmGoal.BUY) GoldPurchase.verified(plan,frame.objects)
                    else activeTask?.let { VisibleRoutine.verified(it,frame.objects) }==true
            }
            scene(token) { after,_ ->
                val first=matches(after);release(after)
                main.postDelayed({ if(live(token)) scene(token) { confirmed,_ ->
                    val ok=first && matches(confirmed)
                    trace("VERIFY",if(ok) "VISIBLE_RESULT_TWO_FRAMES" else "VISIBLE_RESULT_UNKNOWN",plan)
                    if(plan.item.isNotBlank()) runCatching { app.inventory.invalidateVisual(plan.item) }
                    finishVerification(token,before,confirmed,plan,ok)
                } },350)
            }
            return
        }
        if(builtinAction) {
            if(plan.gesture=="TAP") {
                if(plan.harvestTap()) harvestOpenedAt=SystemClock.elapsedRealtime()
                builtinPicker(token,before,plan);return
            }
            // A successful dispatch might consume stock even if the result is uncertain.
            if(plan.item.isNotEmpty()) runCatching { app.inventory.invalidateVisual(plan.item) }.onFailure { app.errors.record(ErrorCode.DECISION_FAILED,it) }
            lastStock=null;lastStockGeometry=null;lastStockAt=0
            val target=plan.destination
            val patternAllowed=plan.goal==FarmGoal.HARVEST && target!=null &&
                BuiltInReflex.ripeAt(target,before.objects,before.sourceWidth,before.sourceHeight)
            fun resultMatches(after:DebugSnapshot):Boolean {
                val diff=if(target!=null) AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,target),AgentFingerprint.local(after.bitmap,target)) else 0.0
                val ok=before.geometry==after.geometry && BuiltInReflex.verified(plan,after.objects,after.sourceWidth,after.sourceHeight,diff,patternAllowed)
                trace("VERIFY",if(ok) "BUILTIN_POSITIVE_FRAME" else "BUILTIN_STATE_UNCONFIRMED",plan,"targetDiff=$diff")
                return ok
            }
            scene(token) { after,_ ->
                val one=resultMatches(after)
                if(!one || plan.goal!=FarmGoal.HARVEST) {
                    finishVerification(token,before,after,plan,one);return@scene
                }
                release(after)
                main.postDelayed({ if(live(token)) scene(token) { confirmed,_ ->
                    val ok=resultMatches(confirmed)
                    trace("VERIFY",if(ok) "BUILTIN_STATE_TRANSITION_TWO_FRAMES" else "BUILTIN_STATE_UNCONFIRMED",plan)
                    finishVerification(token,before,confirmed,plan,ok)
                } },300)
            }
            return
        }
        if(plan.harvestTap()) {
            harvestOpenedAt=SystemClock.elapsedRealtime()
            stage(ActionStage.FOLLOWUP)
            picker(token,before,plan)
            return
        }
        changed("Sonuç görsel hafızayla doğrulanıyor…")
        verifyWithMemory(token,before,plan)
    }
    private fun verifyWithMemory(token:Long,before:DebugSnapshot,plan:AgentPlan) {
        verificationFrame(token) { after ->
            if(memoryAction) {
                val task=activeTask
                val ok=task!=null && app.taskBehavior.verify(task,plan,before,after)
                trace("VERIFY",if(ok) "TASK_MEMORY_MATCH" else "TASK_MEMORY_REJECT",plan)
                memoryAction=false
                finishVerification(token,before,after,plan,ok)
                return@verificationFrame
            }
            val destinationChanged=if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG") {
                plan.destination?.let { AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,it),AgentFingerprint.local(after.bitmap,it))>3.0 }==true
            } else true
            val changedPixels=destinationChanged && before.geometry==after.geometry && (AgentFingerprint.difference(AgentFingerprint.screen(before.bitmap),AgentFingerprint.screen(after.bitmap))>1.5 ||
                (plan.box?.let { AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,it),AgentFingerprint.local(after.bitmap,it))>3.0 }==true))
            if(changedPixels && plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG" && plan.box!=null && plan.destination!=null &&
                behavior.verifies(plan.item,plan.box,plan.destination,before,after)) {
                trace("VERIFY","MEMORY_MATCH",plan)
                finishVerification(token,before,after,plan,true)
                return@verificationFrame
            }
            trace("VERIFY",if(changedPixels) "NO_TAUGHT_RESULT" else "NO_PIXEL_CHANGE",plan)
            finishVerification(token,before,after,plan,false)
        }
    }
    private fun finishVerification(token:Long,before:DebugSnapshot,after:DebugSnapshot,plan:AgentPlan,ok:Boolean) {
                if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG" && plan.box!=null && plan.destination!=null) {
                    if(!ok && !builtinAction) behavior.retire(plan.item,plan.box,plan.destination,before)
                }
                release(before);release(after)
                if(plan.goal in setOf(FarmGoal.BUY,FarmGoal.PRODUCE,FarmGoal.FEED,FarmGoal.PLANT,FarmGoal.ORDER)) { lastStock=null;lastStockGeometry=null;lastStockAt=0 }
                val key=if(ok) "verified" else "failed"
                prefs.edit().putInt(key,(prefs.getInt(key,0)+1).coerceAtMost(1000000)).apply()
                if(!ok) {
                    if(plan.goal in setOf(FarmGoal.BUY,FarmGoal.PRODUCE,FarmGoal.FEED,FarmGoal.PLANT,FarmGoal.ORDER)) runCatching { app.inventory.invalidateAllVisual() }
                    app.errors.record(ErrorCode.DECISION_FAILED,IllegalStateException("Action result unverified"))
                    recordFailure(true)
                    // Unknown paid outcome stops the session rather than risking a duplicate purchase.
                    if(plan.goal==FarmGoal.BUY) { stop("Altın işlemi doğrulanamadı; otomatik tekrar engellendi.");return }
                    changed("Sonuç belirsiz; hedef askıya alındı.");again(token,4000);return
                }
                if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG" && plan.item.isNotBlank()) {
                    val memory="harvest_success_"+plan.item
                    prefs.edit().putInt(memory,(prefs.getInt(memory,0)+1).coerceAtMost(1000000)).apply()
                    trace("MEMORY","HARVEST_SUCCESS",plan,"sinceTapMs=${SystemClock.elapsedRealtime()-harvestOpenedAt}")
                }
                actions++;consecutiveRejects=0;lastReject=""
                val completedTask=activeTask
                val root=activePlan ?: plan
                if(completedTask!=null) autonomous.succeeded(completedTask,root,SystemClock.elapsedRealtime(),
                    if(plan.goal==FarmGoal.HARVEST) ActionTiming.HARVEST_SUCCESS_MS else ActionTiming.SUCCESS_MS)
                if(plan.goal==FarmGoal.BUY) {
                    neededMaterials.remove(plan.item)
                    val q=plan.purchase
                    val item=app.farmCatalog?.item(plan.item)
                    if(q!=null && item!=null) runCatching { app.inventory.saveVisual(item,q.stock+q.quantity,System.currentTimeMillis()) }
                }
                if(plan.goal==FarmGoal.PRODUCE) recipe(plan.item).keys.forEach { runCatching { app.inventory.invalidateVisual(it) } }
                if(plan.goal==FarmGoal.FEED && plan.item.isNotBlank()) runCatching { app.inventory.invalidateVisual(plan.item) }
                if(plan.goal==FarmGoal.ORDER || (completedTask!=null && activeRoute==OpportunityRoute.MEMORY && plan.item.isBlank() &&
                    plan.goal in setOf(FarmGoal.PRODUCE,FarmGoal.FEED,FarmGoal.PLANT))) runCatching { app.inventory.invalidateAllVisual() }
                clearAction()
                changed("Görev adımı doğrulandı • $actions")
                // Rotate the optional local-reference page.
                if(actions%8==0 && (index?.references?.size ?: 0)>4) {
                    offset+=4;main.postDelayed({ if(live(token)) prepare(token) },1800)
                } else again(token,if(plan.goal==FarmGoal.HARVEST) 1600 else 1800)
    }
}
