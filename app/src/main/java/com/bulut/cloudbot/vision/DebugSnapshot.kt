package com.bulut.cloudbot.vision

import android.graphics.Bitmap
import com.bulut.cloudbot.capture.CaptureFrame

/** Frozen, in-memory diagnostic only. Caller owns bitmap and must release it.
 * Coordinates remain in the original capture space, even when the bitmap is scaled. */
data class DebugSnapshot(
    val bitmap: Bitmap, val sourceWidth: Int, val sourceHeight: Int,
    val objects: List<SceneObject> = emptyList(),
    val rois: Map<HudKind,Region> = emptyMap(),
    val rawCounters: List<HudReading> = emptyList(),
    val confirmedCounters: List<HudReading> = emptyList(),
    val geometry: com.bulut.cloudbot.capture.CaptureGeometry? = null,
    val numbers: List<OcrCandidate> = emptyList()
) {
    fun release() { if (!bitmap.isRecycled) bitmap.recycle() }

    companion object {
        internal fun copy(frame: CaptureFrame): DebugSnapshot? {
            val src = frame.bitmap
            return try {
                val scale = minOf(1.0,1440.0/maxOf(src.width,src.height))
                val w = (src.width*scale).toInt().coerceAtLeast(1)
                val h = (src.height*scale).toInt().coerceAtLeast(1)
                val image = if (w == src.width && h == src.height)
                    src.copy(Bitmap.Config.ARGB_8888,false)
                else Bitmap.createScaledBitmap(src,w,h,true)
                image?.let { DebugSnapshot(it,src.width,src.height,geometry=frame.geometry) }
            } catch (_: OutOfMemoryError) { null }
            catch (_: RuntimeException) { null }
        }
    }
}
