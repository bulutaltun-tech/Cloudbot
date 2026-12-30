package com.bulut.cloudbot.access

/** Pixel coordinates on the default display. No implicit clamping or repeated commands. */
data class GestureSpec(val x: Float, val y: Float, val endX: Float, val endY: Float, val durationMs: Long) {
    fun valid(width: Int, height: Int): Boolean =
        durationMs in 40L..750L && width > 0 && height > 0 &&
            listOf(x,endX).all { it.isFinite() && it >= 0f && it < width } &&
            listOf(y,endY).all { it.isFinite() && it >= 0f && it < height }
    companion object {
        fun tap(x: Float, y: Float) = GestureSpec(x,y,x,y,60)
        fun swipe(x: Float,y: Float,endX: Float,endY: Float,durationMs: Long = 300) =
            GestureSpec(x,y,endX,endY,durationMs)
        fun drag(x: Float,y: Float,endX: Float,endY: Float,durationMs: Long = 650) =
            GestureSpec(x,y,endX,endY,durationMs)
    }
}
