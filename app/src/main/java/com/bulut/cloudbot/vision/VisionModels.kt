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
data class VisionResult(val match: VisionMatch?,val elapsedMs: Long,val failure: VisionFailure? = null)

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
