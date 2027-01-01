package com.bulut.cloudbot.vision

import org.json.JSONObject

import com.bulut.cloudbot.download.ResumableFile
import com.bulut.cloudbot.download.TransferControl
import com.bulut.cloudbot.download.TransferPaused
import com.bulut.cloudbot.download.TransferService
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorJournal
import java.io.File
import java.net.URL
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

/** Verified download and single resident offline inference session. No chat UI. */
class QwenVision(context: Context, private val journal: ErrorJournal) {
    data class State(val busy: Boolean = false, val text: String = "Qwen3-VL 2B Q4 • ana motor", val result: String = "")
    private data class Asset(val name: String,val bytes: Long,val sha: String)
    private val model = Asset("Qwen3VL-2B-Instruct-Q4_K_M.gguf",1107409952L,"089d75c52f4b7ffc56ba998ffc50aae89fcafc755f9e7208aacca281dca6c2ae")
    private val vision = Asset("mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf",445053216L,"f9a68fabba69c3b81e153367b2c7521030b0fa8bb0de400c9599c8e6725f9c82")
    private val revision = "52d6c8ffea26cc873ac5ad116f8631268d7eb503"
    private val app = context.applicationContext
    private val dir = File(app.filesDir,"qwen3vl-" + revision)
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var resident: QwenResident?=null
    @Volatile var agentRunning=false
        private set
    private val inferring=AtomicBoolean(false)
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
    val partialAvailable get()=listOf(model,vision).any { ResumableFile.partial(File(dir,it.name)).length()>0 }
    fun cancel() { if(agentRunning) stopAgent() else TransferService.pause(app,TransferService.MODEL) }
    private fun checkCancelled() { if(cancelled) throw InterruptedException("Qwen cancelled") }
    fun download() {
        if(!supported || running.get()) return
        if(!TransferService.start(app,TransferService.MODEL)) publish(State(false,"İndirme servisi meşgul."))
    }
    fun performDownload(control:TransferControl) {
        check(supported && running.compareAndSet(false,true)) { "Qwen meşgul." }
        cancelled=false
        publish(State(true,"Model arka planda hazırlanıyor…"))
        control.observer={ p ->
            val pct=if(p.total>0) p.done*100/p.total else 0
            val details=java.lang.String.format(java.util.Locale.ROOT,"%d%% • %.2f / %.2f MB • %.2f MB/sn",pct,p.done/1e6,p.total/1e6,p.bytesPerSecond/1e6)
            publish(State(true,p.label,details))
        }
        try {
            check(dir.isDirectory || dir.mkdirs())
            var offset=0L
            val total=model.bytes+vision.bytes
            for(asset in listOf(model,vision)) {
                control.check();control.batch(offset,total)
                val dst=File(dir,asset.name)
                ResumableFile.download(dst,asset.bytes,asset.sha,if(asset==model) "Q4 indiriliyor" else "Q8 görsel bileşen indiriliyor",control) { at ->
                    openModel(URL("https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/"+revision+"/"+asset.name),at)
                }
                offset+=asset.bytes
                control.report("Model doğrulandı",asset.bytes,asset.bytes,true)
            }
            publish(State(false,"Model SHA256 doğrulandı.","Çevrimdışı kullanıma hazır."))
        } catch(e:TransferPaused) {
            publish(State(false,"İndirme duraklatıldı.","Devam ettiğinde kalan dosya indirilecek."));throw e
        } catch(e:Exception) {
            publish(State(false,"Model indirme/doğrulama başarısız.","Devam et veya tekrar dene."));throw e
        } catch(e:OutOfMemoryError) {
            publish(State(false,"Bellek yetersiz, indirme durduruldu."));throw e
        } finally { running.set(false);control.observer=null }
    }

    private fun openModel(url:URL,offset:Long,depth:Int=0):HttpsURLConnection {
        check(depth<=8 && url.protocol=="https" && url.userInfo==null && url.port==-1)
        val host=url.host.lowercase(java.util.Locale.ROOT)
        check(host=="huggingface.co" || host.endsWith(".huggingface.co") || host=="hf.co" || host.endsWith(".hf.co"))
        val c=url.openConnection() as HttpsURLConnection
        c.connectTimeout=15000;c.readTimeout=15000;c.instanceFollowRedirects=false
        c.setRequestProperty("Accept-Encoding","identity")
        if(offset>0) c.setRequestProperty("Range","bytes="+offset+"-")
        val status=try { c.responseCode } catch(e:Exception) { c.disconnect();throw e }
        if(status in listOf(301,302,303,307,308)) {
            val location=c.getHeaderField("Location");c.disconnect()
            check(!location.isNullOrBlank())
            return openModel(URL(url,location),offset,depth+1)
        }
        if(status!=200 && status!=206) { c.disconnect();throw IOException("Model HTTP "+status) }
        return c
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
    fun safe(): Boolean {
        val am=app.getSystemService(ActivityManager::class.java) ?: return false
        val info=ActivityManager.MemoryInfo();am.getMemoryInfo(info)
        if(info.lowMemory || info.availMem<1800L*1024*1024) return false
        if(Build.VERSION.SDK_INT>=29) {
            val power=app.getSystemService(PowerManager::class.java) ?: return false
            if(power.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE) return false
        }
        return true
    }
    @android.annotation.TargetApi(28)
    fun startAgent(done: (Boolean)->Unit): Boolean {
        if(!supported || !installed || !safe() || !running.compareAndSet(false,true)) return false
        cancelled=false;agentRunning=true
        publish(State(true,"Qwen belleğe yükleniyor…"))
        worker.execute {
            try {
                checkCancelled()
                check(valid(File(dir,model.name),model) && valid(File(dir,vision.name),vision)) { "SHA-256 geçersiz." }
                val local=QwenResident(app,File(dir,model.name),File(dir,vision.name))
                resident=local
                local.boot { checkCancelled();check(safe()) { "RAM veya sıcaklık sınırı." } }
                checkCancelled()
                publish(State(true,"Qwen ana ajan aktif."))
                main.post { done(true) }
            } catch(e: Exception) {
                if(!cancelled) journal.record(ErrorCode.QWEN_FAILED,e)
                stopAgent()
                main.post { done(false) }
            } catch(e: OutOfMemoryError) {
                journal.record(ErrorCode.QWEN_FAILED,e);stopAgent();main.post { done(false) }
            }
        }
        return true
    }
    fun infer(images: List<Bitmap>,prompt: String,maxTokens:Int=200,schema:JSONObject?=null,done: (String?)->Unit): Boolean {
        val local=resident ?: return false
        if(!agentRunning || cancelled || !local.alive || !safe() ||
            !inferring.compareAndSet(false,true)) return false
        val copies=mutableListOf<Bitmap>()
        try { images.forEach { copies.add(it.copy(Bitmap.Config.ARGB_8888,false) ?: error("Görüntü kopyalanamadı.")) } }
        catch(e: Exception) { copies.forEach { it.recycle() };inferring.set(false);return false }
        catch(e: OutOfMemoryError) { copies.forEach { it.recycle() };inferring.set(false);journal.record(ErrorCode.QWEN_FAILED,e);return false }
        worker.execute {
            var output: String?=null
            try { checkCancelled();check(safe());output=local.infer(copies,prompt,maxTokens,schema);checkCancelled();check(safe()) }
            catch(e: Exception) { output=null;if(!cancelled) journal.record(ErrorCode.QWEN_FAILED,e) }
            catch(e: OutOfMemoryError) { output=null;journal.record(ErrorCode.QWEN_FAILED,e) }
            finally { copies.forEach { it.recycle() };inferring.set(false); main.post { done(output) } }
        }
        return true
    }
    @Synchronized fun stopAgent() {
        if(!agentRunning) return
        agentRunning=false;cancelled=true;resident?.abort()
        worker.execute {
            resident?.dispose();resident=null
            running.set(false)
            publish(State(false,"Qwen oturumu kapatıldı."))
        }
    }
}
