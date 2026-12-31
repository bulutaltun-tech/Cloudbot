package com.bulut.cloudbot.vision

import kotlin.math.hypot

/** The model output is evidence only. Invalid/out-of-bounds values never become a coordinate. */
data class QwenBox(val x1: Int,val y1: Int,val x2: Int,val y2: Int) {
    fun center(width: Int,height: Int): Pair<Double,Double> =
        ((x1+x2)*width/2000.0) to ((y1+y2)*height/2000.0)
    fun error(width: Int,height: Int,x: Double,y: Double): Double {
        val (cx,cy)=center(width,height)
        return hypot(cx-x,cy-y)
    }
    companion object {
        private val box=Regex(""""bbox_2d"\s*:\s*\[\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*\]""")
        fun single(text: String): QwenBox? {
            val matches=box.findAll(text).toList()
            if(matches.size!=1) return null
            val (x1,y1,x2,y2)=matches.single().groupValues.drop(1).map { it.toIntOrNull() ?: return null }
            if(x1 !in 0..999 || y1 !in 0..999 || x2 !in 1..1000 || y2 !in 1..1000 || x1>=x2 || y1>=y2) return null
            return QwenBox(x1,y1,x2,y2)
        }
    }
}
