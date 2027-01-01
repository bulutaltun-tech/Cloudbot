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
    private var detector: LocalYolo?=null
    private var detectorConfigured=false
    private var modelReady=false
    private var modelStarting=false
    private var harvestOpenedAt=0L
    private val recentScenes=mutableMapOf<FarmTask,Pair<Long,IntArray>>()
    private fun stage(value:TaskStage,delay:Long=0) {
        activeTask?.let { app.tasks.record(it,value,if(delay>0) System.currentTimeMillis()+delay else 0) }
    }
    private fun defer(value:TaskStage,delay:Long) {
        stage(value,delay);activeTask=null;harvestPickerVerified=false;pickerItem=null;followups=0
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
    private val prefs=app.getSharedPreferences("qwen_agent_history",android.content.Context.MODE_PRIVATE)

    fun start() {
        if(running) return
        if(CloudAccessService.targetPackage!=GAME_PACKAGE || CloudAccessService.activePackage()!=GAME_PACKAGE) {
            changed("Qwen yalnızca Hay Day ekranında başlatılır.");return
        }
        if(app.tasks.selected().isEmpty()) { changed("Önce Görev yönetiminden görev seç.");return }
        detectorConfigured=LocalYolo.present(app)
        val needsQwen=(!detectorConfigured || app.tasks.selected().any { it!=FarmTask.HARVEST })
        if(needsQwen && !engine.installed) { changed("Uygun yerel hasat modeli bulunamadı veya Qwen gerektiren görev seçildi. Ayarlardan görsel modeli indir.");return }
        if((needsQwen && !engine.supported) || !engine.safe()) { changed("ARM64/RAM/sıcaklık koşulları sağlanmadı.");return }
        running=true;modelReady=false;modelStarting=false;learningPending=false;actions=0;attempt=0;consecutiveRejects=0;lastReject="";harvestPickerVerified=false;last="No previous action.";offset=0
        app.tasks.resetInterrupted();activeTask=null;pickerItem=null;followups=0;recentScenes.clear()
        val token=++generation
        changed(if(detectorConfigured) "Yerel ONNX görev motoru hazırlanıyor…" else "ONNX ağırlığı yok • mevcut OpenCV/Qwen motoru hazırlanıyor…")
        prepare(token)
        watchdog(token)
    }
    /** Do not load the large visual model until visual evidence actually needs it. */
    private fun needModel(token:Long,done:()->Unit) {
        if(!live(token)) return
        if(modelReady && engine.agentRunning) { done();return }
        if(modelStarting) { stop("Model hazırlama çakışması.");return }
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
    fun stop(message:String="Qwen durduruldu.") {
        if(!running) return
        trace("SESSION","STOP",metrics="attempts=$attempt verified=$actions")
        stage(TaskStage.INTERRUPTED,TaskTiming.REJECT_MS);activeTask=null;pickerItem=null
        running=false;generation++
        if(learningPending) { learningPending=false;dismissReview() }
        engine.stopAgent()
        detector?.let { local -> app.visualReferences.worker.execute { runCatching { local.close() } } };detector=null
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
        if(!engine.safe() || (modelReady && !engine.agentRunning)) {
            val mem=android.app.ActivityManager.MemoryInfo()
            app.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(mem)
            val thermal=if(android.os.Build.VERSION.SDK_INT>=29) app.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus else null
            trace("RESOURCE","WATCHDOG_STOP",metrics="availableMB=${mem.availMem/1048576} lowMemory=${mem.lowMemory} thermal=$thermal agentRunning=${engine.agentRunning}")
            stop("RAM, sıcaklık veya model oturumu sınırı.");return
        }
        main.postDelayed({ watchdog(token) },1000)
    }
    private fun prepare(token:Long) {
        val loadDetector=detectorConfigured && detector==null
        app.visualReferences.worker.execute {
            val loaded=if(loadDetector) runCatching { LocalYolo.load(app) } else null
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
                if(!live(token)) { hints.forEach { it.bitmap.recycle() };loaded?.getOrNull()?.let { local -> app.visualReferences.worker.execute { runCatching { local.close() } } };return@post }
                if(loaded!=null) {
                    detector=loaded.getOrNull()
                    if(detector==null) { hints.forEach { it.bitmap.recycle() };trace("ONNX","LOAD_FAILED");stop("Yerel model doğrulanamadı; dokunulmadı.");return@post }
                    trace("ONNX","READY")
                }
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
        last="No action. Reason: $lastReject. Choose a different visible safe target or WAIT."
        changed("Qwen: $lastReject • dokunulmadı")
        if(harvestPickerVerified) {
            if(consecutiveRejects>=2) { stop("Orak aşaması doğrulanamadı; tekrar dokunulmadı.");return }
        } else defer(TaskStage.REJECTED,TaskTiming.REJECT_MS)
        if(consecutiveRejects>=6) { stop("Qwen 6 kez adım doğrulayamadı: $lastReject. Hata günlüğünü incele.");return }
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
            if(task==FarmTask.HARVEST && detector!=null) {
                if(harvestPickerVerified) { release(first);stop("Orak adımı kesildi; güvenli şekilde durduruldu.");return@scene }
                fastHarvest(token,first);return@scene
            }
            if(task==FarmTask.HARVEST && !harvestPickerVerified) {
                val fast=learnedHarvest(first)
                if(fast!=null) {
                    trace("PLAN","OPENCV_LEARNED",fast);release(first);stage(TaskStage.CONFIRM)
                    main.postDelayed({ if(live(token)) confirmLearned(token,fast) },550)
                    return@scene
                }
            }
            if(!modelReady) {
                release(first)
                needModel(token) { cycle(token) }
                return@scene
            }
            val previous=recentScenes[task]
            if(!harvestPickerVerified && previous!=null && TaskTiming.suppressSameScene(now,previous.first,AgentFingerprint.difference(previous.second,finger))) {
                release(first);trace("QUEUE","UNCHANGED_SCENE");defer(TaskStage.WAIT,TaskTiming.WAIT_MS);again(token,1000);return@scene
            }
            recentScenes[task]=now to finger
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
    }
    /** Run the detector on a private copy. Cancellation never races the capture bitmap or native session. */
    private fun detect(token:Long,frame:DebugSnapshot,done:(List<YoloHit>)->Unit) {
        val local=detector ?: run { stop("ONNX modeli hazır değil.");return }
        val copy=try { frame.bitmap.copy(Bitmap.Config.ARGB_8888,false) } catch(_:OutOfMemoryError) { null }
        if(copy==null) { stop("ONNX görüntüsü için bellek yok.");return }
        app.visualReferences.worker.execute {
            val at=SystemClock.elapsedRealtime()
            val result=try { runCatching { local.detect(copy) } } finally { copy.recycle() }
            main.post {
                if(!live(token)) return@post
                val hits=result.getOrNull()
                trace("ONNX",if(hits==null) "INFERENCE_FAILED" else "DETECTED",metrics="ms=${SystemClock.elapsedRealtime()-at} count=${hits?.size ?: 0}")
                if(hits==null) { stop("ONNX çıkarımı başarısız; dokunulmadı.");return@post }
                if(hits.any { it.label=="unsafe_ui" }) { stop("Güvensiz pencere algılandı; dokunulmadı.");return@post }
                done(hits)
            }
        }
    }
    private fun ripeFor(hit:YoloHit,item:String)=hit.label=="ripe_$item" || hit.label=="mature_crop" || hit.label=="first_mature_crop"
    private fun fastPlan(frame:DebugSnapshot,hits:List<YoloHit>):AgentPlan? {
        if(hits.any { it.label=="tool_foice" }) return null
        // A generic mature-crop label is not a crop identity. Retain user-approved references.
        val learned=learnedHarvest(frame)
        if(learned!=null && hits.any { ripeFor(it,learned.item) && learned.box?.agrees(it.box)==true } &&
            hits.none { it.label in setOf("empty_field","first_empty_field") && learned.box?.agrees(it.box)==true }) return learned
        val db=app.farmCatalog ?: return null
        val g=frame.geometry ?: return null
        for(hit in hits.filter { it.label.startsWith("ripe_") }) {
            val id=hit.label.removePrefix("ripe_")
            if(db.item(id)?.kind!="crop" || hits.any { it.label!=hit.label && (it.label.startsWith("ripe_") || it.label in setOf("empty_field","first_empty_field")) && hit.box.agrees(it.box) }) continue
            val plan=AgentPlan(FarmGoal.HARVEST,"TAP",hit.box,null,id,"ripe crop $id","Harvest tool picker appears near selected ripe tile")
            if(plan.spec(g)!=null && invalidReason(plan)==null && wheatSupported(frame.bitmap,plan)) return plan
        }
        return null
    }
    private fun fastHarvest(token:Long,frame:DebugSnapshot) {
        detect(token,frame) { hits ->
            val plan=fastPlan(frame,hits)
            if(plan==null) { release(frame);trace("ONNX","NO_APPROVED_RIPE");defer(TaskStage.WAIT,TaskTiming.WAIT_MS);again(token,1000);return@detect }
            if(reviewTarget(token,frame,plan,"CONFIRM_OK")) return@detect
            release(frame);stage(TaskStage.CONFIRM)
            main.postDelayed({ if(live(token)) scene(token) { next,_ ->
                detect(token,next) confirmDetection@{ second ->
                    val found=fastPlan(next,second)
                    if(found==null || !plan.agrees(found)) { release(next);rejected(token,"ONNX","TARGET_DISAGREEMENT",plan);return@confirmDetection }
                    if(reviewTarget(token,next,found,"CONFIRM_OK")) return@confirmDetection
                    main.postDelayed({ if(live(token)) fresh(token,next,found) },550)
                }
            } },550)
        }
    }
    private fun fastPicker(token:Long,before:DebugSnapshot,tap:AgentPlan) {
        scene(token) { frame,_ ->
            detect(token,frame) { hits ->
                val original=tap.box
                val source=hits.filter { it.label=="tool_foice" }.singleOrNull()?.box
                val diff=source?.let { AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,it),AgentFingerprint.local(frame.bitmap,it)) } ?: 0.0
                val drag=AgentPlan(FarmGoal.HARVEST,"DRAG",source,original,tap.item,"visible sickle","Selected ripe crop harvested","ripe crop ${tap.item}")
                val g=frame.geometry
                val valid=original!=null && source!=null && g!=null && before.geometry==g && PickerGate.valid(source,original,diff) &&
                    hits.any { ripeFor(it,tap.item) && original.agrees(it.box) } && drag.spec(g)!=null && wheatSupported(frame.bitmap,drag)
                release(before)
                if(!valid) { release(frame);trace("ONNX","PICKER_UNVERIFIED",drag);stop("Orak veya olgun ekin doğrulanamadı; tekrar dokunulmadı.");return@detect }
                harvestPickerVerified=true;pickerItem=tap.item;stage(TaskStage.PICKER_VERIFIED)
                if(invalidReason(drag)!=null) { release(frame);stop("Hasat görevi kapsam dışı.");return@detect }
                if(reviewTarget(token,frame,drag,"CONFIRM_OK")) return@detect
                main.postDelayed({ if(live(token)) fresh(token,frame,drag) },550)
            }
        }
    }
    private fun fastVerify(token:Long,before:DebugSnapshot,plan:AgentPlan) {
        verificationFrame(token) { after ->
            detect(token,after) { hits ->
                val dst=plan.destination
                val ok=dst!=null && before.geometry==after.geometry &&
                    AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,dst),AgentFingerprint.local(after.bitmap,dst))>3.0 &&
                    hits.any { it.label in setOf("empty_field","first_empty_field") && dst.agrees(it.box) } &&
                    hits.none { ripeFor(it,plan.item) && dst.agrees(it.box) }
                release(before);release(after)
                trace("ONNX",if(ok) "HARVEST_VERIFIED" else "HARVEST_UNVERIFIED",plan,"sinceTapMs=${SystemClock.elapsedRealtime()-harvestOpenedAt}")
                if(!ok) { stop("Hasat sonucu doğrulanamadı; tekrar edilmedi.");return@detect }
                val key="harvest_success_"+plan.item
                prefs.edit().putInt(key,(prefs.getInt(key,0)+1).coerceAtMost(1000000)).apply()
                actions++;consecutiveRejects=0;lastReject="";recentScenes.remove(FarmTask.HARVEST)
                defer(TaskStage.VERIFIED,TaskTiming.HARVEST_SUCCESS_MS)
                changed("ONNX hasat doğrulandı • $actions")
                again(token,1600)
            }
        }
    }
    private fun learnedHarvest(frame:DebugSnapshot,previous:AgentPlan?=null):AgentPlan? {
        val db=app.farmCatalog ?: return null
        val g=frame.geometry ?: return null
        val examples=index?.learned.orEmpty()
        val w=frame.sourceWidth;val h=frame.sourceHeight
        if(w<=0 || h<=0) return null
        for(obj in frame.objects.sortedByDescending { it.confidence }) {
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
                        if(harvestPickerVerified) { stop("Örnek kaydedildi. Orak menüsünü kapatıp yeniden başlat.");return@post }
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
            if(gesture==null || !clearPath(gesture) || !engine.safe()) {
                release(before);trace("FRESH",if(gesture==null) "INVALID_COORDINATE" else if(!engine.safe()) "RESOURCE_LIMIT" else "OVERLAY_PATH_BLOCKED",plan,metrics)
                stop("Hedef güvenli değil; dokunulmadı.");return@capture
            }
            trace("FRESH","OK",plan,metrics+" screen=${g.width}x${g.height} xy=${gesture.x},${gesture.y} end=${gesture.endX},${gesture.endY}")
            // Dispatch from a fresh screenshot callback, after capture gate released.
            main.post {
                if(!live(token) || learningPending) return@post
                if(SystemClock.elapsedRealtime()-at>500 || !clearPath(gesture) || !engine.safe()) {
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
            if(detector!=null) fastPicker(token,before,plan) else needModel(token) { picker(token,before,plan) }
            return
        }
        if(detector!=null && plan.goal==FarmGoal.HARVEST) { fastVerify(token,before,plan);return }
        changed("Qwen sonucu doğruluyor…")
        verificationFrame(token) { after ->
            val destinationChanged=if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG") {
                plan.destination?.let { AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,it),AgentFingerprint.local(after.bitmap,it))>3.0 }==true
            } else true
            val changedPixels=destinationChanged && before.geometry==after.geometry && (AgentFingerprint.difference(AgentFingerprint.screen(before.bitmap),AgentFingerprint.screen(after.bitmap))>1.5 ||
                (plan.box?.let { AgentFingerprint.difference(AgentFingerprint.local(before.bitmap,it),AgentFingerprint.local(after.bitmap,it))>3.0 }==true))
            val prompt="Compare image 1 BEFORE and image 2 AFTER. Executed ${plan.goal} on ${plan.evidence}. Expected: ${plan.expected}. Did that exact visible result occur? Do not infer from a touch or ambiguous change. Return JSON {\"verified\":true} only if visible evidence proves it; otherwise {\"verified\":false}."
            val at=SystemClock.elapsedRealtime()
            if(!engine.infer(listOf(before.bitmap,after.bitmap),prompt,64) { raw ->
                if(!live(token)) return@infer
                val modelVerified=raw?.let { AgentPlan.obj(it)?.opt("verified")==true }==true
                val ok=changedPixels && modelVerified
                trace("VERIFY",if(ok) "OK" else if(!changedPixels) "NO_PIXEL_CHANGE" else "MODEL_UNVERIFIED",plan,"ms=${SystemClock.elapsedRealtime()-at} model=${if(modelVerified) 1 else 0} pixels=${if(changedPixels) 1 else 0}")
                release(before);release(after)
                val key=if(ok) "verified" else "failed"
                prefs.edit().putInt(key,(prefs.getInt(key,0)+1).coerceAtMost(1000000)).apply()
                if(!ok) {
                    app.errors.record(ErrorCode.DECISION_FAILED,IllegalStateException("Qwen action result unverified"))
                    stop("İşlem sonucu doğrulanamadı; tekrar edilmedi.");return@infer
                }
                if(plan.goal==FarmGoal.HARVEST && plan.gesture=="DRAG") {
                    val memory="harvest_success_"+plan.item
                    prefs.edit().putInt(memory,(prefs.getInt(memory,0)+1).coerceAtMost(1000000)).apply()
                    trace("MEMORY","HARVEST_SUCCESS",plan,"sinceTapMs=${SystemClock.elapsedRealtime()-harvestOpenedAt}")
                }
                actions++;consecutiveRejects=0;lastReject="";harvestPickerVerified=false;last="Verified ${plan.goal}: ${plan.expected}"
                activeTask?.let { recentScenes.remove(it) }
                if(followups<2 && TaskPolicy.intermediate(plan)) {
                    followups++;stage(TaskStage.FOLLOWUP)
                } else defer(TaskStage.VERIFIED,if(plan.goal==FarmGoal.HARVEST) TaskTiming.HARVEST_SUCCESS_MS else TaskTiming.SUCCESS_MS)
                changed("Görev adımı doğrulandı • $actions")
                // Rotate the optional local-reference page. Model and inference process stay loaded.
                if(actions%8==0 && (index?.references?.size ?: 0)>4) {
                    offset+=4;main.postDelayed({ if(live(token)) prepare(token) },1800)
                } else again(token,if(plan.goal==FarmGoal.HARVEST) 1600 else 1800)
            }) { release(before);release(after);stop("Sonuç çıkarımı başlatılamadı.") }
        }
    }
}

