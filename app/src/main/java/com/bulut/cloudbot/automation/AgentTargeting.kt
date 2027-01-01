package com.bulut.cloudbot.automation

import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

internal data class CatalogAlias(val id:String,val names:List<String>)
internal class AgentCatalogAliases(entries:List<CatalogAlias>) {
    private fun key(s:String)=Normalizer.normalize(s.trim(),Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(Regex("[_\\-\\s]+")," ")
    private val ids=entries.map { it.id }.toSet()
    private val names=entries.flatMap { e -> (e.names+e.id).map { key(it) to e.id } }.groupBy({ it.first },{ it.second }).mapValues { it.value.distinct() }
    fun resolve(value:String):String? = if(value.isBlank()) "" else if(value in ids) value else names[key(value)]?.singleOrNull()
}
enum class AgentRegion(val column:Int,val row:Int) {
    TOP_LEFT(0,0), TOP_CENTER(1,0), TOP_RIGHT(2,0), MID_LEFT(0,1), MID_CENTER(1,1), MID_RIGHT(2,1), BOTTOM_LEFT(0,2), BOTTOM_CENTER(1,2), BOTTOM_RIGHT(2,2);
    fun window():TargetWindow { val l=column*300;val t=row*300;return TargetWindow(l,t,l+400,t+400) }
}
data class TargetWindow(val left:Int,val top:Int,val right:Int,val bottom:Int) {
    init { require(left in 0..999 && top in 0..999 && right in 1..1000 && bottom in 1..1000 && right-left in 1..500 && bottom-top in 1..500) }
    fun pixels(width:Int,height:Int):CropTransform {
        val l=left.toLong().times(width).div(1000).toInt();val t=top.toLong().times(height).div(1000).toInt()
        val r=((right.toLong()*width+999)/1000).toInt().coerceAtMost(width)
        val b=((bottom.toLong()*height+999)/1000).toInt().coerceAtMost(height)
        return CropTransform(l,t,r-l,b-t,width,height)
    }
    companion object {
        fun around(box:AgentBox):TargetWindow? {
            if(!box.ordered() || box.x2-box.x1>450 || box.y2-box.y1>450) return null
            val w=((box.x2-box.x1)*2.6).roundToInt().coerceIn(220,460)
            val h=((box.y2-box.y1)*3.1).roundToInt().coerceIn(250,480)
            val l=(box.x-w/2).roundToInt().coerceIn(0,1000-w);val t=(box.y-h/2).roundToInt().coerceIn(0,1000-h)
            return TargetWindow(l,t,l+w,t+h)
        }
    }
}
data class CropTransform(val left:Int,val top:Int,val width:Int,val height:Int,val fullWidth:Int,val fullHeight:Int) {
    fun map(box:AgentBox):AgentBox? {
        if(!box.ordered() || box.x2-box.x1>650 || box.y2-box.y1>650 || box.x<20 || box.x>980 || box.y<25 || box.y>975 ||
            width<=0 || height<=0 || fullWidth<=0 || fullHeight<=0) return null
        fun x(n:Int)=((left+n*width/1000.0)*1000/fullWidth).roundToInt()
        fun y(n:Int)=((top+n*height/1000.0)*1000/fullHeight).roundToInt()
        return AgentBox(x(box.x1),y(box.y1),x(box.x2),y(box.y2)).takeIf { it.valid() }
    }
}
internal object WheatCue {
    fun golden(rgb:Int):Boolean {
        val r=rgb ushr 16 and 255;val g=rgb ushr 8 and 255;val b=rgb and 255
        return r>=125 && g>=85 && r>=g*.95 && g>b*1.45 && r-b>=55 && g-b>=30
    }
    fun supports(samples:IntArray):Boolean = samples.isNotEmpty() && samples.count(::golden)*100>=samples.size*55
}
