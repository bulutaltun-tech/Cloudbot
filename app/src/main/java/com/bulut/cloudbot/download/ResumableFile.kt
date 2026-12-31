package com.bulut.cloudbot.download

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.security.MessageDigest

class TransferPaused : IOException("Transfer paused")
class TransferIntegrity : IOException("Transfer integrity mismatch")
data class TransferProgress(val label:String,val done:Long,val total:Long,val bytesPerSecond:Long=0)

/** Current service instance owns this cancellation token. No credential or URL persisted. */
class TransferControl(private val changed:(TransferProgress)->Unit) {
    @Volatile private var paused=false
    fun pause() { paused=true }
    fun check() { if(paused || Thread.currentThread().isInterrupted) throw TransferPaused() }
    private var lastAt=0L
    private var lastBytes=0L
    private var lastLabel=""
    var observer: ((TransferProgress)->Unit)?=null
    private var base=0L
    private var overall=0L
    fun batch(offset:Long,total:Long) { base=offset;overall=total }
    fun report(label:String,done:Long,total:Long,force:Boolean=false) {
        val now=System.nanoTime()/1_000_000L
        val initial=label!=lastLabel || done<lastBytes
        if(force || initial || now-lastAt>=750 || done==total) {
            val rate=if(initial || lastAt==0L || now<=lastAt) 0L else ((done-lastBytes).coerceAtLeast(0)*1000/(now-lastAt))
            lastAt=now;lastBytes=done;lastLabel=label
            val p=TransferProgress(label,base+done,if(overall>0) overall else total,rate)
            changed(p);observer?.invoke(p)
        }
    }
    fun sleep(ms:Long) {
        var elapsed=0L
        while(elapsed<ms) { check();val step=minOf(250L,ms-elapsed);Thread.sleep(step);elapsed+=step }
    }
}

/** Retain .part on transport interruption. Only a length + SHA-256 verified file is promoted. */
object ResumableFile {
    fun partial(target:File)=File(target.parentFile,target.name+".part")
    fun verified(file:File,size:Long,sha:String,control:TransferControl):Boolean {
        if(!file.isFile || file.length()!=size) return false
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val b=ByteArray(256*1024)
            while(true) { control.check();val n=input.read(b);if(n<0) break;md.update(b,0,n) }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }==sha
    }
    /** Reject wrong ranges before writing. A server ignoring Range can restart safely from zero. */
    internal fun startOffset(status:Int,range:String?,offset:Long,total:Long):Long {
        if(status==200) return 0L
        if(status!=206) throw IOException("HTTP response unavailable")
        val m=Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(range.orEmpty())
            ?: throw TransferIntegrity()
        val (start,end,size)=m.destructured
        if(start.toLongOrNull()!=offset || end.toLongOrNull()!=total-1 || size.toLongOrNull()!=total || offset>=total)
            throw TransferIntegrity()
        return offset
    }
    fun download(target:File,size:Long,sha:String,label:String,control:TransferControl,
                 opener:(Long)->HttpURLConnection) {
        require(size>0 && sha.matches(Regex("[a-f0-9]{64}")))
        check(target.parentFile?.let { it.isDirectory || it.mkdirs() }==true)
        val part=partial(target)
        control.report("Doğrulanıyor: $label",0,size,true)
        if(verified(target,size,sha,control)) { part.delete();return }
        if(target.exists()) check(target.delete())
        if(part.length()>size) check(part.delete())
        var retries=0
        while(true) {
            control.check()
            try {
                if(part.length()<size) {
                    val offset=part.length()
                    check(target.parentFile!!.usableSpace>=size-offset+16L*1024*1024) { "Depolama yetersiz." }
                    val conn=opener(offset)
                    try {
                        val begin=startOffset(conn.responseCode,conn.getHeaderField("Content-Range"),offset,size)
                        val encoding=conn.getHeaderField("Content-Encoding")
                        if(!encoding.isNullOrBlank() && !encoding.equals("identity",true)) throw TransferIntegrity()
                        val length=conn.getHeaderField("Content-Length")?.toLongOrNull()
                        if(length!=null && length!=size-begin) throw TransferIntegrity()
                        var count=begin
                        control.report(label,count,size,true)
                        conn.inputStream.buffered().use { input ->
                            FileOutputStream(part,begin>0).use { out ->
                                val buffer=ByteArray(128*1024)
                                try {
                                    while(count<size) {
                                        control.check()
                                        val n=input.read(buffer,0,minOf(buffer.size.toLong(),size-count).toInt())
                                        if(n<0) throw IOException("Incomplete transfer")
                                        if(n==0) continue
                                        out.write(buffer,0,n);count+=n
                                        control.report(label,count,size)
                                    }
                                    if(input.read()!=-1) throw TransferIntegrity()
                                } finally { out.fd.sync() }
                            }
                        }
                    } finally { conn.disconnect() }
                }
                control.check()
                control.report("SHA256 doğrulanıyor: $label",size,size,true)
                if(!verified(part,size,sha,control)) { part.delete();throw TransferIntegrity() }
                check(part.renameTo(target)) { "Dosya taşınamadı." }
                control.report("Doğrulandı: $label",size,size,true)
                return
            } catch(e:TransferPaused) { throw e }
            catch(e:TransferIntegrity) { part.delete();throw e }
            catch(e:IOException) {
                control.check()
                if(++retries>5) throw e
                control.report("Bağlantı bekleniyor ($retries/5): $label",part.length(),size,true)
                control.sleep(minOf(30000L,2000L*retries*retries))
            }
        }
    }
}
