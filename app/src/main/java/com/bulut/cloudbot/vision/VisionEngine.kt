package com.bulut.cloudbot.vision

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.bulut.cloudbot.capture.CaptureFrame
import com.bulut.cloudbot.capture.CaptureGeometry
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorJournal
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Single bounded worker. Screen conversion is shared per batch; native Mats never cross jobs. */
class VisionEngine(private val journal: ErrorJournal) : Closeable {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)
    @Volatile private var closed = false
    private var loaded = false

    private data class Pixels(val w: Int,val h: Int,val data: IntArray)
    private data class Input(val search: Pixels,val template: Pixels,val options: MatchOptions,
                             val geometry: CaptureGeometry)
    private class Mats : Closeable {
        private val owned = mutableListOf<Mat>()
        fun <T: Mat> own(mat: T): T { owned.add(mat); return mat }
        fun mat() = own(Mat())
        override fun close() { owned.asReversed().forEach { it.release() } }
    }

    /** Frame is borrowed: copy bounded pixels synchronously, never retain its Bitmap. */
    fun submit(frame: CaptureFrame, template: Bitmap, options: MatchOptions,
               callback: (VisionResult) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (!options.valid(frame.bitmap.width,frame.bitmap.height) ||
            !frame.geometry.valid() || template.isRecycled || template.width < 4 || template.height < 4 ||
            template.width.toLong()*template.height > 256_000L) {
            callback(VisionResult(null,0,VisionFailure.INVALID_INPUT)); return
        }
        enqueue(callback) {
            Input(copy(frame.bitmap,options.region),
                copy(template,Region(0,0,template.width,template.height)),
                options.copy(scales=options.scales.toList()),frame.geometry)
        }
    }

    /** Batch of at most four small local references against one borrowed frame.
     * Same pixel snapshot and one bounded worker; no persistent images.
     */
    fun submitBatch(frame: CaptureFrame, templates: Map<String,Bitmap>,
                    callback: (Map<String,VisionMatch?>?) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        val region = Region(0,0,frame.bitmap.width,frame.bitmap.height)
        // Keep the established action scale and strict thresholds; multi-scale is diagnostic only.
        val options = MatchOptions(region,.94,.95,listOf(1.0))
        if (closed || !frame.geometry.valid() || templates.size !in 1..4 || !options.valid(frame.bitmap.width,frame.bitmap.height) ||
            templates.values.any { it.isRecycled || it.width < 16 || it.height < 16 ||
                it.width.toLong()*it.height > 256_000L || it.width > region.width || it.height > region.height }) {
            callback(null); return
        }
        if (!busy.compareAndSet(false,true)) { callback(null); return }
        try {
            val search = copy(frame.bitmap,region)
            val geometry = frame.geometry
            val inputs = templates.mapValues { (_, bitmap) ->
                Input(search,copy(bitmap,Region(0,0,bitmap.width,bitmap.height)),options,geometry)
            }
            // Do not retain the borrowed frame or its bitmap.
            executor.execute {
                val matches = try {
                    if (closed) null else {
                        if (!loaded) {
                            check(OpenCVLoader.initLocal()) { "OpenCV native initialization failed" }
                            loaded = true
                        }
                        Mats().use { mats ->
                            val gray = mats.mat()
                            val hsv = mats.mat()
                            convert(search,gray,hsv)
                            val result = inputs.mapValues { (_, input) ->
                                val candidates = matchCandidates(input,gray,hsv,requireUnique = true)
                                require(candidates.size <= 1) { "Ambiguous reference match" }
                                candidates.firstOrNull()
                            }
                            require(!overlappingIdentities(result.values.filterNotNull())) {
                                "Conflicting reference identities"
                            }
                            result
                        }
                    }
                } catch (e: OutOfMemoryError) {
                    journal.record(ErrorCode.VISION_FAILED,e); null
                } catch (e: LinkageError) {
                    journal.record(ErrorCode.VISION_FAILED,e); null
                } catch (e: Exception) {
                    journal.record(ErrorCode.VISION_FAILED,e); null
                }
                main.post {
                    busy.set(false)
                    try { callback(if (closed) null else matches) }
                    catch (e: Exception) { journal.record(ErrorCode.VISION_FAILED,e) }
                }
            }
        } catch (e: OutOfMemoryError) {
            busy.set(false); journal.record(ErrorCode.VISION_FAILED,e); callback(null)
        } catch (e: Exception) {
            busy.set(false); journal.record(ErrorCode.VISION_FAILED,e); callback(null)
        }
    }

    /** Diagnostic only: match a small sample taken from the same frame, not object recognition. */
    fun probe(frame: CaptureFrame, callback: (VisionResult) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        val w = minOf(frame.bitmap.width,192)
        val h = minOf(frame.bitmap.height,192)
        if (w < 48 || h < 48) { callback(VisionResult(null,0,VisionFailure.INVALID_INPUT)); return }
        val x = (frame.bitmap.width-w)/2
        val y = (frame.bitmap.height-h)/2
        val region = Region(x,y,w,h)
        val sample = Region(x+w/2-24,y+h/2-24,48,48)
        enqueue(callback) {
            Input(copy(frame.bitmap,region),copy(frame.bitmap,sample),
                MatchOptions(region,scales=listOf(1.0)),frame.geometry)
        }
    }

    private fun copy(bitmap: Bitmap,r: Region): Pixels {
        val pixels = IntArray(r.width*r.height)
        bitmap.getPixels(pixels,0,r.width,r.x,r.y,r.width,r.height)
        return Pixels(r.width,r.height,pixels)
    }
    private fun enqueue(callback: (VisionResult) -> Unit, prepare: () -> Input) {
        if (closed) { callback(VisionResult(null,0,VisionFailure.UNAVAILABLE)); return }
        if (!busy.compareAndSet(false,true)) { callback(VisionResult(null,0,VisionFailure.BUSY)); return }
        val start = SystemClock.elapsedRealtime()
        try {
            val input = prepare()
            executor.execute {
                val result = try {
                    if (closed) VisionResult(null,SystemClock.elapsedRealtime()-start,VisionFailure.STALE)
                    else {
                        if (!loaded) {
                            check(OpenCVLoader.initLocal()) { "OpenCV native initialization failed" }
                            loaded = true
                        }
                        Mats().use { mats ->
                            val gray = mats.mat()
                            val hsv = mats.mat()
                            convert(input.search,gray,hsv)
                            val candidates = matchCandidates(input,gray,hsv)
                            VisionResult(candidates.firstOrNull(),SystemClock.elapsedRealtime()-start,
                                candidates = candidates)
                        }
                    }
                } catch (e: OutOfMemoryError) {
                    journal.record(ErrorCode.VISION_FAILED,e)
                    VisionResult(null,SystemClock.elapsedRealtime()-start,VisionFailure.MEMORY_LIMIT)
                } catch (e: LinkageError) {
                    journal.record(ErrorCode.VISION_FAILED,e)
                    VisionResult(null,SystemClock.elapsedRealtime()-start,VisionFailure.NATIVE_ERROR)
                } catch (e: Exception) {
                    journal.record(ErrorCode.VISION_FAILED,e)
                    VisionResult(null,SystemClock.elapsedRealtime()-start,VisionFailure.NATIVE_ERROR)
                }
                main.post {
                    busy.set(false)
                    try { callback(if (closed) VisionResult(null,result.elapsedMs,VisionFailure.STALE) else result) }
                    catch (e: Exception) { journal.record(ErrorCode.VISION_FAILED,e) }
                }
            }
        } catch (e: OutOfMemoryError) {
            busy.set(false); journal.record(ErrorCode.VISION_FAILED,e)
            callback(VisionResult(null,SystemClock.elapsedRealtime()-start,VisionFailure.MEMORY_LIMIT))
        } catch (e: Exception) {
            busy.set(false); journal.record(ErrorCode.VISION_FAILED,e)
            callback(VisionResult(null,SystemClock.elapsedRealtime()-start,VisionFailure.NATIVE_ERROR))
        }
    }

    private fun convert(pixels: Pixels,gray: Mat,hsv: Mat) {
        Mats().use { tmp ->
            val rgba = tmp.mat()
            val rgb = tmp.mat()
            val bitmap = Bitmap.createBitmap(pixels.data,pixels.w,pixels.h,Bitmap.Config.ARGB_8888)
            try { Utils.bitmapToMat(bitmap,rgba) } finally { bitmap.recycle() }
            Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
            Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
        }
    }

    private fun textured(gray: Mat): Boolean = Mats().use { tmp ->
        val mean = tmp.own(MatOfDouble())
        val deviation = tmp.own(MatOfDouble())
        Core.meanStdDev(gray,mean,deviation)
        (deviation.toArray().firstOrNull() ?: 0.0) >= 2.0
    }

    private fun matchCandidates(input: Input, screenGray: Mat, screenHsv: Mat,
                                requireUnique: Boolean = false): List<VisionMatch> = Mats().use outer@{ mats ->
        val templateGray = mats.mat()
        val templateHsv = mats.mat()
        convert(input.template,templateGray,templateHsv)
        if (!textured(templateGray)) {
            if (requireUnique) error("Unusable reference texture")
            return@outer emptyList()
        }
        val found = mutableListOf<VisionMatch>()
        var usableScales = 0
        for (scale in input.options.scales.distinct()) {
            if (closed) break
            val w = (input.template.w*scale).roundToInt()
            val h = (input.template.h*scale).roundToInt()
            if (w < 4 || h < 4 || w > screenGray.cols() || h > screenGray.rows() ||
                w.toLong()*h > 512_000L) continue
            Mats().use scaleLevel@{ level ->
                val scaledGray = level.mat()
                val scaledHsv = level.mat()
                Imgproc.resize(templateGray,scaledGray,Size(w.toDouble(),h.toDouble()),0.0,0.0,Imgproc.INTER_LINEAR)
                // Resize RGB-derived HSV using nearest-neighbor to avoid hue interpolation across wrap.
                Imgproc.resize(templateHsv,scaledHsv,Size(w.toDouble(),h.toDouble()),0.0,0.0,Imgproc.INTER_NEAREST)
                if (!textured(scaledGray)) return@scaleLevel
                usableScales++
                val scores = level.mat()
                Imgproc.matchTemplate(screenGray,scaledGray,scores,Imgproc.TM_CCOEFF_NORMED)
                val templateBytes = ByteArray(w*h*3)
                scaledHsv.get(0,0,templateBytes)
                // Inspect separated peaks; diagnostics allow more candidates than action scans.
                for (candidate in 0 until (if (requireUnique) 3 else MAX_PEAKS_PER_SCALE)) {
                    if (closed) break
                    val peak = Core.minMaxLoc(scores)
                    if (!peak.maxVal.isFinite() || peak.maxVal < input.options.shapeThreshold) break
                    val x = peak.maxLoc.x.toInt()
                    val y = peak.maxLoc.y.toInt()
                    val candidateBytes = ByteArray(w*h*3)
                    val crop = screenHsv.submat(Rect(x,y,w,h))
                    try {
                        // A submat may be non-contiguous; read row-wise.
                        val row = ByteArray(w*3)
                        for (r in 0 until h) {
                            crop.get(r,0,row)
                            row.copyInto(candidateBytes,r*w*3)
                        }
                    } finally { crop.release() }
                    val color = hsvSimilarity(templateBytes,candidateBytes)
                    val shape = peak.maxVal.coerceIn(0.0,1.0)
                    if (color >= input.options.colorThreshold) {
                        val r = Region(input.options.region.x+x,input.options.region.y+y,w,h)
                        val point = input.geometry.toScreen(r.x+(w-1)/2f,r.y+(h-1)/2f)
                        if (point != null) {
                            found.add(VisionMatch(r,shape,color,scale,point.first,point.second))
                        }
                    }
                    val left = maxOf(0,x-w/2)
                    val top = maxOf(0,y-h/2)
                    val right = minOf(scores.cols(),x+w/2+1)
                    val bottom = minOf(scores.rows(),y+h/2+1)
                    val suppressed = scores.submat(Rect(left,top,right-left,bottom-top))
                    try { suppressed.setTo(Scalar(-1.0)) } finally { suppressed.release() }
                }
                // A remaining shape peak may be an unexamined candidate. Do not let a
                // truncated action scan masquerade as a confirmed absence/unique match.
                if (requireUnique && Core.minMaxLoc(scores).maxVal >= input.options.shapeThreshold)
                    error("Unexamined competing peaks")
            }
        }
        if (requireUnique && usableScales == 0) error("Reference cannot be evaluated")
        suppressDuplicates(found)
    }

    override fun close() {
        closed = true
        executor.shutdown()
    }
}
