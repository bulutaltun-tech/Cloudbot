package com.bulut.cloudbot.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
    }
    private val root = File(context.noBackupFilesDir, "visual_references")
    private val prefs = context.getSharedPreferences("visual_reference_selection", Context.MODE_PRIVATE)
    val worker = Executors.newSingleThreadExecutor()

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
        try {
            check(root.isDirectory || root.mkdirs())
            val target = file(reference)
            val stream = target.startWrite()
            try {
                check(bitmap.compress(Bitmap.CompressFormat.PNG,100,stream))
                target.finishWrite(stream)
            } catch (e: Throwable) {
                target.failWrite(stream)
                throw e
            }
        } finally { bitmap.recycle() }
    }

    /** Caller owns returned bitmap and must recycle after use. */
    fun load(reference: VisualReference): Bitmap =
        file(reference).openRead().use { decode(readBounded(it)) }

    fun delete(reference: VisualReference) {
        file(reference).delete()
        if (selectedId() == reference.id) prefs.edit().remove("selected_id").apply()
    }

    private fun readBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(count > 0)
            require(out.size().toLong() + count <= MAX_BYTES)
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
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size,options) ?: error("Invalid image")
        if (bitmap.width != w || bitmap.height != h) {
            bitmap.recycle()
            error("Unexpected decoded dimensions")
        }
        return bitmap
    }
}
