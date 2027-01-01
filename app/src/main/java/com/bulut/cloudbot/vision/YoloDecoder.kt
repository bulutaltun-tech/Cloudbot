package com.bulut.cloudbot.vision

import kotlin.math.*

/** YOLO11 detect output is [1,4+classes,anchors], no objectness channel. */
internal data class YoloDetection(val classId:Int,val score:Float,val bounds:Region)
internal data class YoloLetterbox(val width:Int,val height:Int,val size:Int=640) {
    val scale=min(size.toDouble()/width,size.toDouble()/height)
    val scaledWidth=(width*scale).roundToInt().coerceIn(1,size)
    val scaledHeight=(height*scale).roundToInt().coerceIn(1,size)
    val left=(size-scaledWidth)/2
    val top=(size-scaledHeight)/2
    fun box(cx:Float,cy:Float,w:Float,h:Float):Region? {
        if (!listOf(cx,cy,w,h).all { it.isFinite() } || w<=0 || h<=0) return null
        val x1=floor((cx-w/2-left)*width/scaledWidth).toInt().coerceIn(0,width)
        val y1=floor((cy-h/2-top)*height/scaledHeight).toInt().coerceIn(0,height)
        val x2=ceil((cx+w/2-left)*width/scaledWidth).toInt().coerceIn(0,width)
        val y2=ceil((cy+h/2-top)*height/scaledHeight).toInt().coerceIn(0,height)
        return Region(x1,y1,x2-x1,y2-y1).takeIf { it.inside(width,height) && it.width>=3 && it.height>=3 }
    }
}
internal object YoloDecoder {
    fun decode(rows:Array<FloatArray>,transform:YoloLetterbox,classes:Int=717,threshold:Float=.55f):List<YoloDetection> {
        require(rows.size==4+classes && rows.all { it.size==rows[0].size } && rows[0].size in 1..8400)
        val candidates=ArrayList<YoloDetection>()
        for(i in rows[0].indices) {
            var score=threshold;var id=-1
            for(c in 0 until classes) {
                val s=rows[c+4][i]
                if(s.isFinite() && s<=1f && s>=score) { score=s;id=c }
            }
            if(id<0) continue
            val box=transform.box(rows[0][i],rows[1][i],rows[2][i],rows[3][i]) ?: continue
            candidates.add(YoloDetection(id,score,box))
        }
        val kept=mutableListOf<YoloDetection>()
        for(d in candidates.sortedByDescending { it.score }.take(1000)) {
            if(kept.none { it.classId==d.classId && sameObject(it.bounds,d.bounds) }) kept.add(d)
            if(kept.size>=200) break
        }
        return kept
    }
}
