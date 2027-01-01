package com.bulut.cloudbot.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors

/** Local, user-supplied cropped reference images only. Never stores captured frames. */
class VisualReferenceStore(private val context: Context) {
    companion object {
        private const val MAX_BYTES = 8 * 1024 * 1024
        private const val MAX_PIXELS = 256_000L
        private const val MAX_EDGE = 1024
        private const val MAX_SCREEN_BYTES = 24 * 1024 * 1024
        private const val CACHE_BYTES = 8 * 1024 * 1024
    }
    private val root = File(context.noBackupFilesDir, "visual_references")
    private val prefs = context.getSharedPreferences("visual_reference_selection", Context.MODE_PRIVATE)
    val worker = Executors.newSingleThreadExecutor()
    private val cache = LinkedHashMap<String,Bitmap>(16,.75f,true)
    private var cachedBytes = 0L

    fun referenceCount(): Int = root.listFiles()?.count { it.name.matches(Regex("[a-f0-9]{64}\\.png")) } ?: 0

    fun calibration(reference: VisualReference): ReferenceCalibration? {
        val value = prefs.getString("cal:" + reference.id,null) ?: return null
        val parts = value.split(":")
        if (parts.size != 2) return null
        val w = parts[0].toIntOrNull() ?: return null
        val h = parts[1].toIntOrNull() ?: return null
        return ReferenceCalibration(w,h).takeIf { it.valid() }
    }

    private fun invalidate(id: String) = synchronized(cache) {
        cache.remove(id)?.let { cachedBytes -= it.allocationByteCount; it.recycle() }
    }

    fun clearCache() = synchronized(cache) {
        cache.values.forEach { it.recycle() }
        cache.clear()
        cachedBytes = 0L
    }

    /** Worker-only; a low-resolution preview never persists. Caller owns the bitmap. */
    fun preview(uri: Uri): ReferencePreview {
        val bytes = source(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        require(ReferenceCalibration(w,h).valid()) { "Invalid screenshot dimensions" }
        var sample = 1
        while (maxOf(w,h)/sample > 1200) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            if (android.os.Build.VERSION.SDK_INT >= 26) inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        }) ?: error("Invalid screenshot")
        return ReferencePreview(bitmap,w,h)
    }

    private fun source(uri: Uri): ByteArray = context.contentResolver.openInputStream(uri)
        ?.use { readBounded(it,MAX_SCREEN_BYTES) } ?: error("Image unavailable")

    /** Explicit crop of a user-selected screenshot; only the selected patch is persisted. */
    @Suppress("DEPRECATION")
    fun importCrop(reference: VisualReference,uri: Uri,region: Region,sourceWidth: Int,sourceHeight: Int) {
        require(ReferenceCalibration(sourceWidth,sourceHeight).valid())
        require(validReferenceCrop(region,sourceWidth,sourceHeight))
        if (region.x == 0 && region.y == 0 && region.width == sourceWidth && region.height == sourceHeight) {
            importImage(reference,uri); return
        }
        val bytes = source(uri)
        val decoder = BitmapRegionDecoder.newInstance(bytes,0,bytes.size,false) ?: error("Image unavailable")
        try {
            require(decoder.width == sourceWidth && decoder.height == sourceHeight)
            val bitmap = decoder.decodeRegion(Rect(region.x,region.y,region.x+region.width,region.y+region.height),
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888
            if (android.os.Build.VERSION.SDK_INT >= 26) inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB) })
                ?: error("Crop unavailable")
            try {
                require(bitmap.width == region.width && bitmap.height == region.height)
                writeReference(reference,bitmap,if (minOf(sourceWidth,sourceHeight) < 360 || sourceWidth.toLong()*sourceHeight < 300_000)
                    null else ReferenceCalibration(sourceWidth,sourceHeight))
            } finally { bitmap.recycle() }
        } finally { decoder.recycle() }
    }


    private fun file(reference: VisualReference): AtomicFile = AtomicFile(File(root, reference.id + ".png"))
    fun has(reference: VisualReference): Boolean = file(reference).baseFile.isFile
    fun selectedId(): String? = prefs.getString("selected_id", null)
    fun select(reference: VisualReference) {
        require(has(reference))
        prefs.edit().putString("selected_id", reference.id).apply()
    }

    /** Invoke on the worker. Store a bounded, normalized PNG without original metadata. */
    fun importImage(reference: VisualReference, uri: Uri) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { readBounded(it) }
            ?: error("Image unavailable")
        val bitmap = decode(bytes)
        try { writeReference(reference,bitmap,null) } finally { bitmap.recycle() }
    }

    /** The review service supplies a bounded crop only after explicit consent. */
    internal fun writeLearned(reference: VisualReference, bitmap: Bitmap, calibration: ReferenceCalibration) {
        require(reference.moduleId == "learned_visual")
        require(validReferenceCrop(Region(0,0,bitmap.width,bitmap.height),bitmap.width,bitmap.height))
        writeReference(reference,bitmap,calibration.takeIf { it.valid() })
    }

    private fun writeReference(reference: VisualReference,bitmap: Bitmap,calibration: ReferenceCalibration?) {
        check(root.isDirectory || root.mkdirs())
        // Calibration must never describe an old image after a failed/retried replacement.
        check(prefs.edit().remove("cal:" + reference.id).commit())
        invalidate(reference.id)
        val target = file(reference)
        val stream = target.startWrite()
        try {
            check(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream))
            target.finishWrite(stream)
        } catch (e: Throwable) {
            target.failWrite(stream)
            throw e
        }
        calibration?.let { prefs.edit().putString("cal:" + reference.id,"${it.width}:${it.height}").apply() }
    }

    /** Cache owns its bitmaps. Callers receive an independently recyclable copy. */
    fun load(reference: VisualReference): Bitmap {
        synchronized(cache) {
            cache[reference.id]?.let { return it.copy(Bitmap.Config.ARGB_8888,false) ?: error("Reference copy failed") }
        }
        val decoded = file(reference).openRead().use { decode(readBounded(it)) }
        synchronized(cache) {
            try {
                val copy = decoded.copy(Bitmap.Config.ARGB_8888,false) ?: error("Reference copy failed")
                invalidate(reference.id)
                cache[reference.id] = decoded
                cachedBytes += decoded.allocationByteCount
                while (cachedBytes > CACHE_BYTES && cache.isNotEmpty()) {
                    invalidate(cache.entries.first().key)
                }
                return copy
            } catch (e: Throwable) {
                if (cache[reference.id] === decoded) invalidate(reference.id) else decoded.recycle()
                throw e
            }
        }
    }

    fun delete(reference: VisualReference) {
        invalidate(reference.id)
        file(reference).delete()
        val edit = prefs.edit().remove("cal:" + reference.id)
        if (selectedId() == reference.id) edit.remove("selected_id")
        edit.apply()
    }

    private fun readBounded(input: InputStream,limit: Int = MAX_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(count > 0)
            require(out.size().toLong() + count <= limit)
            out.write(buffer,0,count)
        }
        return out.toByteArray()
    }

    private fun decode(bytes: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        require(w in 16..MAX_EDGE && h in 16..MAX_EDGE && w.toLong()*h <= MAX_PIXELS) {
            "Reference must be a small cropped image"
        }
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888
            if (android.os.Build.VERSION.SDK_INT >= 26) inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB) }
        val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size,options) ?: error("Invalid image")
        if (bitmap.width != w || bitmap.height != h) {
            bitmap.recycle()
            error("Unexpected decoded dimensions")
        }
        return bitmap
    }
}

/** Caller owns the temporary downsampled preview. */
data class ReferencePreview(val bitmap: Bitmap,val sourceWidth: Int,val sourceHeight: Int)
