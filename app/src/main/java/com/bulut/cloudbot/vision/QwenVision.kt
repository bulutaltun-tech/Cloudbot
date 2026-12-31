package com.bulut.cloudbot.vision

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorJournal
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import kotlin.math.max

/** User-started, one-shot offline visual reasoning. No chat, network inference, or gestures. */
class QwenVision(context: Context, private val journal: ErrorJournal) {
    enum class Task(val prompt: String) {
        SCENE("Analyze only this image. Identify visible objects and state, read visible resource counts if legible, and propose one next action to collect ready resources without spending currency. If uncertain, answer WAIT. Return compact JSON with objects, evidence, action, and bbox_2d (0..1000 normalized to whole image or null). Never guess hidden values."),
        OCR("Read visible text and resource counters. Return compact JSON with observed values. Use null when unreadable, do not invent numbers."),
        VERIFY("Describe visible evidence of the current state, including any visible success or failure indicator. Return compact JSON with evidence and status. If no result is visible, answer UNKNOWN. Do not infer an earlier state."),
        COORDINATE("Locate the blue square. Return exactly a JSON object with bbox_2d [x1,y1,x2,y2] normalized independently from 0 to 1000 over the entire image.")
    }
    data class State(val busy: Boolean = false, val text: String = "Qwen3-VL 2B Q4 • salt okunur test", val result: String = "")
    private data class Asset(val name: String,val bytes: Long,val sha: String)
    private val model = Asset("Qwen3VL-2B-Instruct-Q4_K_M.gguf",1107409952L,"089d75c52f4b7ffc56ba998ffc50aae89fcafc755f9e7208aacca281dca6c2ae")
    private val vision = Asset("mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf",445053216L,"f9a68fabba69c3b81e153367b2c7521030b0fa8bb0de400c9599c8e6725f9c82")
    private val revision = "52d6c8ffea26cc873ac5ad116f8631268d7eb503"
    private val app = context.applicationContext
    private val dir = File(app.filesDir,"qwen3vl-" + revision)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()
    private val running = AtomicBoolean(false)
    @Volatile private var cancelled = false
    @Volatile var state = State()
        private set
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 28 && Build.SUPPORTED_ABIS.contains("arm64-v8a")
    val installed: Boolean get() = listOf(model,vision).all { File(dir,it.name).length()==it.bytes }
    fun addListener(listener: () -> Unit) { listeners.add(listener) }
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
    private fun publish(s: State) {
        state=s
        main.post { listeners.toList().forEach { it() } }
    }
    fun cancel() { cancelled=true }
    private fun checkCancelled() { if(cancelled) throw InterruptedException("Qwen cancelled") }
    private fun start(label: String, op: () -> String) {
        if (!supported || !running.compareAndSet(false,true)) return
        cancelled=false
        publish(State(true,label))
        worker.execute {
            var result=State(false,"İşlem durduruldu.")
            try {
                val content=op()
                checkCancelled()
                result=State(false,"Tamamlandı.",content)
            } catch (_: InterruptedException) {
                result=State(false,"İşlem durduruldu.")
            } catch (e: Exception) {
                if (!cancelled) {
                    journal.record(ErrorCode.QWEN_FAILED,e)
                    result=State(false,"Qwen işlemi başarısız: " + (e.message ?: e.javaClass.simpleName).take(180))
                }
            } catch (e: OutOfMemoryError) {
                journal.record(ErrorCode.QWEN_FAILED,e)
                result=State(false,"Bellek yetersiz; Qwen durduruldu.")
            } finally {
                running.set(false)
                publish(result)
            }
        }
    }
    fun download() = start("Model doğrulanıyor / indiriliyor…") {
        check(dir.mkdirs() || dir.isDirectory) { "Model klasörü açılamadı." }
        for (asset in listOf(model,vision)) {
            checkCancelled()
            val dst=File(dir,asset.name)
            if (valid(dst,asset)) continue
            dst.delete()
            check(dir.usableSpace >= asset.bytes + 128L*1024*1024) { "Disk alanı yetersiz." }
            fetch(asset,dst)
        }
        "Q4 + Q8 görsel ağırlıkları SHA-256 doğrulandı; çevrimdışı kullanıma hazır."
    }
    private fun valid(file: File, asset: Asset): Boolean {
        if (file.length()!=asset.bytes) return false
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { inp ->
            val buffer=ByteArray(256*1024)
            while(true) {
                checkCancelled()
                val n=inp.read(buffer); if(n<0) break
                md.update(buffer,0,n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }==asset.sha
    }
    private fun fetch(asset: Asset,dst: File) {
        val tmp=File(dir,asset.name+".part")
        tmp.delete()
        val url=URL("https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/"+revision+"/"+asset.name)
        val connection=url.openConnection() as HttpsURLConnection
        connection.connectTimeout=20000; connection.readTimeout=20000; connection.instanceFollowRedirects=true
        val md=MessageDigest.getInstance("SHA-256")
        try {
            check(connection.responseCode==200) { "Model indirme HTTP "+connection.responseCode }
            check(connection.url.protocol=="https") { "Güvensiz indirme yönlendirmesi." }
            connection.inputStream.buffered().use { inp ->
                tmp.outputStream().buffered().use { out ->
                    val buffer=ByteArray(256*1024); var count=0L; var previous=-1
                    while(true) {
                        checkCancelled()
                        val n=inp.read(buffer); if(n<0) break
                        count+=n
                        check(count<=asset.bytes) { "Model boyutu beklenenden büyük." }
                        md.update(buffer,0,n);out.write(buffer,0,n)
                        val pct=(count*100/asset.bytes).toInt()
                        if(pct/5!=previous) {
                            previous=pct/5
                            publish(State(true,(if(asset==model) "Q4" else "Görsel Q8")+" indiriliyor: %"+pct))
                        }
                    }
                    check(count==asset.bytes) { "Model eksik indirildi." }
                }
            }
            checkCancelled()
            check(md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }==asset.sha) { "Model SHA-256 uyuşmuyor." }
            check(tmp.renameTo(dst)) { "Model dosyası yerleştirilemedi." }
        } finally { connection.disconnect();tmp.delete() }
    }
    fun analyze(uri: Uri, task: Task) = start("Görüntü hazırlanıyor…") {
        check(installed) { "Önce modeli indir." }
        val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,options) }
        check(options.outWidth>0 && options.outHeight>0) { "Geçersiz görüntü." }
        var sample=1
        while(max(options.outWidth,options.outHeight)/sample>1024) sample*=2
        val decoded=app.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=sample; inPreferredConfig=Bitmap.Config.ARGB_8888 })
        } ?: error("Görüntü açılamadı.")
        try { executeBitmap(decoded,task) } finally { decoded.recycle() }
    }
    fun coordinateTest() = start("Koordinat örneği hazırlanıyor…") {
        check(installed) { "Önce modeli indir." }
        val bmp=Bitmap.createBitmap(512,288,Bitmap.Config.ARGB_8888)
        try {
            val canvas=android.graphics.Canvas(bmp)
            canvas.drawColor(android.graphics.Color.WHITE)
            val paint=android.graphics.Paint().apply { color=android.graphics.Color.RED }
            canvas.drawRect(80f,96f,176f,192f,paint)
            paint.color=android.graphics.Color.BLUE
            canvas.drawRect(355f,115f,414f,174f,paint)
            val output=executeBitmap(bmp,Task.COORDINATE)
            val box=QwenBox.single(output)
            val detail=if(box==null) "Geçerli tek kutu bulunamadı." else {
                val (x,y)=box.center(512,288)
                val error=box.error(512,288,384.0,144.0)
                "Tahmin: ("+x.toInt()+","+y.toInt()+") • Hata: "+error.toInt()+" px • "+(if(error<=25) "GEÇTİ" else "BAŞARISIZ")
            }
            output+"\nBeklenen merkez: (384,144). "+detail
        } finally { bmp.recycle() }
    }
    private fun resourcesSafe(): Boolean {
        val manager=app.getSystemService(ActivityManager::class.java) ?: return false
        val info=ActivityManager.MemoryInfo();manager.getMemoryInfo(info)
        if(info.lowMemory || info.availMem<2300L*1024*1024) return false
        if(Build.VERSION.SDK_INT>=29) {
            val power=app.getSystemService(PowerManager::class.java) ?: return false
            if(power.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE) return false
        }
        return true
    }
    @android.annotation.TargetApi(28)
    private fun executeBitmap(bitmap: Bitmap, task: Task): String {
        check(Build.VERSION.SDK_INT>=28 && resourcesSafe()) { "RAM yetersiz veya cihaz sıcak." }
        checkCancelled()
        check(valid(File(dir,model.name),model) && valid(File(dir,vision.name),vision)) { "Ağırlık SHA-256 geçersiz; yeniden indir." }
        val nativeDir=File(app.applicationInfo.nativeLibraryDir)
        val executable=File(nativeDir,"libcloudbot_qwen.so")
        check(executable.isFile && executable.canExecute()) { "ARM64 çıkarım motoru bulunamadı veya çalıştırılamıyor." }
        val scratch=java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(),"qwen-").toFile()
        val image=File(scratch,"frame.png");val stdout=File(scratch,"out.txt");val stderr=File(scratch,"err.txt")
        val factor=minOf(1.0,768.0/max(bitmap.width,bitmap.height))
        val scaled=if(factor<1.0) Bitmap.createScaledBitmap(bitmap,(bitmap.width*factor).toInt().coerceAtLeast(1),(bitmap.height*factor).toInt().coerceAtLeast(1),true) else bitmap
        var process: Process?=null
        try {
            image.outputStream().use { check(scaled.compress(Bitmap.CompressFormat.PNG,100,it)) }
            val command=listOf(executable.absolutePath,"-m",File(dir,model.name).absolutePath,"--mmproj",File(dir,vision.name).absolutePath,
                "--image",image.absolutePath,"-p",task.prompt,"-n","160","-t","4","-c","2048","--temp","0","--no-mmproj-offload",
                "--image-max-tokens","768","-ngl","0","--offline")
            val builder=ProcessBuilder(command).directory(nativeDir).redirectOutput(stdout).redirectError(stderr)
            builder.environment()["LD_LIBRARY_PATH"]=nativeDir.absolutePath
            builder.environment()["GGML_BACKEND_PATH"]=nativeDir.absolutePath
            publish(State(true,"Qwen çevrimdışı analiz ediyor…"))
            val then=SystemClock.elapsedRealtime()
            val child=builder.start();process=child
            child.outputStream.close()
            var peak: Long?=null
            val pid=runCatching { (Process::class.java.getMethod("pid").invoke(child) as Number).toLong() }.getOrNull()
            while(!child.waitFor(250,TimeUnit.MILLISECONDS)) {
                checkCancelled()
                check(resourcesSafe()) { "RAM veya sıcaklık sınırı aşıldı." }
                check(SystemClock.elapsedRealtime()-then<180000L) { "Çıkarım süresi sınırı aşıldı." }
                if(pid!=null) runCatching {
                    val kb=File("/proc/"+pid+"/status").useLines { lines -> lines.firstOrNull { it.startsWith("VmHWM:") }?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull() }
                    if(kb!=null) peak=maxOf(peak ?: 0L,kb)
                }
            }
            checkCancelled()
            check(child.exitValue()==0) { "Yerel motor çıkış kodu: "+child.exitValue() }
            val result=stdout.inputStream().bufferedReader().use { it.readText().take(6000).trim() }
            check(result.isNotEmpty()) { "Model boş sonuç verdi." }
            val elapsed=SystemClock.elapsedRealtime()-then
            return "Süre: "+elapsed+" ms • Tepe RAM: "+(peak?.let { (it/1024).toString()+" MiB" } ?: "Android ölçüme izin vermedi")+"\n"+result
        } finally {
            process?.let { if(it.isAlive) { it.destroyForcibly();runCatching { it.waitFor(2,TimeUnit.SECONDS) } } }
            if(scaled!==bitmap) scaled.recycle()
            scratch.deleteRecursively()
        }
    }
}
