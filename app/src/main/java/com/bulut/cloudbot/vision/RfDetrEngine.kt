package com.bulut.cloudbot.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.bulut.cloudbot.capture.CaptureFrame
import com.bulut.cloudbot.diagnostics.ErrorJournal
import com.bulut.cloudbot.diagnostics.ErrorCode
import org.json.JSONArray
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Verified bundled RF-DETR Nano v2; CPU-only, bounded worker, candidate evidence only. */
class RfDetrEngine(private val context:Context,private val journal:ErrorJournal) {
    companion object {
        const val SHA="70b3c9cf9b7f732c62044091c727ddf7ff907087065830d8f0125dbabd952a60"
        const val BYTES=54905755L
        const val ASSET="cloudbot-rfdetr-nano-v2.onnx"
    }
    private val file=File(context.filesDir,ASSET)
    private val bundled by lazy { runCatching { context.assets.list("")?.contains(ASSET)==true }.getOrDefault(false) }
    private val worker=Executors.newSingleThreadExecutor()
    private val busy=AtomicBoolean(false)
    private val releaseQueued=AtomicBoolean(false)
    private val main=Handler(Looper.getMainLooper())
    private val prefs=context.getSharedPreferences("rfdetr_local",Context.MODE_PRIVATE)
    @Volatile private var session:OrtSession?=null
    @Volatile private var lastFinished=0L
    @Volatile private var nextDetailTile=0
    private var labels:List<String> = emptyList()
    private var verified=false
    val installed get()=bundled
    val enabled get()=installed && prefs.getBoolean("enabled",true)
    val status get()=if(enabled) "Etkin • 712 sınıf • CPU" else if(installed) "Model hazır • kapalı" else "Model bulunamadı"
    val timeoutMs get()=if(session==null) 6500L else 3200L
    fun enable(value:Boolean) { prefs.edit().putBoolean("enabled",value).apply();if(!value)release() }
    private fun resourcesSafe():Boolean {
        val am=context.getSystemService(ActivityManager::class.java) ?: return false
        val info=ActivityManager.MemoryInfo();am.getMemoryInfo(info)
        if(info.lowMemory || info.availMem<768L*1024*1024)return false
        if(Build.VERSION.SDK_INT>=29) {
            val p=context.getSystemService(PowerManager::class.java) ?: return false
            if(p.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE)return false
        }
        return true
    }
    private fun closeSession() { runCatching { session?.close() };session=null;labels=emptyList() }
    fun release() {
        if(releaseQueued.compareAndSet(false,true)) worker.execute { try { closeSession() } finally { releaseQueued.set(false) } }
    }
    private fun hash(f:File):String {
        val md=MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input -> val b=ByteArray(65536);while(true) { val n=input.read(b);if(n<0)break;md.update(b,0,n) } }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun ensureVerifiedModel() {
        if(verified)return
        if(file.length()==BYTES && hash(file)==SHA) { verified=true;return }
        require(bundled)
        val temp=File(context.filesDir,"rfdetr-bundled.tmp")
        try {
            context.assets.open(ASSET).use { input -> temp.outputStream().use { out ->
                val b=ByteArray(65536);var total=0L
                while(true) { val n=input.read(b);if(n<0)break;total+=n;require(total<=BYTES);out.write(b,0,n) }
            } }
            require(temp.length()==BYTES && hash(temp)==SHA)
            require(temp.renameTo(file));verified=true
        } finally { temp.delete() }
    }
    private fun open():OrtSession {
        ensureVerifiedModel()
        val s=OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1)
            OrtEnvironment.getEnvironment().createSession(file.absolutePath,options)
        }
        try {
            require(s.inputNames==setOf("input") && s.outputNames==setOf("dets","labels"))
            val a=JSONArray(s.metadata.customMetadata["class_names"] ?: error("Missing RF-DETR classes"))
            require(a.length()==RfDetrDecoder.CLASSES)
            labels=List(a.length()) { a.getString(it) }
            require(labels.distinct().size==labels.size && labels[683]=="wheat" && labels[31]=="barn")
            return s
        } catch(e:Exception) {s.close();throw e}
    }
    fun submit(frame:CaptureFrame,lexicon:SceneLexicon,done:(List<SceneObject>)->Unit) {
        val skip=when {
            !enabled -> "DISABLED"
            !frame.geometry.valid() -> "INVALID_GEOMETRY"
            releaseQueued.get() -> "RELEASE_PENDING"
            SystemClock.elapsedRealtime()-lastFinished<250L -> "COOLDOWN"
            !busy.compareAndSet(false,true) -> "BUSY"
            else -> null
        }
        if(skip!=null) { journal.recordAgent("RF_DETR","skip="+skip);done(emptyList());return }
        if(!resourcesSafe()) {busy.set(false);release();done(emptyList());return}
        val geometry=frame.geometry
        val size=RfDetrDecoder.SIZE
        // RF-DETR uses direct bilinear resize, not YOLO letterbox; snapshot before borrowed frame expires.
        // Direct image + overlapping local views. Snapshot while capture ownership is valid.
        val views=try {
            val full=Region(0,0,geometry.imageWidth,geometry.imageHeight)
            val tiles=RfTileViews.regions(full.width,full.height)
            val chosen=tiles.getOrNull(nextDetailTile.coerceIn(0,3))
            val regions=listOfNotNull(full,chosen)
            regions.map { region ->
                val crop=Bitmap.createBitmap(frame.bitmap,region.x,region.y,region.width,region.height)
                try {
                    val reduced=Bitmap.createScaledBitmap(crop,size,size,true)
                    try { region to IntArray(size*size).also { reduced.getPixels(it,0,size,0,0,size,size) } }
                    finally { if(reduced!==crop) reduced.recycle() }
                } finally { if(crop!==frame.bitmap) crop.recycle() }
            }
        } catch(e:Exception) {busy.set(false);done(emptyList());return}
        catch(e:OutOfMemoryError) {busy.set(false);release();done(emptyList());return}
        worker.execute {
            val start=SystemClock.elapsedRealtime()
            val objects=try {
                if(!resourcesSafe() || !enabled || releaseQueued.get()) {journal.recordAgent("RF_DETR","skip=RESOURCE_OR_DISABLED freeThresholdMB=768");closeSession();emptyList()} else {
                    val s=session ?: open().also {session=it}
                    fun infer(view:Pair<Region,IntArray>):List<RfDetection> {
                        val (region,pixel)=view
                        val n=pixel.size;val rgb=FloatArray(n*3)
                        for(i in pixel.indices) { val p=pixel[i]
                            rgb[i]=(((p shr 16) and 255)/255f-.485f)/.229f
                            rgb[i+n]=(((p shr 8) and 255)/255f-.456f)/.224f
                            rgb[i+2*n]=((p and 255)/255f-.406f)/.225f
                        }
                        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(rgb),longArrayOf(1,3,size.toLong(),size.toLong())).use { tensor ->
                            s.run(mapOf("input" to tensor)).use { result ->
                                @Suppress("UNCHECKED_CAST")
                                val boxes=result.get("dets").get().value as Array<Array<FloatArray>>
                                @Suppress("UNCHECKED_CAST")
                                val logits=result.get("labels").get().value as Array<Array<FloatArray>>
                                require(boxes.size==1 && logits.size==1)
                                RfDetrDecoder.decode(boxes[0],logits[0],region.width,region.height)
                            }
                        }.mapNotNull { RfTileViews.remap(it,region,geometry.imageWidth,geometry.imageHeight) }
                    }
                    val full=infer(views.first())
                    val fieldNames=setOf("field-cell-empty","field-cell-mature","field-cell-first-empty","field-cell-first-mature")
                    val toolNames=setOf("field-tool-foice","field-tool-seed","harvest-tool")
                    val found=full.filter { it.score>=.80f }.map { labels[it.classId] }.toSet()
                    // At most one local inference per frame. Revisit a useful same-frame
                    // location for confirmation; rotate after misses instead of five passes.
                    val needsDetail=RfTileViews.needsDetail(found)
                    val extra=mutableListOf<RfDetection>()
                    var scanned=1
                    if(needsDetail && views.size==2 && enabled && !releaseQueued.get() && resourcesSafe() &&
                        SystemClock.elapsedRealtime()-start<timeoutMs-800L) {
                        val detail=infer(views[1])
                        val seedVisible="field-tool-seed" in found || detail.any { labels[it.classId]=="field-tool-seed" && it.score>=.80f }
                        extra.addAll(detail.filter { d ->
                            val name=labels[d.classId]
                            d.score>=.80f && (name in fieldNames || name in toolNames ||
                                name=="empty-field" || name.startsWith("crop-") ||
                                (seedVisible && lexicon.resolve(name)?.kind==ObjectKind.CROP) ||
                                (d.score>=.90f && (lexicon.resolve(name)!=null || name in setOf("close-button","rss-empty-crate",
                                    "rss-filled-crate","rss-sold-crate","milk-collector","bacon-collector","wool-collector","pig-ready"))))
                        })
                        scanned++
                        nextDetailTile=RfTileViews.nextTile(nextDetailTile,extra.any { labels[it.classId] in fieldNames || labels[it.classId] in toolNames })
                    }
                    val detections=RfTileViews.merge(full+extra)
                    journal.recordAgent("RF_DETR_DETAIL","views=$scanned nextTile=$nextDetailTile full=${full.size} local=${extra.size} retained=${detections.size}")
                    val mapped=detections.mapNotNull { d ->
                        val name=labels[d.classId]
                        val semantic=RfSceneMapping.resolve(name,lexicon)
                        val label=semantic.label
                        sceneObject(label.kind,label.id,label.name,d.bounds,geometry,d.score.toDouble(),ObjectEvidence.RF_DETR_CANDIDATE)
                            ?.copy(fieldState=semantic.state,detectorClass=name,detectorClassId=d.classId)
                    }
                    journal.recordAgent("RF_DETR","backend=CPU ms=${SystemClock.elapsedRealtime()-start} candidates=${detections.size} catalog=${mapped.count { it.id?.startsWith("visual:")==false && it.id?.startsWith("rfdetr:")==false }} structural=${mapped.count { it.id?.startsWith("visual:")==true }} unmapped=${mapped.count { it.id?.startsWith("rfdetr:")==true }}")
                    mapped.take(16).chunked(4).forEach { group ->
                        journal.recordAgent("RF_DETR_OBJECTS",group.joinToString(" | ") { o ->
                            "${o.detectorClassId}/raw${(o.detectorClassId ?: -1)+1}:${o.detectorClass}->${o.id}:${o.fieldState ?: "-"}:${(o.confidence*100).toInt()}% @capturePixels:${o.bounds.x},${o.bounds.y},${o.bounds.width},${o.bounds.height}"
                        })
                    }
                    if(!resourcesSafe()) {closeSession();emptyList()} else mapped
                }
            } catch(e:Exception) {journal.record(ErrorCode.VISION_FAILED,e);closeSession();emptyList()}
              catch(e:LinkageError) {journal.record(ErrorCode.VISION_FAILED,e);closeSession();emptyList()}
              catch(e:OutOfMemoryError) {journal.record(ErrorCode.VISION_FAILED,e);closeSession();emptyList()}
            lastFinished=SystemClock.elapsedRealtime();busy.set(false)
            main.post {done(if(enabled && !releaseQueued.get())objects else emptyList())}
        }
    }
}
