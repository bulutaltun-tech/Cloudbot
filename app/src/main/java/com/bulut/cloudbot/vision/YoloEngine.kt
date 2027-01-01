package com.bulut.cloudbot.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.bulut.cloudbot.capture.CaptureFrame
import com.bulut.cloudbot.diagnostics.ErrorJournal
import com.bulut.cloudbot.diagnostics.ErrorCode
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Bundled verified model for private use; optional verified reimport. No network or gestures. */
class YoloEngine(private val context:Context,private val journal:ErrorJournal) {
    companion object {
        const val SHA="2a7b96d95f0a53ab4fd667293c747eb5c376f130de424a004505d7f4982e40bc"
        const val BYTES=11599339L
        const val ASSET="cloudbot-yolo11n-717.onnx"
    }
    private val file=File(context.filesDir,ASSET)
    private val bundled by lazy { runCatching { context.assets.list("")?.contains(ASSET)==true }.getOrDefault(false) }
    private val worker=Executors.newSingleThreadExecutor()
    private val busy=AtomicBoolean(false)
    private val main=Handler(Looper.getMainLooper())
    private val prefs=context.getSharedPreferences("yolo_local",Context.MODE_PRIVATE)
    @Volatile private var session:OrtSession?=null
    private var labels:List<String> = emptyList()
    @Volatile private var verified=false
    @Volatile private var backend="CPU"
    val installed get()=file.length()==BYTES || bundled
    val enabled get()=installed && prefs.getBoolean("enabled",bundled)
    val accelerated get()=prefs.getBoolean("nnapi",false)
    val status get()=if(enabled) "Etkin • 717 sınıf • $backend" else if(installed) "Model hazır • kapalı" else "Model bulunamadı"
    fun enable(value:Boolean) { prefs.edit().putBoolean("enabled",value).apply(); if(!value) release() }
    fun acceleration(value:Boolean) { prefs.edit().putBoolean("nnapi",value).apply(); release() }
    private fun hash(f:File):String {
        val md=MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input -> val b=ByteArray(65536);while(true) { val n=input.read(b);if(n<0)break;md.update(b,0,n) } }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun install(uri:Uri,done:(Boolean)->Unit) {
        if(!busy.compareAndSet(false,true)) { done(false);return }
        worker.execute {
            val temp=File(context.filesDir,"yolo-new.tmp")
            val ok=try {
                context.contentResolver.openInputStream(uri)!!.use { input ->
                    temp.outputStream().use { out ->
                        val b=ByteArray(65536);var total=0L
                        while(true) { val n=input.read(b);if(n<0)break;total+=n;require(total<=BYTES);out.write(b,0,n) }
                    }
                }
                require(temp.length()==BYTES && hash(temp)==SHA)
                session?.close();session=null;verified=false
                require(temp.renameTo(file))
                prefs.edit().putBoolean("enabled",true).apply()
                true
            } catch(e:Exception) { journal.record(ErrorCode.VISION_FAILED,e);false }
            finally { temp.delete() }
            busy.set(false);main.post { done(ok) }
        }
    }
    fun release() { worker.execute { runCatching { session?.close() };session=null;labels=emptyList() } }
    /** Runs on the bounded inference worker, never on the UI thread. */
    private fun ensureVerifiedModel() {
        if(verified) return
        if(file.length()==BYTES && hash(file)==SHA) { verified=true;return }
        require(bundled) { "Verified YOLO asset missing" }
        val temp=File(context.filesDir,"yolo-bundled.tmp")
        try {
            context.assets.open(ASSET).use { input ->
                temp.outputStream().use { out ->
                    val buffer=ByteArray(65536)
                    var total=0L
                    while(true) {
                        val n=input.read(buffer)
                        if(n<0) break
                        total+=n;require(total<=BYTES)
                        out.write(buffer,0,n)
                    }
                }
            }
            require(temp.length()==BYTES && hash(temp)==SHA) { "YOLO asset checksum mismatch" }
            require(temp.renameTo(file)) { "YOLO asset installation failed" }
            verified=true
        } finally { temp.delete() }
    }
    private fun open(useAcceleration:Boolean):OrtSession {
        ensureVerifiedModel()
        val env=OrtEnvironment.getEnvironment()
        fun create(accel:Boolean):OrtSession = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1)
            if(accel) options.addNnapi()
            env.createSession(file.absolutePath,options)
        }
        val s=if(useAcceleration && android.os.Build.VERSION.SDK_INT>=28) {
            try { create(true).also { backend="NNAPI/CPU" } }
            catch(e:Exception) { create(false).also { backend="CPU" } }
        } else create(false).also { backend="CPU" }
        try {
            require(s.inputNames==setOf("images") && s.outputNames==setOf("output0"))
            val names=JSONObject(s.metadata.customMetadata["names"] ?: error("Missing names"))
            require(names.length()==717)
            labels=List(717) { names.getString(it.toString()) }
            return s
        } catch(e:Exception) { s.close();throw e }
    }
    fun submit(frame:CaptureFrame,lexicon:SceneLexicon,done:(List<SceneObject>)->Unit) {
        if(!enabled || !frame.geometry.valid() || !busy.compareAndSet(false,true)) { done(emptyList());return }
        val geometry=frame.geometry
        val transform=YoloLetterbox(frame.bitmap.width,frame.bitmap.height)
        val pixel=try {
            val reduced=Bitmap.createBitmap(640,640,Bitmap.Config.ARGB_8888)
            try {
                val c=Canvas(reduced);c.drawColor(-9276814) // YOLO letterbox padding RGB 114, not a UI color.
                c.drawBitmap(frame.bitmap,null,Rect(transform.left,transform.top,transform.left+transform.scaledWidth,transform.top+transform.scaledHeight),Paint(Paint.FILTER_BITMAP_FLAG))
                IntArray(640*640).also { reduced.getPixels(it,0,640,0,0,640,640) }
            } finally { reduced.recycle() }
        } catch(e:Exception) { busy.set(false);done(emptyList());return }
        catch(e:OutOfMemoryError) { busy.set(false);done(emptyList());return }
        worker.execute {
            val start=SystemClock.elapsedRealtime()
            val objects=try {
                val n=pixel.size;val rgb=FloatArray(n*3)
                for(i in pixel.indices) { val p=pixel[i];rgb[i]=((p shr 16) and 255)/255f;rgb[i+n]=((p shr 8) and 255)/255f;rgb[i+2*n]=(p and 255)/255f }
                fun infer(s:OrtSession):List<YoloDetection> {
                    OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(rgb),longArrayOf(1,3,640,640)).use { tensor ->
                        s.run(mapOf("images" to tensor)).use { result ->
                            @Suppress("UNCHECKED_CAST")
                            val output=result[0].value as Array<Array<FloatArray>>
                            require(output.size==1 && output[0].size==721 && output[0].all { it.size==8400 })
                            return YoloDecoder.decode(output[0],transform)
                        }
                    }
                }
                var s=session ?: open(accelerated).also { session=it }
                val detections=try { infer(s) } catch(e:Exception) {
                    if(backend=="CPU") throw e
                    s.close();session=null;s=open(false);session=s;infer(s)
                }
                val mapped=detections.mapNotNull { d ->
                    val name=labels[d.classId]
                    val label=lexicon.resolve(name.replace('-',' ')) ?: lexicon.resolve(name) ?:
                        (if(name.startsWith("crop-")) lexicon.resolve(name.removePrefix("crop-").replace(Regex("-[0-9]+$"),"").replace('-',' '))?.takeIf { it.kind==ObjectKind.CROP }
                        else if(name in setOf("empty-field","field-empty-selected","field-empty-tile")) lexicon.resolve("field") else null)
                        ?: return@mapNotNull null
                    sceneObject(label.kind,label.id,label.name,d.bounds,geometry,d.score.toDouble(),ObjectEvidence.YOLO_CANDIDATE)
                }
                journal.recordAgent("YOLO","backend=$backend ms=${SystemClock.elapsedRealtime()-start} candidates=${detections.size} mapped=${mapped.size}")
                mapped
            } catch(e:Exception) { journal.record(ErrorCode.VISION_FAILED,e);emptyList() }
              catch(e:LinkageError) { journal.record(ErrorCode.VISION_FAILED,e);emptyList() }
              catch(e:OutOfMemoryError) { journal.record(ErrorCode.VISION_FAILED,e);emptyList() }
            busy.set(false);main.post { done(if(enabled) objects else emptyList()) }
        }
    }
}
