package com.bulut.cloudbot.capture

import kotlin.math.abs

/** Immutable mapping from captured image pixels to physical display pixels. */
data class CaptureGeometry(
    val left: Int, val top: Int, val width: Int, val height: Int,
    val imageWidth: Int, val imageHeight: Int
) {
    fun valid(): Boolean {
        if (left < 0 || top < 0 || width <= 0 || height <= 0 || imageWidth <= 0 || imageHeight <= 0) return false
        val windowRatio = width.toDouble() / height
        val imageRatio = imageWidth.toDouble() / imageHeight
        return abs(imageRatio / windowRatio - 1.0) <= .01
    }
    /** Returns pixel center coordinates; rejects positions outside the image. */
    fun toScreen(x: Float, y: Float): Pair<Float,Float>? {
        if (!valid() || !x.isFinite() || !y.isFinite() ||
            x < 0f || y < 0f || x >= imageWidth || y >= imageHeight) return null
        return (left + (x.toDouble() + .5) * width / imageWidth).coerceAtMost(left + width - .5).toFloat() to
            (top + (y.toDouble() + .5) * height / imageHeight).coerceAtMost(top + height - .5).toFloat()
    }
}
