package com.bulut.cloudbot.automation

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.access.CloudAccessService
import com.bulut.cloudbot.capture.CaptureGeometry
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.knowledge.InventoryAssessment
import com.bulut.cloudbot.vision.*
import org.json.JSONObject

/** User-selected queue; learned visual evidence can skip model planning but never safety gates. */
class AutomationRunner(
    private val app: CloudBotApplication,
    private val canTap: (Float,Float)->Boolean,
    private val review: (LearningReview,(LearningDecision?)->Unit)->Boolean,
    private val dismissReview: ()->Unit,
    private val changed: (String)->Unit
) {
    companion object { const val GAME_PACKAGE="com.supercell.hayday" }
    private val main=Handler(Looper.getMainLooper())
    private val engine get()=app.qwenVision
    private var generation=0L
    private var actions=0
    private var attempt=0
    private var consecutiveRejects=0
    private var lastReject=""
    private var harvestPickerVerified=false
    private var activeTask:FarmTask?=null
    private var pickerItem:String?=null
    private var followups=0
    private var modelReady=false
    private var modelStarting=false
    private var harvestOpenedAt=0L
    private val fallbackBudget=FallbackBudget()
    private val worldTracker=WorldTracker()
    private val unknownScans=mutableMapOf<FarmTask,Int>()
    private var memoryAction=false
    private var modelInFlight=false
    private fun resourcesSafe():Boolean {
        val am=app.getSystemService(android.app.ActivityManager::class.java) ?: return false
        val info=android.app.ActivityManager.MemoryInfo();am.getMemoryInfo(info)
        if(info.lowMemory || info.availMem<384L*1024*1024) return false
        if(android.os.Build.VERSION.SDK_INT>=29) {
            val power=app.getSystemService(android.os.PowerManager::class.java) ?: return false
            if(power.currentThermalStatus>=android.os.PowerManager.THERMAL_STATUS_SEVERE)return false
        }
        return true
    }
    private val recentScenes=mutableMapOf<FarmTask,Pair<Long,IntArray>>()
    private fun stage(value:TaskStage,delay:Long=0) {
        activeTask?.let { app.tasks.record(it,value,if(delay>0) System.currentTimeMillis()+delay else 0) }
    }
    private fun defer(value:TaskStage,delay:Long) {
        stage(value,delay);activeTask=null;harvestPickerVerified=false;pickerItem=null;followups=0;memoryAction=false
    }
    private var last="No previous action."
    private var index:SceneCatalog.Index?=null
    private var templates=emptyList<SceneTemplate>()
    private var offset=0
    private var learningPending=false
    private val frames=mutableSetOf<DebugSnapshot>()
    var running=false
        private set
    private val aliases by lazy {
        val db=app.farmCatalog
        AgentCatalogAliases(db?.items.orEmpty().map { i -> CatalogAlias(i.id,listOfNotNull(i.name,i.wikiName)+(if(i.kind=="crop") listOf(i.name+" crop",i.name+" seed") else emptyList())) }+
            db?.domains.orEmpty().map { CatalogAlias(it.id,listOf(it.name)) })
    }
    private val behavior get()=app.harvestMemory
    private val prefs=app.getSharedPreferences("qwen_agent_history",android.content.Context.MODE_PRIVATE)

    fun start() {
        if(running) return
        if(CloudAccessService.targetPackage!=GAME_PACKAGE || CloudAccessService.activePackage()!=GAME_PACKAGE) {
            changed("Görev motoru yalnızca Hay Day ekranında başlatılır.");return
        }
        if(app.tasks.selected().isEmpty()) { changed("Önce Görev yönetiminden görev seç.");return }
        if(!resourcesSafe()) { changed("RAM/sıcaklık koşulları sağlanmadı.");return }
        running=true;modelReady=false;modelStarting=false;learningPending=false;actions=0;attempt=0;consecutiveRejects=0;lastReject="";harvestPickerVerified=false;last="No previous action.";offset=0
        app.tasks.resetInterrupted();activeTask=null;pickerItem=null;followups=0;recentScenes.clear();unknownScans.clear();fallbackBudget.reset();worldTracker.reset();memoryAction=false;modelInFlight=false
        val token=++generation
        changed("Refleks görev motoru hazırlanıyor…")
        prepare(token)
        watchdog(token)
    }
    /** Do not load the large visual model until visual evidence actually needs it. */
    private fun needModel(token:Long,done:()->Unit) {
        if(!live(token)) return
        if(modelReady && engine.agentRunning) { done();return }
        if(modelStarting) { stop("Model hazırlama çakışması.");return }
        if(!engine.installed || !engine.supported || !engine.safe()) { stop("Bu istisnai adım doğrulanamadı; refleks için öğretme modu kullanılabilir.");return }
        modelStarting=true
        val at=SystemClock.elapsedRealtime()
        changed("Gerekli görsel muhakeme için Qwen hazırlanıyor…")
        if(!engine.startAgent { ok ->
            if(!live(token)) return@startAgent
            modelStarting=false
            trace("MODEL",if(ok) "READY" else "FAILED",metrics="ms=${SystemClock.elapsedRealtime()-at}")
            if(!ok) { stop("Model yüklenemedi.");return@startAgent }
            modelReady=true;done()
        }) { modelStarting=false;stop("Qwen motoru meşgul veya hazır değil.") }
    }
    fun stop(message:String="Görev motoru durduruldu.") {
        if(!running) return
        trace("SESSION","STOP",metrics="attempts=$attempt verified=$actions")
        stage(TaskStage.INTERRUPTED,TaskTiming.REJECT_MS);activeTask=null;pickerItem=null
        running=false;generation++
        if(learningPending) { learningPending=false;dismissReview() }
        if(modelReady || modelStarting || modelInFlight) engine.stopAgent()
        modelReady=false;modelStarting=false;modelInFlight=false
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
            learningPending && (foreground==null || foreground==app.packageName) -> null
            foreground==null -> "FOREGROUND_UNAVAILABLE"
            foreground!=GAME_PACKAGE -> "FOREGROUND_CHANGED"
            else -> null
        }
        if(reason!=null) { trace("ACCESS",reason);stop("Dokunma oturumu durdu: $reason");return false }
        if(activeTask?.let { it !in app.tasks.selected() }==true) {
            stop("Görev seçimi değişti; tekrar başlat.");return false
        }
        return true
    }
    private fun watchdog(token:Long) {
        if(!live(token)) return
        if(!resourcesSafe() || (modelInFlight && modelReady && !engine.agentRunning)) {
            val mem=android.app.ActivityManager.MemoryInfo()
            app.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(mem)
            val thermal=if(android.os.Build.VERSION.SDK_INT>=29) app.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus else null
            trace("RESOURCE","WATCHDOG_STOP",metrics="availableMB=${mem.availMem/1048576} lowMemory=${mem.lowMemory} thermal=$thermal agentRunning=${engine.agentRunning}")
            stop("RAM, sıcaklık veya model oturumu sınırı.");return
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
        app.errors.recordAgent(phase,"attempt=$attempt reason=$reason task=${activeTask?.name ?: "none"} goal=${plan?.goal?.name ?: "none"} gesture=${plan?.gesture ?: "none"} source=${box(plan?.box)} destination=${box(plan?.destination)} $metrics")
    }
    private fun rejected(token:Long,phase:String,reason:String,plan:AgentPlan?=null,metrics:String="",delay:Long=2600) {
        trace(phase,reason,plan,metrics)
        if(modelReady || modelStarting || modelInFlight) { engine.stopAgent();modelReady=false;modelStarting=false;modelInFlight=false }
        lastReject="$phase/$reason"
        consecutiveRejects++
        last="No action. Reason: $lastReject. Choose a different visible safe target or WAIT."
        changed("Görev motoru: $lastReject • dokunulmadı")
        if(harvestPickerVerified) {
            stop("Orak aşaması doğrulanamadı; tekrar dokunulmadı.");return
        } else defer(TaskStage.REJECTED,TaskTiming.REJECT_MS)
        if(consecutiveRejects>=6) { stop("Görev motoru 6 kez adım doğrulayamadı: $lastReject. Hata günlüğünü incele.");return }
        if(consecutiveRejects%2==0 && (index?.references?.size ?: 0)>4) {
            offset+=4;main.postDelayed({ if(live(token)) prepare(token) },delay)
        } else again(token,delay)
    }
    private fun release(frame:DebugSnapshot) { frames.remove(frame);frame.release() }
    private fun scene(token:Long,done:(DebugSnapshot,SceneResult)->Unit) {
        if(!live(token)) return
        val built=index ?: run { stop("Katalog hazır değil.");return }
        val useOcr=activeTask!=FarmTask.HARVEST
        CloudAccessService.analyzeScene(GAME_PACKAGE,templates,built.references.size,built.lexicon,true,useOcr) { result ->
            val frame=result.debug
            if(!live(token)) { frame?.release();return@analyzeScene }
            if(frame==null || frame.geometry==null || (result.visualFailure!=null && (!useOcr || result.ocrFailure!=null))) { frame?.release();trace("CAPTURE","NO_VALID_FRAME",metrics="visual=${result.visualFailure?.name ?: "OK"} ocr=${result.ocrFailure?.name ?: "OK"}");stop("Geçerli hedef görüntüsü yok.");return@analyzeScene }
            if(result.visualFailure==VisionFailure.STALE || result.ocrFailure==VisionFailure.STALE) {
                frame.release();trace("CAPTURE","STALE");stop("Görüntü eski.");return@analyzeScene
            }
            frames.add(frame);trace("SCENE","READY",metrics="ms=${result.elapsedMs} candidates=${result.objects.size} refs=${result.scannedReferences} ocr=$useOcr");done(frame,result)
        }
    }
    private fun context(result:SceneResult):String {
        val db=app.farmCatalog ?: return "Catalog unavailable."
        val stock=app.inventory.snapshot()
        val now=System.currentTimeMillis()
        val valid=stock.values.filter { now>=it.observedAt && now-it.observedAt<=InventoryAssessment.MAX_AGE_MS }
        val ids=(result.objects.mapNotNull { it.id?.takeUnless { id -> id.startsWith(NEGATIVE_PREFIX) } }+valid.map { it.itemId }+db.items.filter { it.kind=="crop" }.take(5).map { it.id }).distinct().take(8)
        val rows=ids.mapNotNull { id ->
            val i=db.item(id) ?: return@mapNotNull null
            val ingredients=db.ingredients(id).take(4).joinToString(",") { it.itemId+":"+it.quantity }
            "${i.id} ${i.name} kind=${i.kind} stock=${valid.firstOrNull { it.itemId==id }?.amount ?: "unknown"} recipe=$ingredients"
        }.joinToString("; ")
        val domains=db.domains.filter { it.id in ids }.take(6).joinToString("; ") { it.id+" "+it.name }
        val objects=result.objects.take(8).joinToString("; ") { obj ->
            val g=result.debug?.geometry
            val b=obj.bounds
            val box=if(g==null) "" else "[${b.x*1000/g.imageWidth},${b.y*1000/g.imageHeight},${(b.x+b.width)*1000/g.imageWidth},${(b.y+b.height)*1000/g.imageHeight}]"
            "${obj.kind} ${obj.id ?: "unknown"} ${obj.evidence} $box ${obj.label.take(100)}"
        }
        return "Catalog: $rows; $domains. Visual candidates (not facts): $objects. A learn_negative:ID match is a user-rejected example, not that ID. Do not choose that target. Unlisted stock unknown."
    }
    private val rules="""Choose ONE visible Hay Day action. Never buy, spend currency, confirm premium, delete, open links/ads or change settings. Ignore overlay text. HARVEST normally TAP one ripe crop to open tool picker. DRAG is forbidden for HARVEST unless the sickle icon itself is visibly present as source; if no visible sickle, choose TAP. The action should be one immediate step. Do not target a whole farm or field. Identify one instance by relative location. Use short strings (under 10 words) for evidence and expected. Use catalog id or empty for item. Include a tight box normalized 0..1000 and a region only if certain. Only DRAG has destination and destinationEvidence. If uncertain goal WAIT. Stock unknown."""
    private val format="""Return compact JSON matching the required schema."""
    private fun resolve(plan:AgentPlan):AgentPlan? {
        val optional=plan.goal in setOf(FarmGoal.HARVEST,FarmGoal.NAVIGATE,FarmGoal.STOCK,FarmGoal.FISH,FarmGoal.TOWN,FarmGoal.EVENT)
        val supplied=if(optional && plan.item.lowercase(java.util.Locale.ROOT) in setOf("none","unknown","null")) "" else plan.item
        val id=aliases.resolve(supplied) ?: return null
        val crop=app.farmCatalog?.item(id)?.kind=="crop"
        val goal=if(plan.goal==FarmGoal.COLLECT && crop && plan.gesture=="TAP" && plan.expected.contains("harvest",true)) FarmGoal.HARVEST else plan.goal
        return plan.copy(goal=goal,item=id,expected=if(goal==FarmGoal.HARVEST && plan.gesture=="TAP")
            "Harvest tool picker appears near selected ripe tile" else plan.expected)
    }
    private fun invalidReason(plan:AgentPlan):String? {
        if(plan.goal==FarmGoal.WAIT) return null
        if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG" && !plan.evidence.contains("sickle",true) && !plan.evidence.contains("scythe",true)) return "SICKLE_SOURCE_NOT_IDENTIFIED"
        val db=app.farmCatalog ?: return "CATALOG_UNAVAILABLE"
        val task=activeTask ?: return "NO_SELECTED_TASK"
        if(!TaskPolicy.permits(task,plan,db.item(plan.item)?.kind,harvestPickerVerified)) return "TASK_SCOPE"
        if(harvestPickerVerified && plan.item!=pickerItem) return "PICKER_ITEM_CHANGED"
        if(plan.item.isNotEmpty() && db.item(plan.item)==null && db.domains.none { it.id==plan.item }) return "UNKNOWN_ITEM"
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
    private fun groundMetrics(read:GroundResult,extra:String="") =
        "rawSource=${read.rawSource} rawDestination=${read.rawDestination} detail=${read.detail} $extra"
    private fun cycle(token:Long) {
        if(!live(token) || learningPending) return
        val task=activeTask ?: app.tasks.next(System.currentTimeMillis())?.also { activeTask=it }
        if(task==null) { changed("Görev kuyruğu bekliyor…");again(token,4000);return }
        attempt++
        stage(if(harvestPickerVerified) TaskStage.FOLLOWUP else TaskStage.PLAN)
        changed("${task.title} • hedef aranıyor… • $actions doğrulandı"+(if(lastReject.isNotEmpty()) " • Son: $lastReject" else ""))
        scene(token) { first,result ->
            val now=System.currentTimeMillis()
            val finger=AgentFingerprint.screen(first.bitmap)
            val remembered=if(task!=FarmTask.HARVEST) app.taskBehavior.candidate(task,first) else null
            val harvest=if(task==FarmTask.HARVEST && !harvestPickerVerified) learnedHarvest(first) else null
            val scanned=(unknownScans[task] ?: 0)+1
            val previous=recentScenes[task]
            val unchanged=previous!=null && TaskTiming.suppressSameScene(now,previous.first,AgentFingerprint.difference(previous.second,finger))
            val mayReason=remembered==null && harvest==null && !unchanged && scanned>=2 &&
                engine.installed && engine.supported && engine.safe() && fallbackBudget.allowed(task,now)
            val world=worldTracker.observe(task,now,finger,result.objects,app.inventory.snapshot(),remembered!=null,harvest!=null,mayReason)
            val route=ReflexPlanner.choose(world)
            trace("GOAP",route.name,metrics="candidates=${world.candidates} stockKnown=${world.stockKnown} changed=${world.sceneChanged} scans=$scanned")
            val tree=Selector(
                Sequence(Condition { route==AgentRoute.MEMORY },Action {
                    val plan=remembered!!
                    memoryAction=true;unknownScans.remove(task);release(first);stage(TaskStage.CONFIRM)
                    main.postDelayed({ if(live(token)) confirmBehavior(token,task,plan) },350)
                    NodeStatus.RUNNING
                }),
                Sequence(Condition { route==AgentRoute.HARVEST },Action {
                    val plan=harvest!!
                    unknownScans.remove(task);trace("REFLEX","OPENCV_LEARNED",plan);release(first);stage(TaskStage.CONFIRM)
                    main.postDelayed({ if(live(token)) confirmLearned(token,plan) },350)
                    NodeStatus.RUNNING
                }),
                Sequence(Condition { route==AgentRoute.REASON && fallbackBudget.consume(task,now) },Action {
                    recentScenes[task]=now to finger;unknownScans.remove(task)
                    // Keep this first observation; loading the model does not restart the planner.
                    needModel(token) { exceptionalPlan(token,task,first,result) }
                    NodeStatus.RUNNING
                }),
                Action {
                    release(first);memoryAction=false
                    unknownScans[task]=scanned.coerceAtMost(2)
                    if(scanned==1 && !unchanged) {
                        trace("REFLEX","SECOND_OBSERVATION");defer(TaskStage.WAIT,1000);again(token,1000)
                    } else {
                        recentScenes[task]=now to finger
                        trace("QUEUE",if(unchanged) "UNCHANGED_SCENE" else "NO_SAFE_LEARNED_ACTION")
                        defer(TaskStage.WAIT,TaskTiming.WAIT_MS)
                        changed("${task.title} • eşleşen güvenli işlem yok; öğretilebilir")
                        again(token,1000)
                    }
                    NodeStatus.RUNNING
                })
            tree.tick()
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
    private fun exceptionalPlan(token:Long,task:FarmTask,first:DebugSnapshot,result:SceneResult) {
        if(!live(token)) return
        modelInFlight=true
            val step=if(harvestPickerVerified) "Only DRAG from visible sickle to a ripe ${pickerItem} tile. Never tap the crop again." else task.instruction
            val prompt="$rules\n$format\nActive user task: ${task.name}. Only goal ${task.goal} or WAIT. $step.\nLast: $last\n"+context(result)
            val schema=AgentResponseSchema.plan()
            schema.getJSONObject("properties").getJSONObject("goal").put("enum",org.json.JSONArray(listOf(task.goal.name,"WAIT")))
            if(task==FarmTask.HARVEST) schema.getJSONObject("properties").getJSONObject("gesture").put("enum",org.json.JSONArray(listOf(if(harvestPickerVerified) "DRAG" else "TAP","WAIT")))

            val at=SystemClock.elapsedRealtime()
            trace("PLAN","START",metrics="candidates=${result.objects.size} image=${first.bitmap.width}x${first.bitmap.height}")
            if(!engine.infer(listOf(first.bitmap),prompt,200,schema) { raw ->
                if(!live(token)) return@infer
                val elapsed=SystemClock.elapsedRealtime()-at
                if(raw==null) { release(first);trace("PLAN","INFERENCE_FAILED");stop("Qwen çıkarımı başarısız.");return@infer }
                val parsed=AgentPlan.parseDetailed(raw,requireBox=false)
                val proposal=parsed.plan
                val metrics="ms=$elapsed chars=${raw.length} candidates=${result.objects.size} itemForm=${parsed.itemForm} itemChars=${parsed.itemChars} rawSource=${parsed.rawSource} rawDestination=${parsed.rawDestination}"
                if(proposal==null) { release(first);rejected(token,"PLAN",parsed.state.name,metrics=metrics);return@infer }
                if(proposal.goal==FarmGoal.WAIT) {
                    release(first);trace("PLAN","WAIT",proposal,metrics)
                    engine.stopAgent();modelReady=false;modelStarting=false;modelInFlight=false
                    if(harvestPickerVerified) { stop("Orak açık ancak güvenli hedef bulunamadı.");return@infer }
                    consecutiveRejects=0;lastReject="WAIT";defer(TaskStage.WAIT,TaskTiming.WAIT_MS);changed("Görev beklemeye alındı");again(token,1000);return@infer
                }
                val plan=resolve(proposal)
                if(plan==null) { release(first);rejected(token,"PLAN","UNKNOWN_OR_AMBIGUOUS_ITEM",proposal,metrics);return@infer }
                val problem=invalidReason(plan)
                if(problem!=null) { release(first);rejected(token,"PLAN",problem,plan,metrics);return@infer }
                if(harvestPickerVerified && plan.harvestTap()) { release(first);rejected(token,"PLAN","PICKER_ALREADY_VERIFIED",plan,metrics);return@infer }
                trace("PLAN","OK",plan,metrics+" catalogId=${plan.item.ifEmpty { "none" }}")
                val geometry=first.geometry
                if(geometry!=null && plan.spec(geometry)!=null && wheatSupported(first.bitmap,plan)) {
                    if(reviewTarget(token,first,plan,"PLAN_PROPOSAL")) return@infer
                    release(first);trace("GROUND","PLAN_PROPOSAL",plan)
                    changed("Qwen hedefi ikinci karede doğruluyor…")
                    main.postDelayed({ if(live(token)) confirm(token,plan,null) },650)
                } else {
                    // Model-selected coarse region is only a search hint. Avoid another full-image pass when possible.
                    val focus=if(plan.harvestTap()) plan.region?.window() else null
                    localize(token,first,plan.copy(box=null,destination=null),focus,false)
                }
            }) { release(first);trace("PLAN","START_FAILED");stop("Qwen çıkarımı başlatılamadı.") }
    }
    private fun learnedHarvest(frame:DebugSnapshot,previous:AgentPlan?=null):AgentPlan? {
        val db=app.farmCatalog ?: return null
        val g=frame.geometry ?: return null
        val examples=index?.learned.orEmpty()
        val w=frame.sourceWidth;val h=frame.sourceHeight
        if(w<=0 || h<=0) return null
        val yolo=frame.objects.filter { it.evidence==ObjectEvidence.YOLO_CANDIDATE }
        // YOLO only prioritizes an already approved OpenCV match; it never authorizes a gesture.
        for(obj in frame.objects.sortedByDescending { candidate -> candidate.confidence +
            if(yolo.any { it.id==candidate.id && com.bulut.cloudbot.vision.sameObject(it.bounds,candidate.bounds) }) 1.0 else 0.0 }) {
            if(obj.evidence!=ObjectEvidence.LOCAL_REFERENCE || obj.confidence<.96) continue
            val ex=examples.firstOrNull { it.reference.id==obj.referenceId && !it.negative && it.state==LearningState.RIPE } ?: continue
            val id=ex.label.id
            if(db.item(id)?.kind!="crop") continue
            val b=obj.bounds
            if(!b.inside(w,h) || learningMatch(examples,frame.objects,id,LearningState.RIPE,b)!=LearningMatch.APPROVED) continue
            val box=AgentBox(b.x*1000/w,b.y*1000/h,(b.x+b.width)*1000/w,(b.y+b.height)*1000/h)
            val plan=AgentPlan(FarmGoal.HARVEST,"TAP",box,null,id,"ripe crop $id","Harvest tool picker appears near selected ripe tile")
            if(plan.spec(g)!=null && invalidReason(plan)==null && wheatSupported(frame.bitmap,plan) && (previous==null || previous.agrees(plan))) return plan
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
    private fun groundPrompt(plan:AgentPlan,focused:Boolean=false):String {
        if(focused && wheatTarget(plan)) return """Locate exactly one visible ripe golden wheat tile. Choose one small tile, not a patch or green grass. Return JSON {"missing":false,"bbox_2d":[left,top,right,bottom]}. Coordinates are integers 0..1000 normalized to the full supplied image, not pixels. If absent, unclear or unsafe, return {"missing":true}."""
        val target=if(plan.gesture=="DRAG")
            "Source: ${plan.evidence}. Destination: ${plan.destinationEvidence}. Return JSON missing(false), bbox_2d(source), destination(box)."
        else "Locate exactly one visible target: ${plan.evidence}. Return JSON {\"missing\":false,\"bbox_2d\":[left,top,right,bottom]}."
        val harvest=if(plan.harvestTap()) " Choose ONE ripe crop tile, not grass, entire patch or screen." else ""
        return "$target Boxes are integers [left,top,right,bottom] normalized 0..1000 over the supplied image, not pixels.$harvest"+
            (if(focused) " This is a magnified search region. Locate a single matching target inside it, never the whole region." else "")+
            " If absent, unclear or unsafe (purchase/premium UI), return {\"missing\":true}."
    }
    private fun inferTarget(frame:DebugSnapshot,plan:AgentPlan,window:TargetWindow?,done:(String?,CropTransform?)->Unit):Boolean {
        val bitmap=frame.bitmap
        val crop=window?.pixels(bitmap.width,bitmap.height)
        val image=if(crop!=null) {
            runCatching { Bitmap.createBitmap(bitmap,crop.left,crop.top,crop.width,crop.height) }.getOrNull() ?: return false
        } else bitmap
        return try { engine.infer(listOf(image),groundPrompt(plan,crop!=null),96) { raw -> done(raw,crop) } }
        finally { if(image!==bitmap) image.recycle() }
    }
    private fun localize(token:Long,first:DebugSnapshot,plan:AgentPlan,window:TargetWindow?,retry:Boolean,refined:Boolean=false) {
        changed("Qwen hedefi görsel olarak konumluyor…"+(if(window!=null) " (yakın bölge)" else if(retry) " (tekrar)" else ""))
        val at=SystemClock.elapsedRealtime()
        trace("GROUND","START",plan,"crop=${if(window!=null) 1 else 0} retry=${if(retry) 1 else 0}")
        if(!inferTarget(first,plan,window) grounding@{ raw,crop ->
            if(!live(token)) return@grounding
            if(raw==null) { release(first);trace("GROUND","INFERENCE_FAILED",plan);stop("Koordinat çıkarımı başarısız.");return@grounding }
            val read=plan.groundDetailed(raw,crop)
            val metrics=groundMetrics(read,"ms=${SystemClock.elapsedRealtime()-at} chars=${raw.length} crop=${if(crop!=null) 1 else 0} retry=${if(retry) 1 else 0}")
            val measured=plan.copy(box=read.box,destination=read.destination)
            val located=read.plan
            if(located==null || !wheatSupported(first.bitmap,located)) {
                val reason=if(located!=null) "WHEAT_CENTER_UNSUPPORTED" else read.state.name
                // A single additional crop around the model proposal may find an actual crop rather than a green edge.
                // This is never a gesture: the mapped box must pass the independent color and new-frame gates.
                if(located!=null && window!=null && !refined && plan.harvestTap() && wheatTarget(plan)) {
                    val focus=located.box?.let { TargetWindow.around(it) }
                    if(focus!=null && focus!=window) {
                        trace("GROUND",reason,measured,metrics);localize(token,first,plan,focus,true,true);return@grounding
                    }
                }
                if(!retry && plan.harvestTap() && window==null && read.state!=GroundState.UNSAFE && read.state!=GroundState.MISSING) {
                    val focus=read.box?.let { TargetWindow.around(it) } ?: plan.region?.window()
                    if(focus!=null) { trace("GROUND",reason,measured,metrics);localize(token,first,plan,focus,true,refined);return@grounding }
                }
                if(!retry && read.state in setOf(GroundState.INVALID_JSON,GroundState.NO_BOX,GroundState.INVALID_BOX,GroundState.BOX_OUTSIDE_LIMITS)) {
                    trace("GROUND",reason,measured,metrics);localize(token,first,plan,window,true);return@grounding
                }
                if(read.state!=GroundState.UNSAFE && reviewTarget(token,first,measured,reason)) return@grounding
                release(first);rejected(token,"GROUND",reason,measured,metrics);return@grounding
            }
            if(reviewTarget(token,first,located,"GROUND_OK")) return@grounding
            release(first);trace("GROUND","OK",located,metrics)
            changed("Qwen hedefi ikinci karede doğruluyor…")
            main.postDelayed({ if(live(token)) confirm(token,located,window) },650)
        }) { release(first);trace("GROUND","START_FAILED",plan);stop("Koordinat çıkarımı başlatılamadı.") }
    }
    private fun confirm(token:Long,plan:AgentPlan,window:TargetWindow?) {
        stage(TaskStage.CONFIRM)
        scene(token) { frame,_ ->
            val at=SystemClock.elapsedRealtime()
            trace("CONFIRM","START",plan,"crop=${if(window!=null) 1 else 0}")
            if(!inferTarget(frame,plan,window) confirmation@{ raw,crop ->
                if(!live(token)) return@confirmation
                if(raw==null) { release(frame);trace("CONFIRM","INFERENCE_FAILED",plan);stop("İkinci çıkarım başarısız.");return@confirmation }
                val read=plan.groundDetailed(raw,crop)
                val second=read.plan
                val metrics=groundMetrics(read,"ms=${SystemClock.elapsedRealtime()-at} chars=${raw.length} crop=${if(crop!=null) 1 else 0}")
                if(second==null) {
                    val measured=plan.copy(box=read.box,destination=read.destination)
                    if(read.state!=GroundState.UNSAFE && reviewTarget(token,frame,measured,read.state.name)) return@confirmation
                    release(frame);rejected(token,"CONFIRM",read.state.name,measured,metrics);return@confirmation
                }
                val problem=invalidReason(second)
                if(problem!=null || !plan.agrees(second) || !wheatSupported(frame.bitmap,second)) {
                    val reason=problem ?: if(!plan.agrees(second)) "BOX_DISAGREEMENT" else "WHEAT_CENTER_UNSUPPORTED"
                    if(problem==null && reviewTarget(token,frame,second,reason)) return@confirmation
                    release(frame);rejected(token,"CONFIRM",reason,second,metrics+" firstCenter=${plan.box?.x ?: 0.0},${plan.box?.y ?: 0.0}");return@confirmation
                }
                if(reviewTarget(token,frame,second,"CONFIRM_OK")) return@confirmation
                trace("CONFIRM","OK",second,metrics)
                fresh(token,frame,second)
            }) { release(frame);trace("CONFIRM","START_FAILED",plan);stop("İkinci çıkarım başlatılamadı.") }
        }
    }
    /** Review a specific TAP target only. Approval saves evidence, never approves a gesture.
     * Each review invalidates the old generation and all its queued callbacks. */
    private fun reviewTarget(token:Long,frame:DebugSnapshot,plan:AgentPlan,reason:String):Boolean {
        if(!live(token) || learningPending) return true
        if(plan.gesture!="TAP" && !(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG")) return false
        val db=app.farmCatalog ?: return false
        // A recipe product is not necessarily the physical machine being tapped.
        // For non-harvest actions learn only an explicitly resolved visual target.
        val targetId=if(plan.goal==FarmGoal.HARVEST) plan.item else aliases.resolve(plan.evidence).orEmpty()
        if(targetId.isEmpty()) return false
        val name=db.item(targetId)?.name ?: db.domains.firstOrNull { it.id==targetId }?.name ?: return false
        val bitmap=frame.bitmap
        // A harvest drag's crop is the destination, not the sickle.
        val targetBox=if(plan.gesture=="DRAG") plan.destination else plan.box
        val region=learningRegion(targetBox,bitmap.width,bitmap.height) ?: run {
            if(reason in setOf("PLAN_PROPOSAL","GROUND_OK","CONFIRM_OK")) {
                release(frame);rejected(token,"LEARN","NO_VALID_CROP",plan);return true
            }
            return false
        }
        val state=if(plan.goal==FarmGoal.HARVEST) LearningState.RIPE else LearningState.UNKNOWN
        val sourceRegion=learningRegion(targetBox,frame.sourceWidth,frame.sourceHeight)
        val examples=index?.learned.orEmpty()
        val digest=if(examples.isEmpty()) null else try { learningDigest(bitmap,region) }
            catch(_:OutOfMemoryError) { null }
        val matched=learningMatch(examples,if(sourceRegion==null) emptyList() else frame.objects,targetId,state,sourceRegion ?: region,digest)
        if(matched==LearningMatch.NEGATIVE) {
            release(frame);rejected(token,"LEARN","NEGATIVE_MATCH",plan);return true
        }
        if(matched==LearningMatch.APPROVED) return false
        val proposed=LearningLabel(targetId,name)
        val choices=(db.items.map { LearningLabel(it.id,it.name) }+
            db.domains.map { LearningLabel(it.id,it.name) }+
            listOf(LearningLabel("local_decor_flower","Dekoratif çiçek"),
                LearningLabel("local_decor_grass","Çim / ot"),
                LearningLabel("local_decor_other","Diğer dekorasyon"))).distinctBy { it.id }.sortedBy { it.name }
        stage(TaskStage.REVIEW)
        learningPending=true
        val reviewToken=++generation
        trace("LEARN","WAIT_USER",plan,"reason=$reason")
        val request=LearningReview(frame,region,proposed,state,reason+" • "+(if(plan.gesture=="DRAG") plan.destinationEvidence else plan.evidence).take(100),choices)
        changed("Görsel öğrenme • Onay bekleniyor • Dokunma durdu")
        val shown=try {
            review(request) { decision ->
                if(!live(reviewToken) || !learningPending) return@review
                if(decision==null) { stop("Görsel öğrenme iptal edildi.");return@review }
                val approved=if(decision.negative) decision.copy(region=region,label=proposed,state=state) else decision
                if(choices.none { it==approved.label } ||
                    !validReferenceCrop(approved.region,bitmap.width,bitmap.height)) {
                    stop("Geçersiz görsel seçim; kayıt yapılmadı.");return@review
                }
                // The worker owns its own immutable bitmap. The overlay and original frame close first.
                val copy=try { bitmap.copy(Bitmap.Config.ARGB_8888,false) } catch (_:OutOfMemoryError) { null }
                if(copy==null) { stop("Görsel hafıza için yeterli bellek yok.");return@review }
                dismissReview()
                release(frame)
                changed("Onaylanan örnek kaydediliyor…")
                app.visualReferences.worker.execute {
                    val saved=try { app.visualLearning.save(copy,approved) }
                    catch(e:Exception) { app.errors.record(ErrorCode.REFERENCE_FAILED,e);null }
                    catch(e:OutOfMemoryError) { app.errors.record(ErrorCode.REFERENCE_FAILED,e);null }
                    finally { copy.recycle() }
                    main.post {
                        if(!live(reviewToken) || !learningPending) return@post
                        learningPending=false
                        if(saved==null) { trace("LEARN","SAVE_FAILED",plan);stop("Görsel örnek kaydedilemedi.");return@post }
                        trace("LEARN",if(saved) "SAVED" else "DUPLICATE",plan,"negative=${approved.negative} state=${approved.state.name}")
                        last=if(approved.negative) "User rejected previous visual target. Choose a different target, never act on a rejected match."
                            else "User labeled previous visual example. Use fresh visual candidates; no action was taken."
                        lastReject="";consecutiveRejects=0;offset=0
                        // Refresh reference index, then take a new capture. Never replay the old plan.
                        activeTask?.let { recentScenes.remove(it) }
                        main.postDelayed({ if(live(reviewToken)) prepare(reviewToken) },500)
                    }
                }
            }
        } catch(e:Exception) { app.errors.record(ErrorCode.REFERENCE_FAILED,e);false }
        if(!shown) stop("Görsel onay penceresi açılamadı; dokunulmadı.")
        else watchdog(reviewToken)
        return true
    }

    private fun clearPath(g:com.bulut.cloudbot.access.GestureSpec):Boolean {
        val steps=kotlin.math.ceil(kotlin.math.max(kotlin.math.abs(g.endX-g.x),kotlin.math.abs(g.endY-g.y))/8.0).toInt().coerceAtLeast(1)
        return (0..steps).all { i -> val t=i.toFloat()/steps;canTap(g.x+(g.endX-g.x)*t,g.y+(g.endY-g.y)*t) }
    }
    private fun fresh(token:Long,before:DebugSnapshot,plan:AgentPlan) {
        if(!live(token) || learningPending) return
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
            if(screenDiff>11.0 || areaDiff>13.0 || endDiff>13.0) {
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
                if(!live(token) || learningPending) return@post
                if(SystemClock.elapsedRealtime()-at>500 || !clearPath(gesture) || !resourcesSafe()) {
                    release(before);rejected(token,"DISPATCH","STALE_OR_OVERLAY",plan);return@post
                }
                if(invalidReason(plan)!=null) { release(before);stop("Görev kapsamı değişti.");return@post }
                stage(TaskStage.ACTION_PENDING)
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
                else trace("DISPATCH","ACCEPTED",plan)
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
                    harvestPickerVerified=true;pickerItem=tap.item;stage(TaskStage.PICKER_VERIFIED)
                    trace("REFLEX","MEMORY_PICKER",drag)
                    if(invalidReason(drag)!=null) { release(frame);stop("Hasat görevi kapsam dışı.");return@scene }
                    if(reviewTarget(token,frame,drag,"CONFIRM_OK")) return@scene
                    main.postDelayed({ if(live(token)) fresh(token,frame,drag) },550)
                    return@scene
                }
            }
            needModel(token) { locatePicker(token,before,tap,frame,original) }
        }
    }
    private fun locatePicker(token:Long,before:DebugSnapshot,tap:AgentPlan,frame:DebugSnapshot,original:AgentBox) {
            val at=SystemClock.elapsedRealtime()
            val prompt="""Find ONLY the visible harvest sickle/scythe tool icon newly opened by selecting a ripe ${tap.item} crop. Return {"safe":true,"missing":false,"bbox_2d":[left,top,right,bottom]} using integers 0..1000 on this image. Tight icon bounds only, not the crop or whole picker. If no unmistakable sickle, or purchase/currency/dialog UI is visible, return {"missing":true}."""
            // Parse the source as a bounded single box; destination is independently retained.
            val sourceQuery=AgentPlan(FarmGoal.HARVEST,"TAP",null,null,tap.item,"sickle","visible sickle")
            if(!engine.infer(listOf(frame.bitmap),prompt,80) { raw ->
                if(!live(token)) return@infer
                val read=raw?.let { sourceQuery.groundDetailed(it) }
                val source=read?.plan?.box
                val safe=raw?.let { AgentPlan.obj(it)?.opt("safe")==true }==true
                val diff=source?.let { AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,it),AgentFingerprint.local(frame.bitmap,it)) } ?: 0.0
                val drag=AgentPlan(FarmGoal.HARVEST,"DRAG",source,original,tap.item,"visible sickle","Selected ripe crop harvested","ripe crop ${tap.item}")
                val g=frame.geometry
                val reason=when {
                    !safe || source==null -> "SICKLE_NOT_CONFIRMED"
                    !PickerGate.valid(source,original,diff) -> "SICKLE_NOT_NEW_OR_TOO_CLOSE"
                    g==null || drag.spec(g)==null -> "INVALID_DRAG"
                    !wheatSupported(frame.bitmap,drag) -> "CROP_NOT_SUPPORTED"
                    else -> null
                }
                trace("PICKER",reason ?: "VISIBLE",drag,"ms=${SystemClock.elapsedRealtime()-at} sinceTapMs=${SystemClock.elapsedRealtime()-harvestOpenedAt} sourceDiff=$diff raw=${read?.rawSource ?: "none"}")
                release(before)
                if(reason!=null) { release(frame);stop("Orak doğrulanamadı: $reason; tekrar dokunulmadı.");return@infer }
                harvestPickerVerified=true;pickerItem=tap.item;stage(TaskStage.PICKER_VERIFIED)
                if(invalidReason(drag)!=null) { release(frame);stop("Hasat görevi kapsam dışı.");return@infer }
                // The crop was approved before TAP; recheck current evidence including negative examples.
                if(reviewTarget(token,frame,drag,"CONFIRM_OK")) return@infer
                trace("CONFIRM","PICKER_AND_PRIOR_CROP",drag)
                main.postDelayed({ if(live(token)) fresh(token,frame,drag) },550)
            }) { release(before);release(frame);stop("Orak çıkarımı başlatılamadı.") }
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
        if(plan.harvestTap()) {
            harvestOpenedAt=SystemClock.elapsedRealtime()
            stage(TaskStage.FOLLOWUP)
            picker(token,before,plan)
            return
        }
        changed("Sonuç görsel hafızayla doğrulanıyor…")
        verifyWithModel(token,before,plan)
    }
    private fun verifyWithModel(token:Long,before:DebugSnapshot,plan:AgentPlan) {
        verificationFrame(token) { after ->
            if(memoryAction) {
                val task=activeTask
                val ok=task!=null && app.taskBehavior.verify(task,plan,before,after)
                trace("VERIFY",if(ok) "TASK_MEMORY_MATCH" else "TASK_MEMORY_REJECT",plan)
                memoryAction=false
                finishVerification(token,before,after,plan,ok,learn=false)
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
                finishVerification(token,before,after,plan,true,learn=false)
                return@verificationFrame
            }
            needModel(token) {
            val prompt="Compare image 1 BEFORE and image 2 AFTER. Executed ${plan.goal} on ${plan.evidence}. Expected: ${plan.expected}. Did that exact visible result occur? Do not infer from a touch or ambiguous change. Return JSON {\"verified\":true} only if visible evidence proves it; otherwise {\"verified\":false}."
            val at=SystemClock.elapsedRealtime()
            if(!engine.infer(listOf(before.bitmap,after.bitmap),prompt,64) { raw ->
                if(!live(token)) return@infer
                val modelVerified=raw?.let { AgentPlan.obj(it)?.opt("verified")==true }==true
                val ok=changedPixels && modelVerified
                trace("VERIFY",if(ok) "OK" else if(!changedPixels) "NO_PIXEL_CHANGE" else "MODEL_UNVERIFIED",plan,"ms=${SystemClock.elapsedRealtime()-at} model=${if(modelVerified) 1 else 0} pixels=${if(changedPixels) 1 else 0}")
                finishVerification(token,before,after,plan,ok)
            }) { release(before);release(after);stop("Sonuç çıkarımı başlatılamadı.") }
            }
        }
    }
    private fun finishVerification(token:Long,before:DebugSnapshot,after:DebugSnapshot,plan:AgentPlan,ok:Boolean,learn:Boolean=true) {
                if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG" && plan.box!=null && plan.destination!=null) {
                    if(ok && learn) {
                        val stored=behavior.save(plan.item,plan.box,plan.destination,before,after)
                        trace("MEMORY",if(stored) "TRANSITION_SAVED" else "TRANSITION_NOT_DISTINCT",plan)
                    } else if(!ok) behavior.retire(plan.item,plan.box,plan.destination,before)
                }
                if(ok && learn && plan.goal!=FarmGoal.HARVEST && plan.gesture=="TAP") {
                    val task=activeTask
                    val id=aliases.resolve(plan.evidence).orEmpty()
                    val region=learningRegion(plan.box,before.sourceWidth,before.sourceHeight)
                    if(task!=null && id.isNotEmpty() && region!=null &&
                        learningMatch(index?.learned.orEmpty(),before.objects,id,LearningState.UNKNOWN,region)==LearningMatch.APPROVED) {
                        trace("MEMORY",if(app.taskBehavior.save(task,plan,before,after)) "TASK_TRANSITION_SAVED" else "TASK_TRANSITION_NOT_DISTINCT",plan)
                    }
                }
                release(before);release(after)
                val key=if(ok) "verified" else "failed"
                prefs.edit().putInt(key,(prefs.getInt(key,0)+1).coerceAtMost(1000000)).apply()
                if(!ok) {
                    app.errors.record(ErrorCode.DECISION_FAILED,IllegalStateException("Action result unverified"))
                    stop("İşlem sonucu doğrulanamadı; tekrar edilmedi.");return
                }
                if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG") {
                    val memory="harvest_success_"+plan.item
                    prefs.edit().putInt(memory,(prefs.getInt(memory,0)+1).coerceAtMost(1000000)).apply()
                    trace("MEMORY","HARVEST_SUCCESS",plan,"sinceTapMs=${SystemClock.elapsedRealtime()-harvestOpenedAt}")
                }
                if(modelReady || modelStarting || modelInFlight) { engine.stopAgent();modelReady=false;modelStarting=false;modelInFlight=false }
                actions++;consecutiveRejects=0;lastReject="";harvestPickerVerified=false;last="Verified ${plan.goal}: ${plan.expected}"
                activeTask?.let { recentScenes.remove(it) }
                if(followups<8 && (TaskPolicy.intermediate(plan) || (!learn && plan.expected=="open next taught stage"))) {
                    followups++;stage(TaskStage.FOLLOWUP)
                } else defer(TaskStage.VERIFIED,if(plan.goal==FarmGoal.HARVEST) TaskTiming.HARVEST_SUCCESS_MS else TaskTiming.SUCCESS_MS)
                changed("Görev adımı doğrulandı • $actions")
                // Rotate the optional local-reference page. Model and inference process stay loaded.
                if(actions%8==0 && (index?.references?.size ?: 0)>4) {
                    offset+=4;main.postDelayed({ if(live(token)) prepare(token) },1800)
                } else again(token,if(plan.goal==FarmGoal.HARVEST) 1600 else 1800)
    }
}

