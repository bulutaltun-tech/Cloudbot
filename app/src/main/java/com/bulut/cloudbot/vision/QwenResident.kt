package com.bulut.cloudbot.vision

import android.content.Context
import android.graphics.Bitmap
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.SecureRandom
import kotlin.math.max

/** Private, in-process-owned native inference service. No TCP listener, remote access or UI. */
@android.annotation.TargetApi(28)
internal class QwenResident(private val context: Context, private val model: File, private val projector: File) {
    private val dir=java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(),"qw-").toFile()
    private val path=File(dir,"m.sock").absolutePath
    private val key=ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
    @Volatile private var child: Process?=null
    @Volatile private var socket: LocalSocket?=null
    @Volatile private var closed=false
    val alive get()=child?.isAlive==true && !closed

    fun boot(checkSafe: () -> Unit) {
        check(!closed && path.toByteArray().size<104) { "Yerel soket yolu geçersiz." }
        val nativeDir=File(context.applicationInfo.nativeLibraryDir)
        val exe=File(nativeDir,"libcloudbot_qwen.so")
        check(exe.canExecute()) { "ARM64 Qwen motoru çalıştırılamıyor." }
        val keyFile=File(dir,"key").apply { writeText(key+"\n") }
        val args=listOf(exe.absolutePath,"-m",model.absolutePath,"--mmproj",projector.absolutePath,
            "--host",path,"--api-key-file",keyFile.absolutePath,"--no-webui","--no-agent","--no-ui-mcp-proxy",
            "--offline","-ngl","0","--no-mmproj-offload","-c","4096","-t","4","-np","1",
            "--image-max-tokens","768","--timeout","180")
        val b=ProcessBuilder(args).directory(nativeDir).redirectOutput(File("/dev/null")).redirectError(File("/dev/null"))
        b.environment()["LD_LIBRARY_PATH"]=nativeDir.absolutePath
        b.environment()["GGML_BACKEND_PATH"]=nativeDir.absolutePath
        val p=b.start();child=p;p.outputStream.close()
        if(closed) { p.destroyForcibly();error("Durduruldu") }
        val deadline=SystemClock.elapsedRealtime()+180000
        while(SystemClock.elapsedRealtime()<deadline) {
            checkSafe();check(alive) { "Yerel motor başlatılamadı." }
            if(runCatching { JSONObject(request("/health",null,2000)).optString("status")=="ok" }.getOrDefault(false)) {
                keyFile.delete();return
            }
            Thread.sleep(350)
        }
        error("Model yükleme zaman aşımı.")
    }

    fun infer(images: List<Bitmap>,prompt: String,maxTokens:Int=200,schema:JSONObject?=null): String {
        check(alive && images.size in 1..2 && prompt.length<=7000)
        val content=JSONArray()
        for(image in images) {
            val factor=minOf(1.0,1024.0/max(image.width,image.height))
            val scaled=if(factor<1) Bitmap.createScaledBitmap(image,(image.width*factor).toInt().coerceAtLeast(1),(image.height*factor).toInt().coerceAtLeast(1),true) else image
            try {
                val bytes=ByteArrayOutputStream()
                check(scaled.compress(Bitmap.CompressFormat.PNG,100,bytes))
                content.put(JSONObject().put("type","image_url").put("image_url",JSONObject().put("url","data:image/png;base64,"+Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP))))
            } finally { if(scaled!==image) scaled.recycle() }
        }
        content.put(JSONObject().put("type","text").put("text",prompt))
        val body=JSONObject().put("messages",JSONArray().put(JSONObject().put("role","user").put("content",content)))
            .put("response_format",JSONObject().put("type","json_object").also { if(schema!=null) it.put("schema",schema) }).put("temperature",0).put("top_k",1).put("max_tokens",maxTokens.coerceIn(32,200)).put("stream",false).put("cache_prompt",false)
        val result=JSONObject(request("/v1/chat/completions",body.toString(),180000))
        val contentText=result.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        check(contentText.isNotBlank() && contentText.length<=8000)
        return contentText
    }

    private fun request(endpoint: String, body: String?, timeout: Int): String {
        check(!closed)
        val s=LocalSocket();socket=s
        try {
            check(!closed)
            s.connect(LocalSocketAddress(path,LocalSocketAddress.Namespace.FILESYSTEM))
            s.soTimeout=timeout
            val payload=body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val verb=if(body==null) "GET" else "POST"
            val header="$verb $endpoint HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer $key\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\n\r\n"
            s.outputStream.apply { write(header.toByteArray(Charsets.US_ASCII));write(payload);flush() }
            val input=BufferedInputStream(s.inputStream)
            val status=line(input);check(status.startsWith("HTTP/1.") && status.split(" ").getOrNull(1)=="200") { "Yerel çıkarım yanıtı başarısız." }
            val headers=linkedMapOf<String,String>()
            repeat(64) {
                val h=line(input)
                if(h.isEmpty()) {
                    val size=headers["content-length"]?.toIntOrNull()
                    val bytes=if(size!=null) exact(input,size) else if(headers["transfer-encoding"]?.equals("chunked",true)==true) {
                        val out=ByteArrayOutputStream()
                        while(true) {
                            val n=line(input).substringBefore(';').toInt(16)
                            if(n==0) break
                            check(n>0 && out.size()+n<=262144)
                            out.write(exact(input,n));check(line(input).isEmpty())
                        }
                        out.toByteArray()
                    } else error("Yerel yanıt boyutu yok.")
                    return bytes.toString(Charsets.UTF_8)
                }
                val idx=h.indexOf(':');check(idx>0)
                headers[h.substring(0,idx).lowercase(java.util.Locale.ROOT)]=h.substring(idx+1).trim()
            }
            error("Yerel yanıt başlığı sınırı.")
        } finally { runCatching { s.close() };if(socket===s) socket=null }
    }
    private fun line(input: InputStream): String {
        val out=ByteArrayOutputStream()
        while(out.size()<8192) {
            val c=input.read();check(c>=0)
            if(c==10) return out.toString("US-ASCII").trimEnd('\r')
            out.write(c)
        }
        error("Yerel yanıt satırı sınırı.")
    }
    private fun exact(input: InputStream,n: Int): ByteArray {
        check(n in 0..262144)
        val b=ByteArray(n);var at=0
        while(at<n) { val k=input.read(b,at,n-at);check(k>0);at+=k }
        return b
    }

    fun abort() {
        closed=true
        runCatching { socket?.close() }
        runCatching { child?.destroyForcibly() }
    }
    fun dispose() { abort();runCatching { child?.waitFor(3,java.util.concurrent.TimeUnit.SECONDS) };dir.deleteRecursively() }
}
