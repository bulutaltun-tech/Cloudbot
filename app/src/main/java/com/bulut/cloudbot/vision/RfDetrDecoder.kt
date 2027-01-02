package com.bulut.cloudbot.vision

import kotlin.math.*

internal data class RfDetection(val classId:Int,val score:Float,val bounds:Region)

/** RF-DETR export returns normalized center boxes and unactivated per-query class logits. */
internal object RfDetrDecoder {
    const val CLASSES=712
    const val QUERIES=300
    const val SIZE=384
    fun decode(boxes:Array<FloatArray>,logits:Array<FloatArray>,width:Int,height:Int,threshold:Float=.55f):List<RfDetection> {
        require(width>0 && height>0 && threshold in 0f..1f)
        require(boxes.size==QUERIES && logits.size==QUERIES && boxes.all { it.size==4 } && logits.all { it.size==CLASSES+1 })
        val candidates=ArrayList<RfDetection>()
        for(i in boxes.indices) {
            val (cx,cy,w,h)=boxes[i]
            if(!boxes[i].all { it.isFinite() } || w<=0 || h<=0)continue
            val x1=floor((cx-w/2)*width).toInt().coerceIn(0,width)
            val y1=floor((cy-h/2)*height).toInt().coerceIn(0,height)
            val x2=ceil((cx+w/2)*width).toInt().coerceIn(0,width)
            val y2=ceil((cy+h/2)*height).toInt().coerceIn(0,height)
            val bounds=Region(x1,y1,x2-x1,y2-y1)
            if(!bounds.inside(width,height) || bounds.width<3 || bounds.height<3)continue
            // This checkpoint was trained with raw COCO IDs 1..712. Channel 0 is
            // an unannotated grouping entry; channel 712 IS the last real class.
            // Metadata and external Roboflow class IDs are dense 0..711.
            for(c in 1..CLASSES) {
                val l=logits[i][c]
                if(!l.isFinite())continue
                val score=(1.0/(1.0+exp(-l.toDouble()))).toFloat()
                if(score>=threshold)candidates.add(RfDetection(c-1,score,bounds))
            }
        }
        return candidates.sortedByDescending { it.score }.take(QUERIES)
    }
}
