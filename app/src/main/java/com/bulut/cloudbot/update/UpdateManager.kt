package com.bulut.cloudbot.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    private val staging = File(context.cacheDir,"cloudbot_update")
    private val ready = File(staging,"verified.apk")
    private val patch = File(staging,"download.delta")
    private var sessionId = -1
    private var confirmation: Intent? = null
    private var lastProgress = 0L
    var state = UpdateState()
        private set

    fun addListener(listener: () -> Unit) { listeners.add(listener) }
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
    private fun set(value: UpdateState) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { set(value) }; return }
        state = value
        listeners.toList().forEach { it() }
    }
    private fun busy() = state.phase in setOf(UpdatePhase.CHECKING,UpdatePhase.DOWNLOADING,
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
    fun download(fullOnly: Boolean) {
        if (busy()) return
        val offer = state.offer ?: return
        val delta = if (fullOnly) null else offer.delta
        if (!fullOnly && delta == null) {
            set(UpdateState(UpdatePhase.OFFER,offer.deltaUnavailable?.explanation ?: "Delta bulunamadı.",offer))
            return
        }
        set(UpdateState(UpdatePhase.DOWNLOADING,if (delta == null) "Tam APK indiriliyor…" else "Delta indiriliyor…",offer))
        worker.execute {
            try {
                check(staging.isDirectory || staging.mkdirs())
                ready.delete(); patch.delete()
                val needed = offer.apk.size + (delta?.asset?.size ?: 0L) + offer.apk.size + 16*1024*1024L
                check(staging.usableSpace >= needed) { "Insufficient storage" }
                val client = GitHubUpdates(credentials.token())
                lastProgress = 0L
                if (delta != null) {
                    client.download(delta.asset,delta.sha,patch) { n,t ->
                        progress(UpdatePhase.DOWNLOADING,"Delta indiriliyor…",offer,n,t)
                    }
                    set(UpdateState(UpdatePhase.PATCHING,"APK yeniden oluşturuluyor…",offer))
                    lastProgress = 0L
                    val base = baseFile() ?: error("Base unavailable")
                    DeltaFormat.apply(base,patch,ready,delta.baseSha,offer.apkSha,offer.apk.size) { n,t ->
                        progress(UpdatePhase.PATCHING,"APK yeniden oluşturuluyor…",offer,n,t)
                    }
                    patch.delete()
                } else client.download(offer.apk,offer.apkSha,ready) { n,t ->
                    progress(UpdatePhase.DOWNLOADING,"Tam APK indiriliyor…",offer,n,t)
                }
                set(UpdateState(UpdatePhase.VERIFYING,"APK ve kalıcı imza doğrulanıyor…",offer))
                verify(ready,offer)
                set(UpdateState(UpdatePhase.READY,"APK doğrulandı. Kurulum için onay ver.",offer))
            } catch (e: Exception) {
                ready.delete(); patch.delete()
                report(e,ErrorCode.UPDATE_DOWNLOAD_FAILED,if (delta != null) "Delta uygulanamadı. Tam APK seçeneğini kullanabilirsin." else "APK indirme/doğrulama başarısız.",offer)
            }
        }
    }
    private fun progress(phase: UpdatePhase,message: String,offer: UpdateOffer,n: Long,t: Long) {
        val now = SystemClock.elapsedRealtime()
        if (n == t || now-lastProgress >= 200) {
            lastProgress = now
            set(UpdateState(phase,message,offer,n,t))
        }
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

