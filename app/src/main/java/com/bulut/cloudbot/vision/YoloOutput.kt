package com.bulut.cloudbot.vision

import com.bulut.cloudbot.automation.AgentBox
import kotlin.math.roundToInt

/** Raw Ultralytics detect head: [1, 4+classes, 8400], xywh in 640px input space.
 * Not compatible with segmentation, end-to-end NMS, or raw quantized outputs. */
internal data class YoloHit(val label: String, val score: Float, val box: AgentBox)
internal object YoloOutput {
    const val SIZE = 640
    const val ANCHORS = 8400
    fun decode(rows: Array<FloatArray>, labels: List<String>, width: Int, height: Int): List<YoloHit> {
        require(width > 0 && height > 0 && rows.size == 4 + labels.size && rows.all { it.size == ANCHORS })
        val scale = minOf(SIZE.toDouble()/width, SIZE.toDouble()/height)
        val rw = (width*scale).roundToInt().coerceIn(1,SIZE)
        val rh = (height*scale).roundToInt().coerceIn(1,SIZE)
        val left = (SIZE-rw)/2; val top = (SIZE-rh)/2
        val candidates = ArrayList<YoloHit>()
        val unsafeIndex=labels.indexOf("unsafe_ui")
        var unsafeScore=0f
        for (i in 0 until ANCHORS) {
            var best = -1; var confidence = 0f
            for (c in labels.indices) {
                val p = rows[c+4][i]
                require(p.isFinite() && p in 0f..1f) { "Invalid probability output" }
                if(c==unsafeIndex && p>unsafeScore) unsafeScore=p
                if (p > confidence) { best = c; confidence = p }
            }
            if (best < 0 || confidence < .85f || best==unsafeIndex) continue
            val x=rows[0][i]; val y=rows[1][i]; val w=rows[2][i]; val h=rows[3][i]
            if (!listOf(x,y,w,h).all { it.isFinite() } || w<=0 || h<=0 || w>SIZE || h>SIZE) continue
            val x1=(x-w/2-left)*1000/rw; val x2=(x+w/2-left)*1000/rw
            val y1=(y-h/2-top)*1000/rh; val y2=(y+h/2-top)*1000/rh
            // Never turn padded/partly invisible non-UI detections into tappable objects.
            if(listOf(x1,x2,y1,y2).any { it !in 0f..1000f }) continue
            val box=AgentBox(x1.roundToInt(),y1.roundToInt(),x2.roundToInt(),y2.roundToInt())
            if(box.valid()) candidates.add(YoloHit(labels[best],confidence,box))
        }
        if(unsafeScore>=.35f) return listOf(YoloHit("unsafe_ui",unsafeScore,AgentBox(20,25,980,975)))
        require(candidates.size<=1024) { "Too many detections" }
        val result=ArrayList<YoloHit>()
        for(hit in candidates.sortedByDescending { it.score }) {
            if(result.none { it.label==hit.label && it.box.agrees(hit.box) }) result.add(hit)
        }
        return result
    }
}
