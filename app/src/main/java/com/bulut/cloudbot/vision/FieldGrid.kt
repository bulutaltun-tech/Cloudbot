package com.bulut.cloudbot.vision

import kotlin.math.abs
import kotlin.math.roundToInt

/** Fit a diamond lattice only when isolated, comparably sized plots support its geometry.
 * Each added cell independently needs visible mask coverage; no extrapolation beyond the image. */
internal fun splitFieldMask(mask: ByteArray,w: Int,h: Int,seeds: List<Region>,
                            green: ByteArray? = null, soil: ByteArray? = null): List<Region> {
    if (w<=0 || h<=0 || mask.size.toLong()!=w.toLong()*h ||
        (green != null && green.size != mask.size) || (soil != null && soil.size != mask.size)) return emptyList()
    val valid=seeds.filter { it.inside(w,h) && it.width>=8 && it.height>=6 }.take(384)
    val repeated=repeatedFieldPatches(valid)
    if (repeated.size<3) return emptyList()
    val result=mutableListOf<Region>()
    val attempted=mutableListOf<Region>()
    for (anchor in repeated.take(48)) {
        val group=repeated.filter { it.width.toDouble()/anchor.width in .82..1.22 &&
            it.height.toDouble()/anchor.height in .82..1.22 }
        if (group.size<3) continue
        val tw=group.map { it.width }.sorted()[group.size/2]
        val th=group.map { it.height }.sorted()[group.size/2]
        val cx=anchor.x+anchor.width/2.0; val cy=anchor.y+anchor.height/2.0
        // Isometric tiles share diagonal edges. Require three seed centers to agree with phase.
        fun phase(b: Region): Boolean {
            val dx=(b.x+b.width/2.0-cx)/tw
            val dy=(b.y+b.height/2.0-cy)/th
            return abs(dx+dy-(dx+dy).roundToInt())<.22 &&
                abs(dx-dy-(dx-dy).roundToInt())<.22
        }
        val aligned=group.filter(::phase)
        if (aligned.size<3 || attempted.any { abs(it.width-tw)<=2 && abs(it.height-th)<=2 && phase(it) }) continue
        if (attempted.size>=8) break
        attempted.add(Region((cx-tw/2.0).roundToInt(),(cy-th/2.0).roundToInt(),tw,th))
        val cells=mutableListOf<Region>()
        val xmin=(cx/tw*2).toInt()+2
        val xmax=((w-cx)/tw*2).toInt()+2
        val ymin=(cy/th*2).toInt()+2
        val ymax=((h-cy)/th*2).toInt()+2
        for (j in -ymin..ymax) for (i in -xmin..xmax) {
            if ((i-j)%2!=0) continue
            val b=Region((cx+i*tw/2.0-tw/2.0).roundToInt(),
                (cy+j*th/2.0-th/2.0).roundToInt(),tw,th)
            if (!b.inside(w,h)) continue
            var hit=0; var total=0
            for (y in 0 until th step 2) for (x in 0 until tw step 2) {
                if (abs((x+.5)/tw-.5)+abs((y+.5)/th-.5)>.40) continue
                total++
                if (mask[(b.y+y)*w+b.x+x].toInt() and 255 != 0) hit++
            }
            if ((total>0 && hit.toDouble()/total>=.88) ||
                (green != null && soil != null && plantedCellSupport(soil,green,w,h,b))) cells.add(b)
        }
        // Do not select a phase that fills many incidental similarly colored regions.
        // Grow only from observed seeds, through edge-adjacent supported cells.
        val connected=mutableListOf<Region>()
        val queue=java.util.ArrayDeque<Region>()
        cells.filter { cell -> aligned.any { sameObject(cell,it) } }.forEach { queue.add(it) }
        val pending=cells.toMutableSet()
        while (queue.isNotEmpty() && connected.size<384) {
            val a=queue.removeFirst()
            if (!pending.remove(a)) continue
            connected.add(a)
            pending.filter { b -> abs(abs(b.x-a.x)-tw/2.0)<=2 &&
                abs(abs(b.y-a.y)-th/2.0)<=2 }.forEach { queue.add(it) }
        }
        if (connected.size>result.size) {
            result.clear(); result.addAll(connected)
        }
    }
    return result
}

/** Conservative per-cell color evidence; not a crop identity or proof of harvest readiness.
 * Grass alone must never create a field or a planted-state result. */
internal fun fieldState(soil: Double, green: Double, gold: Double): FieldState {
    if (listOf(soil,green,gold).any { !it.isFinite() || it !in 0.0..1.0 }) return FieldState.UNKNOWN
    return when {
        soil >= .65 && green <= .16 && gold <= .18 -> FieldState.EMPTY
        gold >= .58 && green <= .26 -> FieldState.RIPE
        green >= .28 && soil >= .22 && gold < .30 -> FieldState.PLANTED
        else -> FieldState.UNKNOWN
    }
}

/** A full diamond should have interior support, not just a brown rectangular contour.
 * The input is a binary mask in frame pixels. */
internal fun diamondCoverage(mask: ByteArray,w: Int,h: Int,r: Region): Double {
    if (!r.inside(w,h) || mask.size.toLong()!=w.toLong()*h) return 0.0
    var hit=0; var total=0
    for (y in 0 until r.height step 2) for (x in 0 until r.width step 2) {
        if (abs((x+.5)/r.width-.5)+abs((y+.5)/r.height-.5) > .42) continue
        total++
        if (mask[(r.y+y)*w+r.x+x].toInt() and 255 != 0) hit++
    }
    return if (total == 0) 0.0 else hit.toDouble()/total
}

/** Mixed vegetation requires both a soil rim and vegetation within an already
 * seed-supported lattice. Green surroundings cannot independently extend a grid. */
internal fun plantedCellSupport(soil: ByteArray,green: ByteArray,w: Int,h: Int,r: Region): Boolean {
    if (!r.inside(w,h) || soil.size.toLong()!=w.toLong()*h || green.size!=soil.size) return false
    var rim=0; var soilRim=0; var inner=0; var greenInner=0
    for (y in 0 until r.height step 2) for (x in 0 until r.width step 2) {
        val d=abs((x+.5)/r.width-.5)+abs((y+.5)/r.height-.5)
        if (d>.48) continue
        val i=(r.y+y)*w+r.x+x
        if (d>=.28) {
            rim++
            if (soil[i].toInt() and 255 != 0) soilRim++
        } else {
            inner++
            if (green[i].toInt() and 255 != 0) greenInner++
        }
    }
    return rim>0 && inner>0 && soilRim.toDouble()/rim>=.48 &&
        greenInner.toDouble()/inner>=.65 && diamondCoverage(soil,w,h,r)>=.22 &&
        diamondCoverage(green,w,h,r)>=.28
}
