package com.bulut.cloudbot.vision

import kotlin.math.abs
import kotlin.math.roundToInt

enum class HudKind(val title: String) { GOLD("Altın"), DIAMOND("Elmas"), LEVEL("Seviye"), EVENT("Etkinlik") }
data class HudReading(val kind: HudKind,val value: Long,val bounds: Region,val confidence: Double)

/** Observed landscape HUD profile. Numbers only, excluding right-side symbols and badges.
 * Unknown layouts or ambiguous lines must remain unread, not silently become zero. */
internal fun hudRegions(w: Int,h: Int): Map<HudKind,Region> {
    if (w <= 0 || h <= 0 || w.toDouble()/h !in 1.65..2.5) return emptyMap()
    fun rect(l: Double,t: Double,r: Double,b: Double): Region {
        val x=(l*w).roundToInt(); val y=(t*h).roundToInt()
        return Region(x,y,(r*w).roundToInt()-x,(b*h).roundToInt()-y)
    }
    return linkedMapOf(
        HudKind.GOLD to rect(.68,.012,.906,.087),
        HudKind.DIAMOND to rect(.74,.092,.906,.163),
        HudKind.LEVEL to rect(.022,.027,.064,.112),
        HudKind.EVENT to rect(.76,.193,.906,.266))
}

internal data class HudToken(val text: String,val bounds: Region)

/** Combine only same-baseline thousands groups within one ROI; never join two arbitrary numbers. */
internal fun readHud(kind: HudKind,roi: Region,tokens: List<HudToken>): HudReading? {
    if (roi.width <= 0 || roi.height <= 0) return null
    // Reject numeric tokens clipped by the crop rather than confirming a partial value.
    val margin=(roi.height*.025).roundToInt().coerceAtLeast(1)
    fun intersects(b: Region) = b.width > 0 && b.height > 0 &&
        b.x < roi.x+roi.width && b.x+b.width > roi.x &&
        b.y < roi.y+roi.height && b.y+b.height > roi.y
    fun contained(b: Region) = b.x>=roi.x+margin && b.y>=roi.y+margin &&
        b.x+b.width<=roi.x+roi.width-margin && b.y+b.height<=roi.y+roi.height-margin
    if (tokens.any { t -> t.text.any { it in '0'..'9' } && intersects(t.bounds) &&
            !contained(t.bounds) }) return null
    val inRegion=tokens.filter { t ->
        val b=t.bounds
        b.width > 0 && b.height > 0 && contained(b) &&
            b.height >= roi.height*.26 && b.height <= roi.height
    }.sortedBy { it.bounds.x }
    if (inRegion.isEmpty() || inRegion.size > 5) return null
    val last=inRegion.last().bounds
    // Currency digits sit immediately left of their icon.
    if (kind!=HudKind.LEVEL && roi.x+roi.width-(last.x+last.width)>roi.height*1.1) return null
    if (inRegion.zipWithNext().any { (a,b) ->
        abs((a.bounds.y+a.bounds.height/2.0)-(b.bounds.y+b.bounds.height/2.0)) >
            minOf(a.bounds.height,b.bounds.height)*.35 ||
        b.bounds.x-(a.bounds.x+a.bounds.width) !in -2..maxOf(a.bounds.height,b.bounds.height)/2
    }) return null
    val text=inRegion.joinToString(" ") { it.text.trim() }.replace(Regex("[ .,'’\\u00a0\\u202f]+")," ")
    if (!text.matches(Regex("[0-9]{1,12}|[0-9]{1,3}( [0-9]{3}){1,3}"))) return null
    val value=text.replace(" ","").toLongOrNull() ?: return null
    if (kind==HudKind.LEVEL && (value !in 1..9999 || inRegion.size!=1)) return null
    val l=inRegion.minOf { it.bounds.x }; val t=inRegion.minOf { it.bounds.y }
    val r=inRegion.maxOf { it.bounds.x+it.bounds.width }; val b=inRegion.maxOf { it.bounds.y+it.bounds.height }
    return HudReading(kind,value,Region(l,t,r-l,b-t),if (inRegion.size==1) .85 else .80)
}
