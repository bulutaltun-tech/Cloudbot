package com.bulut.cloudbot.vision

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import org.json.JSONObject
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.roundToInt

/** Only a verified, licensed, app-bundled detector may be loaded. No network calls.
 * All methods (including close) belong to the visual worker. */
internal class LocalYolo private constructor(private val session: OrtSession, private val labels: List<String>): AutoCloseable {
    companion object {
        private const val MANIFEST = "detector/manifest.json"
        private const val WEIGHTS = "detector/model.onnx"
        fun present(context: Context): Boolean = context.assets.list("detector")?.contains("manifest.json") == true
        fun load(context: Context): LocalYolo {
            val manifest = context.assets.open(MANIFEST).bufferedReader().use { JSONObject(it.readText()) }
            require(manifest.getInt("input_size")==640 && manifest.getString("format")=="yolo_raw_v1")
            require(manifest.getString("source").isNotBlank() && manifest.getString("license").isNotBlank())
            val arr=manifest.getJSONArray("labels")
            require(arr.length() in 3..1024)
            val labels=(0 until arr.length()).map { arr.getString(it) }
            require(labels.distinct().size==labels.size && labels.all { it.matches(Regex("[a-z0-9_]{1,100}")) })
            require(labels.containsAll(listOf("tool_foice","empty_field","unsafe_ui")) && labels.any { it=="mature_crop" || it.startsWith("ripe_") })
            val bytes=context.assets.open(WEIGHTS).use { input ->
                val output=java.io.ByteArrayOutputStream(); val buf=ByteArray(65536)
                while(true) { val n=input.read(buf);if(n<0) break;require(output.size()+n<=32*1024*1024);output.write(buf,0,n) }
                output.toByteArray()
            }
            val digest=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            require(digest==manifest.getString("sha256")) { "Detector SHA-256 mismatch" }
            val session=OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1)
                OrtEnvironment.getEnvironment().createSession(bytes,options)
            }
            try {
                val input=session.inputInfo.values.single().info as TensorInfo
                require(input.type==OnnxJavaType.FLOAT && input.shape.contentEquals(longArrayOf(1,3,640,640)))
                val output=session.outputInfo.values.single().info as TensorInfo
                require(output.type==OnnxJavaType.FLOAT && output.shape.contentEquals(longArrayOf(1,4L+labels.size,8400)))
                return LocalYolo(session,labels)
            } catch(t:Throwable) { session.close();throw t }
        }
    }
    fun detect(bitmap:Bitmap):List<YoloHit> {
        val size=YoloOutput.SIZE
        val scale=minOf(size.toDouble()/bitmap.width,size.toDouble()/bitmap.height)
        val rw=(bitmap.width*scale).roundToInt().coerceIn(1,size)
        val rh=(bitmap.height*scale).roundToInt().coerceIn(1,size)
        val left=(size-rw)/2;val top=(size-rh)/2
        val image=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        val pixels=IntArray(size*size)
        try {
            val canvas=Canvas(image);canvas.drawColor(Color.rgb(114,114,114))
            canvas.drawBitmap(bitmap,null,Rect(left,top,left+rw,top+rh),Paint(Paint.FILTER_BITMAP_FLAG))
            image.getPixels(pixels,0,size,0,0,size,size)
        } finally { image.recycle() }
        val data=FloatArray(3*pixels.size)
        for(i in pixels.indices) {
            val p=pixels[i];data[i]=(p shr 16 and 255)/255f;data[pixels.size+i]=(p shr 8 and 255)/255f;data[2*pixels.size+i]=(p and 255)/255f
        }
        return OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(data),longArrayOf(1,3,640,640)).use { tensor ->
            session.run(mapOf(session.inputNames.single() to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val rows=(result[0].value as Array<Array<FloatArray>>).single()
                YoloOutput.decode(rows,labels,bitmap.width,bitmap.height)
            }
        }
    }
    override fun close()=session.close()
}
