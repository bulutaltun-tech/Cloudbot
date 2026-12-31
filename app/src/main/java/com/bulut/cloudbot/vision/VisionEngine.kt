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
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class SceneTemplate(val label: SceneLabel, val reference: VisualReference,
                         val bitmap: Bitmap, val calibration: ReferenceCalibration?)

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

    /** Diagnostic scene scan, without selecting a single reference or generating gestures. */
    fun submitScene(frame: CaptureFrame, templates: List<SceneTemplate>,
                    callback: (SceneVisionResult) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        val region = Region(0,0,frame.bitmap.width,frame.bitmap.height)
        val geometry = frame.geometry
        if (closed || !geometry.valid() || !region.inside(geometry.imageWidth,geometry.imageHeight) ||
            region.pixels > 4_000_000L || templates.size > SCENE_REFERENCE_LIMIT ||
            templates.any { it.bitmap.isRecycled || it.bitmap.width < 16 || it.bitmap.height < 16 ||
                it.bitmap.width.toLong()*it.bitmap.height > 256_000L }) {
            callback(SceneVisionResult(emptyList(),0,VisionFailure.INVALID_INPUT)); return
        }
        if (!busy.compareAndSet(false,true)) {
            callback(SceneVisionResult(emptyList(),0,VisionFailure.BUSY)); return
        }
        val start = SystemClock.elapsedRealtime()
        try {
            val search = copy(frame.bitmap,region)
            // Do not retain borrowed Bitmaps, including through the executor closure.
            val inputs = templates.map { template ->
                val bitmap = template.bitmap
                val options = MatchOptions(region,.92,.94,
                    sceneScales(template.calibration,region.width,region.height))
                Triple(template.label,template.reference.id,
                    Input(search,copy(bitmap,Region(0,0,bitmap.width,bitmap.height)),options,geometry))
            }
            executor.execute {
                val result = try {
                    if (closed) SceneVisionResult(emptyList(),0,VisionFailure.STALE)
                    else {
                        if (!loaded) {
                            check(OpenCVLoader.initLocal()) { "OpenCV native initialization failed" }
                            loaded = true
                        }
                        Mats().use { mats ->
                            val gray = mats.mat()
                            val hsv = mats.mat()
                            convert(search,gray,hsv)
                            val objects = fieldCandidates(hsv,geometry).toMutableList()
                            for ((label,referenceId,input) in inputs) {
                                if (closed) break
                                for (match in matchCandidates(input,gray,hsv,sceneScan=true)) {
                                    sceneObject(label.kind,label.id,label.name,match.bounds,geometry,
                                        minOf(match.shapeScore,match.hsvScore),ObjectEvidence.LOCAL_REFERENCE,
                                        match.scale,referenceId)?.let { objects.add(it) }
                                }
                            }
                            SceneVisionResult(mergeScene(objects),SystemClock.elapsedRealtime()-start)
                        }
                    }
                } catch (e: OutOfMemoryError) {
                    journal.record(ErrorCode.VISION_FAILED,e)
                    SceneVisionResult(emptyList(),SystemClock.elapsedRealtime()-start,VisionFailure.MEMORY_LIMIT)
                } catch (e: LinkageError) {
                    journal.record(ErrorCode.VISION_FAILED,e)
                    SceneVisionResult(emptyList(),SystemClock.elapsedRealtime()-start,VisionFailure.NATIVE_ERROR)
                } catch (e: Exception) {
                    journal.record(ErrorCode.VISION_FAILED,e)
                    SceneVisionResult(emptyList(),SystemClock.elapsedRealtime()-start,VisionFailure.NATIVE_ERROR)
                }
                main.post {
                    busy.set(false)
                    try { callback(if (closed) SceneVisionResult(emptyList(),result.elapsedMs,VisionFailure.STALE) else result) }
                    catch (e: Exception) { journal.record(ErrorCode.VISION_FAILED,e) }
                }
            }
        } catch (e: OutOfMemoryError) {
            busy.set(false); journal.record(ErrorCode.VISION_FAILED,e)
            callback(SceneVisionResult(emptyList(),0,VisionFailure.MEMORY_LIMIT))
        } catch (e: Exception) {
            busy.set(false); journal.record(ErrorCode.VISION_FAILED,e)
            callback(SceneVisionResult(emptyList(),0,VisionFailure.NATIVE_ERROR))
        }
    }

    /** Scale-normalized soil-shape proposal. Cannot identify a crop or its readiness. */
    private fun fieldCandidates(hsv: Mat,geometry: CaptureGeometry): List<SceneObject> = Mats().use { mats ->
        val factor = minOf(1.0,1440.0/maxOf(hsv.cols(),hsv.rows()))
        val w = (hsv.cols()*factor).roundToInt().coerceAtLeast(1)
        val h = (hsv.rows()*factor).roundToInt().coerceAtLeast(1)
        val small = mats.mat()
        Imgproc.resize(hsv,small,Size(w.toDouble(),h.toDouble()),0.0,0.0,Imgproc.INTER_NEAREST)
        val mask = mats.mat()
        val wheatMask = mats.mat()
        Core.inRange(small,Scalar(5.0,65.0,60.0),Scalar(28.0,255.0,245.0),mask)
        // Bright golden vegetation is another hypothesis, never a crop identity.
        Core.inRange(small,Scalar(18.0,145.0,155.0),Scalar(36.0,255.0,255.0),wheatMask)
        // Remove isolated single-pixel noise before allocating native contour objects.
        val kernel = mats.own(Imgproc.getStructuringElement(Imgproc.MORPH_RECT,Size(3.0,3.0)))
        Imgproc.morphologyEx(mask,mask,Imgproc.MORPH_OPEN,kernel)
        fun proposals(channel: Mat): List<Region> {
        val hierarchy = mats.mat()
        val contours = mutableListOf<MatOfPoint>()
        try {
            val data=ByteArray(w*h)
            channel.get(0,0,data)
            Imgproc.findContours(channel,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            val patches = contours.asSequence().mapNotNull { contour ->
                // The OpenCV 5 Android binding has no boundingRect/contourArea here.
                // Use the contour vertices: bounding box + shoelace polygon area.
                val points = contour.toArray()
                if (points.size < 3) return@mapNotNull null
                val left = points.minOf { it.x }.toInt()
                val top = points.minOf { it.y }.toInt()
                val rightEdge = points.maxOf { it.x }.toInt()
                val bottomEdge = points.maxOf { it.y }.toInt()
                val b = Rect(left,top,rightEdge-left+1,bottomEdge-top+1)
                if (b.width < 10 || b.height < 8 || b.width > w*.20 || b.height > h*.28) return@mapNotNull null
                val ratio = b.width.toDouble()/b.height
                var twiceArea = 0.0
                for (i in points.indices) {
                    val a = points[i]
                    val next = points[(i+1)%points.size]
                    twiceArea += a.x*next.y-next.x*a.y
                }
                val fill = kotlin.math.abs(twiceArea)*.5/(b.width.toDouble()*b.height)
                if (ratio !in .9..2.8 || fill !in .36..0.85) return@mapNotNull null
                Region(b.x,b.y,b.width,b.height)
            }.take(384).toList()
            val split=splitFieldMask(data,w,h,patches)
            val combined=(repeatedFieldPatches(patches)+split).fold(mutableListOf<Region>()) { acc, b ->
                if (acc.none { sameObject(it,b) }) acc.add(b)
                acc
            }
            return combined.mapNotNull { b ->
                val x = (b.x.toDouble()*geometry.imageWidth/w).roundToInt()
                val y = (b.y.toDouble()*geometry.imageHeight/h).roundToInt()
                val right = ((b.x+b.width).toDouble()*geometry.imageWidth/w).roundToInt()
                val bottom = ((b.y+b.height).toDouble()*geometry.imageHeight/h).roundToInt()
                Region(x,y,right-x,bottom-y).takeIf { it.inside(geometry.imageWidth,geometry.imageHeight) }
            }
        } finally { contours.forEach { it.release() } }
        }
        val soil=proposals(mask)
        Imgproc.morphologyEx(wheatMask,wheatMask,Imgproc.MORPH_OPEN,kernel)
        val planted=proposals(wheatMask)
        (soil+planted).mapNotNull { bounds ->
            sceneObject(ObjectKind.FIELD,null,"Tarla adayı",bounds,geometry,.55,ObjectEvidence.FIELD_PATTERN)
        }.let(::mergeScene)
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
                                requireUnique: Boolean = false,sceneScan: Boolean = false): List<VisionMatch> = Mats().use outer@{ mats ->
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
                for (candidate in 0 until (if (requireUnique) 3 else if (sceneScan) 32 else MAX_PEAKS_PER_SCALE)) {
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


