package com.bulut.cloudbot.automation

/** A picker gesture must start at a distinct new, tightly bounded tool. */
internal object PickerGate {
    fun valid(source:AgentBox,crop:AgentBox,sourceDiff:Double):Boolean {
        if(!source.valid() || !crop.valid() || !sourceDiff.isFinite() || sourceDiff<12.0) return false
        if(source.x2-source.x1>180 || source.y2-source.y1>220) return false
        if(kotlin.math.abs(source.x-crop.x)+kotlin.math.abs(source.y-crop.y)<35) return false
        val overlapX=(minOf(source.x2,crop.x2)-maxOf(source.x1,crop.x1)).coerceAtLeast(0)
        val overlapY=(minOf(source.y2,crop.y2)-maxOf(source.y1,crop.y1)).coerceAtLeast(0)
        return overlapX*overlapY==0
    }
}
