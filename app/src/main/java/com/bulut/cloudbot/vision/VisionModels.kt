package com.bulut.cloudbot.vision

/** All regions are expressed in captured-image pixels. */
data class Region(val x: Int,val y: Int,val width: Int,val height: Int) {
    fun inside(w: Int,h: Int): Boolean = x >= 0 && y >= 0 && width > 0 && height > 0 &&
        x.toLong()+width <= w && y.toLong()+height <= h
    val pixels get() = width.toLong()*height
}

data class MatchOptions(
    val region: Region,
    val shapeThreshold: Double = .85,
    val colorThreshold: Double = .88,
    val scales: List<Double> = listOf(.85,1.0,1.15)
) {
    fun valid(w: Int,h: Int): Boolean =
        region.inside(w,h) && region.pixels <= 4_000_000L &&
            shapeThreshold.isFinite() && shapeThreshold in .5..1.0 &&
            colorThreshold.isFinite() && colorThreshold in .5..1.0 &&
            scales.size in 1..5 && scales.all { it.isFinite() && it in .5..2.0 }
}

data class VisionMatch(val bounds: Region,val shapeScore: Double,val hsvScore: Double,
                       val scale: Double,val screenX: Float,val screenY: Float)
enum class VisionFailure { UNAVAILABLE, INVALID_INPUT, BUSY, NATIVE_ERROR, MEMORY_LIMIT, STALE, CAPTURE_FAILED }
data class VisionResult(val match: VisionMatch?,val elapsedMs: Long,val failure: VisionFailure? = null,
                        val candidates: List<VisionMatch> = listOfNotNull(match))

internal const val MAX_PEAKS_PER_SCALE = 8

/** IoU and center containment merge scale variants of the same object, not adjacent objects. */
internal fun sameObject(a: Region,b: Region): Boolean {
    if (a.width <= 0 || a.height <= 0 || b.width <= 0 || b.height <= 0) return false
    val overlapW = (minOf(a.x.toLong()+a.width,b.x.toLong()+b.width)-maxOf(a.x,b.x)).coerceAtLeast(0)
    val overlapH = (minOf(a.y.toLong()+a.height,b.y.toLong()+b.height)-maxOf(a.y,b.y)).coerceAtLeast(0)
    val overlap = overlapW.toDouble()*overlapH
    if (overlap <= 0) return false
    val iou = overlap/(a.pixels+b.pixels-overlap)
    val dx = kotlin.math.abs(a.x+a.width/2.0-b.x-b.width/2.0)
    val dy = kotlin.math.abs(a.y+a.height/2.0-b.y-b.height/2.0)
    return iou >= .40 || (overlap/minOf(a.pixels,b.pixels) >= .8 &&
        dx <= minOf(a.width,b.width)*.25 && dy <= minOf(a.height,b.height)*.25)
}

internal fun suppressDuplicates(matches: List<VisionMatch>): List<VisionMatch> {
    val kept = mutableListOf<VisionMatch>()
    matches.sortedWith(compareByDescending<VisionMatch> { minOf(it.shapeScore,it.hsvScore) }
        .thenBy { it.bounds.y }.thenBy { it.bounds.x }.thenBy { it.scale }).forEach { candidate ->
        if (kept.none { sameObject(it.bounds,candidate.bounds) }) kept.add(candidate)
    }
    return kept.toList()
}

internal fun overlappingIdentities(matches: List<VisionMatch>): Boolean =
    matches.indices.any { i -> (i+1 until matches.size).any { j ->
        sameObject(matches[i].bounds,matches[j].bounds)
    } }


/** Circular hue distance; low saturation means hue is less meaningful. */
internal fun hsvSimilarity(a: ByteArray,b: ByteArray): Double {
    require(a.size == b.size && a.isNotEmpty() && a.size % 3 == 0)
    var total = 0.0
    for (i in a.indices step 3) {
        val ha = a[i].toInt() and 255
        val hb = b[i].toInt() and 255
        val sa = a[i+1].toInt() and 255
        val sb = b[i+1].toInt() and 255
        val va = a[i+2].toInt() and 255
        val vb = b[i+2].toInt() and 255
        val delta = kotlin.math.abs(ha-hb).coerceAtMost(180)
        val hue = minOf(delta,180-delta)/90.0
        val saturation = kotlin.math.abs(sa-sb)/255.0
        val value = kotlin.math.abs(va-vb)/255.0
        total += .45*hue*minOf(sa,sb)/255.0 + .25*saturation + .30*value
    }
    return (1.0-total/(a.size/3)).coerceIn(0.0,1.0)
}

/** Source screenshot dimensions are a relative-size hint, not proof of camera zoom. */
data class ReferenceCalibration(val width: Int,val height: Int) {
    fun valid(): Boolean = width in 16..8192 && height in 16..8192 && width.toLong()*height <= 16_000_000
    fun scales(targetWidth: Int,targetHeight: Int): List<Double> {
        val defaults = listOf(.85,1.0,1.15)
        if (!valid() || targetWidth <= 0 || targetHeight <= 0) return defaults
        val x = targetWidth.toDouble()/width
        val y = targetHeight.toDouble()/height
        if (kotlin.math.abs(x/y-1.0) > .03 || x !in .5..2.0 || y !in .5..2.0) return defaults
        val base = (x+y)/2
        return listOf(base*.85,base,base*1.15).map { it.coerceIn(.5,2.0) }.distinct()
    }
}

internal fun validReferenceCrop(r: Region,w: Int,h: Int): Boolean =
    r.inside(w,h) && r.width in 16..1024 && r.height in 16..1024 && r.pixels <= 256_000

/** OCR values are candidates only. Reject alphabetic, arbitrary and oversized text. */
internal fun numericOcrValue(raw: String): String? {
    val value = raw.trim()
    if (value.length !in 1..18) return null
    return value.takeIf {
        it.matches(Regex("[0-9]+(?:[.,:/][0-9]+){0,3}"))
    }
}
