package com.bulut.cloudbot.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.MainActivity
import com.bulut.cloudbot.diagnostics.ErrorCode
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit user-started foreground dataSync; never starts from boot. */
class TransferService:Service() {
    companion object {
        const val MODEL="model"
        const val UPDATE="update"
        private const val START="com.bulut.cloudbot.download.START"
        private const val PAUSE="com.bulut.cloudbot.download.PAUSE"
        private const val KIND="kind"
        private const val CHANNEL="cloudbot_downloads"
        private const val NOTIFICATION=72
        private val gate=AtomicBoolean(false)
        @Volatile private var pendingKind:String?=null
        @Volatile var activeKind:String?=null
            private set
        @Synchronized fun start(context:Context,kind:String):Boolean {
            if(kind !in listOf(MODEL,UPDATE) || gate.get() || pendingKind!=null) return false
            pendingKind=kind
            return try {
                val i=Intent(context,TransferService::class.java).setAction(START).putExtra(KIND,kind)
                if(Build.VERSION.SDK_INT>=26) context.startForegroundService(i) else context.startService(i)
                true
            } catch(e:Exception) { pendingKind=null;false }
        }
        fun pause(context:Context,kind:String) {
            if(activeKind==kind) runCatching { context.startService(Intent(context,TransferService::class.java).setAction(PAUSE).putExtra(KIND,kind)) }
        }
        private fun prefs(context:Context)=context.getSharedPreferences("cloudbot_transfer",Context.MODE_PRIVATE)
        fun wasPaused(context:Context,kind:String):Boolean =
            prefs(context).getString("kind",null)==kind && prefs(context).getString("status",null) in listOf("running","paused","failed")
    }
    private val worker=Executors.newSingleThreadExecutor()
    private val main=Handler(Looper.getMainLooper())
    private val cloud get()=application as CloudBotApplication
    private var control:TransferControl?=null
    private var kind:String?=null
    private var latest=TransferProgress("Hazırlanıyor…",0,0)
    private var destroyed=false
    private var finished=false
    private val nm get()=getSystemService(NotificationManager::class.java)
    private fun save(k:String,state:String) {
        prefs(this).edit().putString("kind",k).putString("status",state).commit()
    }
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val k=intent?.getStringExtra(KIND)
        if(intent?.action==PAUSE) {
            if(k==kind && control!=null) {
                control?.pause();latest=latest.copy(label="Duraklatılıyor…",bytesPerSecond=0)
                show(notification(k!!,latest,true))
            } else if(kind==null) stopSelf(startId)
            return START_NOT_STICKY
        }
        if(intent?.action!=START || k !in listOf(MODEL,UPDATE) || k==null) { stopSelf(startId);return START_NOT_STICKY }
        if(pendingKind==k) pendingKind=null
        if(kind!=null) return START_NOT_STICKY
        if(!gate.compareAndSet(false,true)) { stopSelf(startId);return START_NOT_STICKY }
        kind=k;activeKind=k
        try {
            if(Build.VERSION.SDK_INT>=26) nm?.createNotificationChannel(NotificationChannel(CHANNEL,"CloudBot indirmeleri",NotificationManager.IMPORTANCE_LOW))
            val n=notification(k,latest,true)
            if(Build.VERSION.SDK_INT>=29) startForeground(NOTIFICATION,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NOTIFICATION,n)
            save(k,"running")
        } catch(e:Exception) {
            cloud.errors.record(ErrorCode.UPDATE_DOWNLOAD_FAILED,e)
            activeKind=null;gate.set(false);kind=null;stopSelf(startId);return START_NOT_STICKY
        }
        val token=TransferControl { p -> main.post {
            if(!destroyed && !finished) { latest=p;show(notification(k,p,true)) }
        } }
        control=token
        worker.execute {
            var outcome="complete"
            try {
                if(k==MODEL) cloud.qwenVision.performDownload(token) else cloud.updates.performDownload(token)
                token.check()
            } catch(e:TransferPaused) { outcome="paused" }
            catch(e:Exception) { outcome="failed";cloud.errors.record(if(k==MODEL) ErrorCode.QWEN_FAILED else ErrorCode.UPDATE_DOWNLOAD_FAILED,e) }
            catch(e:OutOfMemoryError) { outcome="failed";cloud.errors.record(if(k==MODEL) ErrorCode.QWEN_FAILED else ErrorCode.UPDATE_DOWNLOAD_FAILED,e) }
            finally {
                val result=outcome
                main.post {
                    activeKind=null;gate.set(false)
                    if(!destroyed) {
                        finished=true;save(k,result)
                        val label=when(result) { "complete" -> "İndirme ve doğrulama tamamlandı."; "paused" -> "Duraklatıldı • kaldığı yerden devam et"; else -> "İndirme tamamlanamadı • yeniden dene" }
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        show(notification(k,latest.copy(label=label,bytesPerSecond=0),false,result!="complete"))
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }
    private fun action(k:String,act:String,code:Int):PendingIntent {
        val i=Intent(this,TransferService::class.java).setAction(act).putExtra(KIND,k)
        val flags=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if(act==START && Build.VERSION.SDK_INT>=26) PendingIntent.getForegroundService(this,code,i,flags)
            else PendingIntent.getService(this,code,i,flags)
    }
    private fun notification(k:String,p:TransferProgress,running:Boolean,resumable:Boolean=false):Notification {
        val title=if(k==MODEL) "Qwen model indirmesi" else "CloudBot güncellemesi"
        val percent=if(p.total>0) (p.done*100/p.total).coerceIn(0,100).toInt() else 0
        val details=if(p.total>0) "$percent% • "+mb((p.total-p.done).coerceAtLeast(0))+" kaldı • "+mb(p.bytesPerSecond)+"/sn" else p.label
        val open=PendingIntent.getActivity(this,73,Intent(this,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("cloudbot.panel.page",if(k==MODEL) "qwen" else "update"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b=if(Build.VERSION.SDK_INT>=26) Notification.Builder(this,CHANNEL) else Notification.Builder(this)
        b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(title).setContentText(details)
            .setStyle(Notification.BigTextStyle().bigText(p.label+"\n"+details)).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(running).setAutoCancel(!running)
        if(running) b.setProgress(100,percent,p.total<=0).addAction(Notification.Action.Builder(null,"Duraklat",action(k,PAUSE,74)).build())
        else if(resumable) b.addAction(Notification.Action.Builder(null,"Devam et",action(k,START,75)).build())
        return b.build()
    }
    private fun show(n:Notification) {
        if(Build.VERSION.SDK_INT<33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED) nm?.notify(NOTIFICATION,n)
    }
    private fun mb(v:Long)=String.format(Locale.ROOT,"%.2f MB",v/1_000_000.0)
    override fun onTimeout(startId:Int,fgsType:Int) { control?.pause();stopSelf() }
    override fun onDestroy() {
        destroyed=true
        if(!finished) { control?.pause();kind?.let { save(it,"paused") } }
        worker.shutdown()
        super.onDestroy()
    }
}
