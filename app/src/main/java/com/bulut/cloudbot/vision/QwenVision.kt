package com.bulut.cloudbot.vision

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
    fun cancel() { if(agentRunning) stopAgent() else cancelled=true }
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
    fun infer(images: List<Bitmap>,prompt: String,done: (String?)->Unit): Boolean {
        val local=resident ?: return false
        if(!agentRunning || cancelled || !local.alive || !safe() ||
            !inferring.compareAndSet(false,true)) return false
        val copies=mutableListOf<Bitmap>()
        try { images.forEach { copies.add(it.copy(Bitmap.Config.ARGB_8888,false) ?: error("Görüntü kopyalanamadı.")) } }
        catch(e: Exception) { copies.forEach { it.recycle() };inferring.set(false);return false }
        catch(e: OutOfMemoryError) { copies.forEach { it.recycle() };inferring.set(false);journal.record(ErrorCode.QWEN_FAILED,e);return false }
        worker.execute {
            var output: String?=null
            try { checkCancelled();check(safe());output=local.infer(copies,prompt);checkCancelled();check(safe()) }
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
