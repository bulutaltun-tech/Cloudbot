package com.bulut.cloudbot.vision

/** Each observation must come from a different capture, not a second OCR pass on one image. */
internal class HudConsensus(private val required: Int = 3) {
    private val frames = linkedMapOf<Long,List<HudReading>>()
    fun add(timestamp: Long, readings: List<HudReading>): Boolean {
        if (timestamp < 0 || frames.size >= required || frames.containsKey(timestamp) ||
            (frames.isNotEmpty() && timestamp <= frames.keys.last())) return false
        frames[timestamp] = readings.groupBy { it.kind }.values.mapNotNull { group ->
            group.singleOrNull()?.takeIf { it.value >= 0 && it.confidence.isFinite() && it.confidence in 0.7..1.0 }
        }
        return true
    }
    val count get() = frames.size
    /** Two agreeing frames from a completed three-frame sample; a contradictory value
     * is not confirmed even if it is outvoted. Missing frames are not zero. */
    fun confirmed(): List<HudReading> {
        if (frames.size < required) return emptyList()
        return HudKind.entries.mapNotNull { kind ->
            val observations = frames.values.mapNotNull { frame -> frame.singleOrNull { it.kind == kind } }
            if (observations.size >= 2 && observations.map { it.value }.distinct().size == 1)
                observations.last().copy(confidence = observations.minOf { it.confidence }) else null
        }
    }
}

data class SavedHudReading(val kind: HudKind, val value: Long, val confirmedAt: Long)
