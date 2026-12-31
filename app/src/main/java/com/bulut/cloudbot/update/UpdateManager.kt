package com.bulut.cloudbot.update

import com.bulut.cloudbot.download.ResumableFile
import com.bulut.cloudbot.download.TransferControl
import com.bulut.cloudbot.download.TransferPaused
import com.bulut.cloudbot.download.TransferService
import org.json.JSONObject
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorJournal
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Explicit, foreground-user initiated updates. Does not install from background or run automatically. */
class UpdateManager(private val context: Context,private val journal: ErrorJournal) {
    val credentials = UpdateTokenVault(context)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()
    private val staging = File(context.noBackupFilesDir,"cloudbot_update")
    private val downloadPrefs=context.getSharedPreferences("cloudbot_update_transfer",Context.MODE_PRIVATE)
    private fun ready(offer:UpdateOffer)=File(staging,offer.apkSha+".apk")
    private fun patch(delta:UpdateDelta)=File(staging,delta.sha+".delta")
    private var sessionId = -1
    private var confirmation: Intent? = null
    var state = restoredState()
        private set

    fun addListener(listener: () -> Unit) { listeners.add(listener) }
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
    private fun set(value: UpdateState) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { set(value) }; return }
        state = value
        listeners.toList().forEach { it() }
    }
    private fun busy() = TransferService.activeKind==TransferService.UPDATE || state.phase in setOf(UpdatePhase.CHECKING,UpdatePhase.DOWNLOADING,
        UpdatePhase.PATCHING,UpdatePhase.VERIFYING,UpdatePhase.INSTALLING,UpdatePhase.CONFIRM)
    @Suppress("DEPRECATION")
    fun currentBuild(): Long = version(context.packageManager.getPackageInfo(context.packageName,0))
    @Suppress("DEPRECATION")
    private fun version(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    private fun baseFile(): File? {
        val app = context.applicationInfo
        return if (app.splitSourceDirs.isNullOrEmpty()) File(app.sourceDir) else null
    }
    private fun report(e: Exception, fallback: ErrorCode, message: String, offer: UpdateOffer? = null) {
        // Preserve the real stack and cause chain; ErrorTrace masks all exception messages.
        val code = when (e) {
            is UpdateRequestException -> e.code
            else -> fallback
        }
        journal.record(code,e)
        val detail = if (code == fallback) message else code.description
        set(UpdateState(UpdatePhase.FAILURE,detail + " (" + code.id + ")",offer))
    }
    fun check() {
        if (busy()) return
        set(UpdateState(UpdatePhase.CHECKING,"GitHub sürümleri kontrol ediliyor…"))
        worker.execute {
            try {
                val offer = GitHubUpdates(credentials.token()).check(currentBuild(),baseFile())
                if (offer == null) set(UpdateState(UpdatePhase.CURRENT,"Yeni güncelleme bulunamadı."))
                else set(UpdateState(UpdatePhase.OFFER,"Sürüm 0.1." + offer.build + " hazır.",offer))
            } catch (e: Exception) {
                report(e,ErrorCode.UPDATE_CHECK_FAILED,"Güncelleme kontrolü başarısız.")
            }
        }
    }
    private data class Saved(val offer:UpdateOffer,val fullOnly:Boolean)
    private fun assetJson(a:ReleaseAsset)=JSONObject().put("id",a.id).put("name",a.name).put("size",a.size)
    private fun savePlan(offer:UpdateOffer,fullOnly:Boolean) {
        val json=JSONObject().put("build",offer.build).put("apk",assetJson(offer.apk)).put("sha",offer.apkSha).put("full",fullOnly)
        offer.delta?.let { d -> json.put("delta",JSONObject().put("from",d.fromBuild).put("baseSha",d.baseSha).put("baseSize",d.baseSize).put("asset",assetJson(d.asset)).put("sha",d.sha)) }
        check(downloadPrefs.edit().putString("plan",json.toString()).remove("verified").commit())
    }
    private fun savedPlan():Saved? { return runCatching {
        val raw=downloadPrefs.getString("plan",null) ?: return null
        val j=JSONObject(raw)
        fun sha(x:String)=x.also { require(it.matches(Regex("[a-f0-9]{64}"))) }
        fun asset(x:JSONObject):ReleaseAsset {
            val id=x.getLong("id");val name=x.getString("name");val size=x.getLong("size")
            require(id>0 && size in 1L..DeltaFormat.MAX_APK_BYTES)
            return ReleaseAsset(id,name,size,null)
        }
        val build=j.getLong("build");require(build>currentBuild() && build<=2100000000L)
        val apk=asset(j.getJSONObject("apk"));require(apk.name=="CloudBot.apk")
        val delta=j.optJSONObject("delta")?.let { d ->
            val from=d.getLong("from");val a=asset(d.getJSONObject("asset"))
            require(a.name=="CloudBot-"+from+"-"+build+".delta" && a.size<apk.size)
            val bs=d.getLong("baseSize");require(bs in 1L..DeltaFormat.MAX_APK_BYTES)
            UpdateDelta(from,sha(d.getString("baseSha")),bs,a,sha(d.getString("sha")))
        }
        val full=j.getBoolean("full")
        require(full || (delta!=null && delta.fromBuild==currentBuild()))
        Saved(UpdateOffer(build,apk,sha(j.getString("sha")),delta),full)
    }.getOrNull() }
    private fun restoredState():UpdateState {
        val saved=savedPlan() ?: return UpdateState()
        val offer=saved.offer
        val ready=ready(offer)
        return if(downloadPrefs.getString("verified",null)==offer.apkSha && ready.isFile && ready.length()==offer.apk.size)
            UpdateState(UpdatePhase.READY,"APK doğrulandı. Kurulum için onay ver.",offer)
        else UpdateState(UpdatePhase.PAUSED,"Kaydedilen indirme • kaldığı yerden devam et.",offer)
    }
    fun download(fullOnly:Boolean) {
        if(busy()) return
        val offer=state.offer ?: return
        if(!fullOnly && offer.delta==null) return
        if(TransferService.activeKind!=null) { set(UpdateState(UpdatePhase.PAUSED,"Başka indirme aktif; önce duraklat.",offer));return }
        try {
            savePlan(offer,fullOnly)
            set(UpdateState(UpdatePhase.DOWNLOADING,"Arka plan indirmesi hazırlanıyor…",offer))
            if(!TransferService.start(context,TransferService.UPDATE))
                set(UpdateState(UpdatePhase.PAUSED,"İndirme servisi meşgul. Devam et.",offer))
        } catch(e:Exception) { report(e,ErrorCode.UPDATE_DOWNLOAD_FAILED,"İndirme hazırlanamadı.",offer) }
    }
    fun pause()=TransferService.pause(context,TransferService.UPDATE)
    fun performDownload(control:TransferControl) {
        val saved=savedPlan() ?: error("Persisted update unavailable")
        val offer=saved.offer
        val delta=if(saved.fullOnly) null else offer.delta ?: error("Delta unavailable")
        val ready=ready(offer)
        control.observer={ p ->
            val phase=when { p.label.startsWith("APK yeniden") -> UpdatePhase.PATCHING; p.label.startsWith("APK ve kalıcı") -> UpdatePhase.VERIFYING;else -> UpdatePhase.DOWNLOADING }
            set(UpdateState(phase,p.label,offer,p.done,p.total,p.bytesPerSecond))
        }
        try {
            check(staging.isDirectory || staging.mkdirs())
            // Remove only obsolete verified/update staging artifacts, not current resume files.
            val keep=mutableSetOf(ready.name,ResumableFile.partial(ready).name)
            offer.delta?.let { keep.add(patch(it).name);keep.add(ResumableFile.partial(patch(it)).name) }
            staging.listFiles()?.filter { it.isFile && it.name !in keep }?.forEach { it.delete() }
            val client=GitHubUpdates(credentials.token())
            control.report("Güncelleme hazırlanıyor",0,offer.apk.size,true)
            if(!ResumableFile.verified(ready,offer.apk.size,offer.apkSha,control)) {
                if(delta!=null) {
                    val patch=patch(delta)
                    val remaining=if(patch.length()==delta.asset.size) 0L else (delta.asset.size-ResumableFile.partial(patch).length()).coerceAtLeast(0)
                    check(staging.usableSpace>=remaining+offer.apk.size+16L*1024*1024) { "Insufficient storage" }
                    client.download(delta.asset,delta.sha,patch,"Delta indiriliyor",control)
                    control.check()
                    control.report("APK yeniden oluşturuluyor",0,offer.apk.size,true)
                    val base=baseFile() ?: error("Base unavailable")
                    DeltaFormat.apply(base,patch,ready,delta.baseSha,offer.apkSha,offer.apk.size) { n,t ->
                        control.check();control.report("APK yeniden oluşturuluyor",n,t)
                    }
                } else client.download(offer.apk,offer.apkSha,ready,"Tam APK indiriliyor",control)
            }
            control.check()
            control.report("APK ve kalıcı imza doğrulanıyor",offer.apk.size,offer.apk.size,true)
            verify(ready,offer)
            control.check()
            check(downloadPrefs.edit().putString("verified",offer.apkSha).commit())
            delta?.let { patch(it).delete() }
            set(UpdateState(UpdatePhase.READY,"APK doğrulandı. Kurulum için onay ver.",offer))
        } catch(e:TransferPaused) {
            set(UpdateState(UpdatePhase.PAUSED,"Duraklatıldı. İndirmeyi kaldığı yerden sürdür.",offer));throw e
        } catch(e:Exception) {
            report(e,ErrorCode.UPDATE_DOWNLOAD_FAILED,"Güncelleme tamamlanamadı. Devam et veya tam APK seç.",offer)
            throw e
        } catch(e:OutOfMemoryError) {
            set(UpdateState(UpdatePhase.PAUSED,"Bellek yetersiz. Tekrar dene.",offer));throw e
        } finally { control.observer=null }
    }
    @Suppress("DEPRECATION")
    private fun verify(file: File,offer: UpdateOffer) {
        require(file.length() == offer.apk.size && DeltaFormat.sha256(file) == offer.apkSha)
        val pm = context.packageManager
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val apk = pm.getPackageArchiveInfo(file.absolutePath,flag) ?: error("Invalid APK")
        val installed = pm.getPackageInfo(context.packageName,flag)
        fun signers(info: PackageInfo): List<String> {
            val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            return signatures.orEmpty().map {
                DeltaFormat.hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray()))
            }
        }
        require(apk.packageName == CLOUD_PACKAGE && installed.packageName == CLOUD_PACKAGE &&
            version(apk) == offer.build && version(apk) > version(installed) &&
            signers(apk) == listOf(CLOUD_SIGNER) && signers(installed) == listOf(CLOUD_SIGNER))
    }
    fun canInstall(): Boolean = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()
    fun install() {
        val offer = state.offer ?: return
        if (state.phase != UpdatePhase.READY || !canInstall()) return
        val ready=ready(offer)
        set(UpdateState(UpdatePhase.INSTALLING,"Android kurulum oturumu hazırlanıyor…",offer))
        worker.execute {
            var id = -1
            val installer = context.packageManager.packageInstaller
            try {
                verify(ready,offer)
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(context.packageName)
                params.setSize(ready.length())
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("base.apk",0,ready.length()).use { output ->
                        ready.inputStream().use { input -> input.copyTo(output,128*1024) }
                        session.fsync(output)
                    }
                    val requestId = id
                    main.post { sessionId = requestId }
                    val status = Intent(context,UpdateStatusReceiver::class.java).setAction(UpdateStatusReceiver.ACTION)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pending = PendingIntent.getBroadcast(context,id,status,flags)
                    session.commit(pending.intentSender)
                }
                ready.delete()
                downloadPrefs.edit().clear().apply()
            } catch (e: Exception) {
                if (id >= 0) runCatching { installer.abandonSession(id) }
                report(e,ErrorCode.UPDATE_INSTALL_FAILED,"Android kurulum oturumu açılamadı.",offer)
            }
        }
    }
    @Suppress("DEPRECATION")
    fun receiveStatus(intent: Intent) {
        if (intent.action != UpdateStatusReceiver.ACTION ||
            intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1) != sessionId || sessionId < 0) return
        val offer = state.offer
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                confirmation = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT,Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirmation == null) {
                    journal.record(ErrorCode.UPDATE_INSTALL_FAILED)
                    sessionId = -1
                    set(UpdateState(UpdatePhase.FAILURE,"Android kurulum onayı alınamadı.",offer))
                }
                else set(UpdateState(UpdatePhase.CONFIRM,"Android kurulum onayı bekliyor.",offer))
            }
            PackageInstaller.STATUS_SUCCESS -> {
                confirmation = null; sessionId = -1
                set(UpdateState(UpdatePhase.CURRENT,"Güncelleme kuruldu."))
            }
            else -> {
                confirmation = null; sessionId = -1
                if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE) != PackageInstaller.STATUS_FAILURE_ABORTED)
                    journal.record(ErrorCode.UPDATE_INSTALL_FAILED)
                set(UpdateState(UpdatePhase.FAILURE,"Kurulum tamamlanmadı veya iptal edildi.",offer))
            }
        }
    }
    fun confirmationIntent(): Intent? = confirmation
}

