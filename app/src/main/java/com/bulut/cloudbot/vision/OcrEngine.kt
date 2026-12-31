package com.bulut.cloudbot.vision

import android.graphics.Bitmap
import android.os.SystemClock
import com.bulut.cloudbot.capture.CaptureFrame
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorJournal
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

data class OcrCandidate(val value: String,val bounds: Region,val screenX: Float,val screenY: Float)
data class OcrResult(val candidates: List<OcrCandidate>,val elapsedMs: Long,val failure: VisionFailure? = null,
                     val objects: List<SceneObject> = emptyList())

/** Read-only bundled Latin OCR. No raw text or frame is written to storage/logs. */
object OcrEngine {
    fun recognize(frame: CaptureFrame,journal: ErrorJournal,lexicon: SceneLexicon? = null,callback: (OcrResult) -> Unit) {
        val start = SystemClock.elapsedRealtime()
        val source = frame.bitmap
        if (!frame.geometry.valid() || source.width.toLong()*source.height > 4_000_000L) {
            callback(OcrResult(emptyList(),0,VisionFailure.INVALID_INPUT)); return
        }
        var owned: Bitmap? = null
        var client: TextRecognizer? = null
        fun failed(failure: VisionFailure) {
            owned?.recycle()
            runCatching { client?.close() }
            callback(OcrResult(emptyList(),SystemClock.elapsedRealtime()-start,failure))
        }
        try {
            val bitmap = source.copy(Bitmap.Config.ARGB_8888,false) ?: error("OCR image copy failed")
            owned = bitmap
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            client = recognizer
            val image = InputImage.fromBitmap(bitmap,0)
            val geometry = frame.geometry
            val w = bitmap.width
            val h = bitmap.height
            // Default Task listener delivers on Android main thread.
            recognizer.process(image).addOnCompleteListener { task ->
                val result = try {
                    if (!task.isSuccessful) {
                        // Never propagate SDK error text that might contain image metadata.
                        journal.record(ErrorCode.VISION_FAILED,IllegalStateException("Local OCR failed"))
                        OcrResult(emptyList(),SystemClock.elapsedRealtime()-start,VisionFailure.NATIVE_ERROR)
                    } else {
                        val candidates = task.result.textBlocks.asSequence().flatMap { it.lines.asSequence() }
                            .flatMap { line -> line.elements.asSequence() }.mapNotNull { element ->
                                val value = numericOcrValue(element.text) ?: return@mapNotNull null
                                val b = element.boundingBox ?: return@mapNotNull null
                                val region = Region(b.left,b.top,b.width(),b.height())
                                if (!region.inside(w,h)) return@mapNotNull null
                                val center = geometry.toScreen(b.left+(b.width()-1)/2f,b.top+(b.height()-1)/2f)
                                    ?: return@mapNotNull null
                                OcrCandidate(value,region,center.first,center.second)
                            }.take(32).toList()
                        val labels = if (lexicon == null) emptyList() else task.result.textBlocks.asSequence()
                            .flatMap { it.lines.asSequence() }.mapNotNull { line ->
                                val label = lexicon.resolve(line.text) ?: return@mapNotNull null
                                val b = line.boundingBox ?: return@mapNotNull null
                                sceneObject(label.kind,label.id,label.name,Region(b.left,b.top,b.width(),b.height()),
                                    geometry,.80,ObjectEvidence.CATALOG_LABEL)
                            }.take(40).toList()
                        OcrResult(candidates,SystemClock.elapsedRealtime()-start,objects=labels)
                    }
                } catch (e: Exception) {
                    journal.record(ErrorCode.VISION_FAILED,IllegalStateException("Local OCR result invalid"))
                    OcrResult(emptyList(),SystemClock.elapsedRealtime()-start,VisionFailure.NATIVE_ERROR)
                } catch (e: OutOfMemoryError) {
                    journal.record(ErrorCode.VISION_FAILED,e)
                    OcrResult(emptyList(),SystemClock.elapsedRealtime()-start,VisionFailure.MEMORY_LIMIT)
                } finally {
                    bitmap.recycle()
                    runCatching { recognizer.close() }
                }
                callback(result)
            }
        } catch (e: OutOfMemoryError) {
            journal.record(ErrorCode.VISION_FAILED,e); failed(VisionFailure.MEMORY_LIMIT)
        } catch (e: LinkageError) {
            journal.record(ErrorCode.VISION_FAILED,e); failed(VisionFailure.NATIVE_ERROR)
        } catch (e: Exception) {
            journal.record(ErrorCode.VISION_FAILED,IllegalStateException("Local OCR initialization failed"))
            failed(VisionFailure.NATIVE_ERROR)
        }
    }
}

