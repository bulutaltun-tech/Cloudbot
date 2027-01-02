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

/** User-selected queue; learned visual evidence drives planning without bypassing safety gates. */
class AutomationRunner(
    private val app: CloudBotApplication,
    private val canTap: (Float,Float)->Boolean,
    private val review: (LearningReview,(LearningDecision?)->Unit)->Boolean,
    private val dismissReview: ()->Unit,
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
    private var followups=0
    private var harvestOpenedAt=0L
    private val worldTracker=WorldTracker()
    private val unknownScans=mutableMapOf<FarmTask,Int>()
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
        trace("STOCK",if(agreed.isNotEmpty()) "TWO_FRAME_MATCH" else if(reading!=null) "AWAIT_SECOND" else "NO_CONTEXT_PAIR",
            metrics="context=${reading?.context ?: "none"} numbers=${frame.numbers.size} pairs=${reading?.counts?.size ?: 0} confirmed=${agreed.size} ids=${agreed.entries.take(8).joinToString(",") { "${it.key}:${it.value}" }}")
        return agreed
    }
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
        stage(value,delay);activeTask=null;harvestPickerVerified=false;pickerItem=null;followups=0;memoryAction=false;builtinAction=false
    }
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
    private val prefs=app.getSharedPreferences("reflex_agent_history",android.content.Context.MODE_PRIVATE)

    fun start() {
        if(running) return
        if(CloudAccessService.targetPackage!=GAME_PACKAGE || CloudAccessService.activePackage()!=GAME_PACKAGE) {
            changed("Görev motoru yalnızca Hay Day ekranında başlatılır.");return
        }
        if(app.tasks.selected().isEmpty()) { changed("Önce Görev yönetiminden görev seç.");return }
        if(!resourcesSafe()) { changed("RAM/sıcaklık koşulları sağlanmadı.");return }
        running=true;learningPending=false;actions=0;attempt=0;consecutiveRejects=0;lastReject="";harvestPickerVerified=false;offset=0
        app.tasks.resetInterrupted();activeTask=null;pickerItem=null;followups=0;recentScenes.clear();unknownScans.clear();worldTracker.reset();memoryAction=false;builtinAction=false;lastStock=null;lastStockGeometry=null;lastStockAt=0
        val token=++generation
        changed("Refleks görev motoru hazırlanıyor…")
        prepare(token)
        watchdog(token)
    }
    fun stop(message:String="Görev motoru durduruldu.") {
        if(!running) return
        trace("SESSION","STOP",metrics="attempts=$attempt verified=$actions")
        stage(TaskStage.INTERRUPTED,TaskTiming.REJECT_MS);activeTask=null;pickerItem=null
        running=false;generation++
        if(learningPending) { learningPending=false;dismissReview() }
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
        app.errors.recordAgent(phase,"attempt=$attempt reason=$reason task=${activeTask?.name ?: "none"} goal=${plan?.goal?.name ?: "none"} gesture=${plan?.gesture ?: "none"} source=${box(plan?.box)} destination=${box(plan?.destination)} $metrics")
    }
    private fun rejected(token:Long,phase:String,reason:String,plan:AgentPlan?=null,metrics:String="",delay:Long=2600) {
        trace(phase,reason,plan,metrics)
        lastReject="$phase/$reason"
        consecutiveRejects++
        changed("Görev motoru: $lastReject • dokunulmadı")
        if(harvestPickerVerified || (builtinAction && plan?.gesture=="DRAG")) {
            stop("Seçim aşaması doğrulanamadı; tekrar dokunulmadı.");return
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
            frames.add(frame)
            val fields=result.objects.filter { it.evidence==ObjectEvidence.FIELD_PATTERN }
            trace("SCENE","READY",metrics="ms=${result.elapsedMs} candidates=${result.objects.size} rf=${result.objects.count { it.evidence==ObjectEvidence.RF_DETR_CANDIDATE }} fields=${FieldState.entries.joinToString(",") { state -> "${state.name}:${fields.count { it.fieldState==state }}" }} refs=${result.scannedReferences} ocr=$useOcr")
            if(useOcr) observeStock(frame)
            done(frame,result)
        }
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
            val builtin=BuiltInReflex.open(task,result.objects,first.sourceWidth,first.sourceHeight,cropIds)
            val audited=task==FarmTask.STOCK_AUDIT && stockReading(first)?.context?.startsWith("visual:stock-header:")==true
            val scanned=(unknownScans[task] ?: 0)+1
            val previous=recentScenes[task]
            val unchanged=previous!=null && TaskTiming.suppressSameScene(now,previous.first,AgentFingerprint.difference(previous.second,finger))
            val world=worldTracker.observe(task,now,finger,result.objects,app.inventory.snapshot(),remembered!=null,harvest!=null,builtin!=null)
            val route=ReflexPlanner.choose(world)
            trace("GOAP",route.name,metrics="candidates=${world.candidates} stockKnown=${world.stockKnown} changed=${world.sceneChanged} scans=$scanned")
            val tree=Selector(
                Sequence(Condition { audited },Action {
                    val initial=stockReading(first)
                    val geometry=first.geometry
                    release(first);stage(TaskStage.CONFIRM)
                    main.postDelayed({ if(live(token)) scene(token) { frame,_ ->
                        val agreed=if(geometry==frame.geometry) VisualStock.consensus(initial,stockReading(frame)) else emptyMap()
                        release(frame)
                        trace("STOCK_AUDIT",if(agreed.isNotEmpty()) "VERIFIED_READ" else "UNCONFIRMED",metrics="items=${agreed.size}")
                        if(agreed.isNotEmpty()) { actions++;defer(TaskStage.VERIFIED,TaskTiming.WAIT_MS) }
                        else defer(TaskStage.WAIT,TaskTiming.WAIT_MS)
                        again(token,1000)
                    } },350)
                    NodeStatus.RUNNING
                }),
                Sequence(Condition { route==AgentRoute.BUILTIN },Action {
                    val plan=builtin!!
                    builtinAction=true;unknownScans.remove(task);release(first);stage(TaskStage.CONFIRM)
                    trace("REFLEX","BUILTIN_TILE",plan)
                    main.postDelayed({ if(live(token)) confirmBuiltin(token,task,plan) },350)
                    NodeStatus.RUNNING
                }),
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
                Action {
                    release(first);memoryAction=false
                    unknownScans[task]=scanned.coerceAtMost(1000000)
                    if(scanned==1 && !unchanged) {
                        trace("REFLEX","SECOND_OBSERVATION");defer(TaskStage.WAIT,1000);again(token,1000)
                    } else {
                        recentScenes[task]=now to finger
                        trace("QUEUE",if(unchanged) "UNCHANGED_SCENE" else "NO_SAFE_ROUTINE_OR_MEMORY")
                        defer(TaskStage.WAIT,TaskTiming.WAIT_MS)
                        changed("${task.title} • güvenli hedef / gerekli ekran kanıtı yok")
                        again(token,1000)
                    }
                    NodeStatus.RUNNING
                })
            tree.tick()
        }
    }
    private fun confirmBuiltin(token:Long,task:FarmTask,first:AgentPlan) {
        scene(token) { frame,_ ->
            val plan=BuiltInReflex.open(task,frame.objects,frame.sourceWidth,frame.sourceHeight,cropIds,first)
            if(plan==null || invalidReason(plan)!=null) {
                release(frame);rejected(token,"CONFIRM","BUILTIN_DISAGREEMENT",first);return@scene
            }
            trace("CONFIRM","BUILTIN_TWO_FRAMES",plan)
            fresh(token,frame,plan)
        }
    }
    private fun builtinPicker(token:Long,before:DebugSnapshot,tap:AgentPlan) {
        stage(TaskStage.FOLLOWUP)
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
                    trace("PICKER","BUILTIN_UNCONFIRMED",tap,"stockConfirmed=${stocks.size} initial=${initial!=null} current=${drag!=null}")
                    release(frame);stop("Ekim/hasat aracı veya stok doğrulanamadı; tekrar dokunulmadı.");return@scene
                }
                if(tap.goal==FarmGoal.HARVEST) { harvestPickerVerified=true;pickerItem=tap.item }
                stage(TaskStage.PICKER_VERIFIED)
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
            if(behavior.hasPickerExample(id,box,frame) && plan.spec(g)!=null && invalidReason(plan)==null && wheatSupported(frame.bitmap,plan) && (previous==null || previous.agrees(plan))) return plan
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
            if(reason=="CONFIRM_OK") {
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
                        lastReject="";consecutiveRejects=0;offset=0
                        // Do not resume a partially completed harvest with the picker still open.
                        if(harvestPickerVerified) { stop("Örnek kaydedildi; orak açık. Öğretme modundan yeni örnek al veya oyunu normal duruma getir.");return@post }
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
                    main.postDelayed({ if(live(token)) fresh(token,frame,drag) },550)
                    return@scene
                }
            }
            release(before);release(frame)
            trace("PICKER","NO_TAUGHT_PICKER",tap)
            stop("Orak için öğrenilmiş güvenli eşleşme yok; öğretme modunu kullan. Tekrar dokunulmadı.")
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
        if(builtinAction) {
            if(plan.gesture=="TAP") {
                if(plan.harvestTap()) harvestOpenedAt=SystemClock.elapsedRealtime()
                builtinPicker(token,before,plan);return
            }
            // A successful dispatch might consume stock even if the result is uncertain.
            if(plan.item.isNotEmpty()) runCatching { app.inventory.invalidateVisual(plan.item) }.onFailure { app.errors.record(ErrorCode.DECISION_FAILED,it) }
            lastStock=null;lastStockGeometry=null;lastStockAt=0
            scene(token) { after,_ ->
                val target=plan.destination
                val changed=if(target!=null) AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,target),AgentFingerprint.local(after.bitmap,target)) else 0.0
                val ok=before.geometry==after.geometry && BuiltInReflex.verified(plan,after.objects,after.sourceWidth,after.sourceHeight,changed)
                trace("VERIFY",if(ok) "BUILTIN_STATE_TRANSITION" else "BUILTIN_STATE_UNCONFIRMED",plan,"targetDiff=$changed")
                finishVerification(token,before,after,plan,ok)
            }
            return
        }
        if(plan.harvestTap()) {
            harvestOpenedAt=SystemClock.elapsedRealtime()
            stage(TaskStage.FOLLOWUP)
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
                actions++;consecutiveRejects=0;lastReject="";harvestPickerVerified=false
                activeTask?.let { recentScenes.remove(it) }
                if(followups<8 && (TaskPolicy.intermediate(plan) || plan.expected=="open next taught stage")) {
                    followups++;stage(TaskStage.FOLLOWUP)
                } else defer(TaskStage.VERIFIED,if(plan.goal==FarmGoal.HARVEST) TaskTiming.HARVEST_SUCCESS_MS else TaskTiming.SUCCESS_MS)
                changed("Görev adımı doğrulandı • $actions")
                // Rotate the optional local-reference page.
                if(actions%8==0 && (index?.references?.size ?: 0)>4) {
                    offset+=4;main.postDelayed({ if(live(token)) prepare(token) },1800)
                } else again(token,if(plan.goal==FarmGoal.HARVEST) 1600 else 1800)
    }
}

