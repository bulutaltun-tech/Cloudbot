package com.bulut.cloudbot.automation

import com.bulut.cloudbot.capture.CaptureGeometry
import com.bulut.cloudbot.access.GestureSpec
import kotlin.math.abs

/** No arbitrary commands; Every action must be a bounded visual plan. */
enum class FarmGoal { HARVEST, PLANT, PRODUCE, FEED, COLLECT, FISH, SELL, ORDER, TOWN, EVENT, STOCK, NAVIGATE, WAIT, BUY }
data class AgentBox(val x1:Int,val y1:Int,val x2:Int,val y2:Int) {
    val x get()=(x1+x2)/2.0
    val y get()=(y1+y2)/2.0
    fun ordered()=x1 in 0..999 && y1 in 0..999 && x2 in 1..1000 && y2 in 1..1000 && x1<x2 && y1<y2
    fun limitReason():String? = when {
        !ordered() -> "ORDER_OR_RANGE"
        x2-x1<6 || y2-y1<6 -> "TOO_SMALL"
        x2-x1>450 || y2-y1>450 -> "TOO_LARGE"
        x !in 20.0..980.0 || y !in 25.0..975.0 -> "EDGE"
        else -> null
    }
    fun valid()=limitReason()==null
    fun physicalSize(g:CaptureGeometry)= (x2-x1)*g.width.toDouble()/1000>=12 && (y2-y1)*g.height.toDouble()/1000>=12
    fun agrees(b:AgentBox):Boolean {
        val ox=(minOf(x2,b.x2)-maxOf(x1,b.x1)).coerceAtLeast(0)
        val oy=(minOf(y2,b.y2)-maxOf(y1,b.y1)).coerceAtLeast(0)
        return abs(x-b.x)<=minOf(28.0,(x2-x1)*.35) && abs(y-b.y)<=minOf(28.0,(y2-y1)*.35) &&
            ox*oy>=minOf((x2-x1)*(y2-y1),(b.x2-b.x1)*(b.y2-b.y1))*.60
    }
    fun screen(g:CaptureGeometry): Pair<Float,Float>? =
        if(!valid() || !physicalSize(g)) null else g.toScreen((x*g.imageWidth/1000.0-.5).toFloat(),(y*g.imageHeight/1000.0-.5).toFloat())
}
data class AgentPlan(val goal:FarmGoal,val gesture:String,val box:AgentBox?,val destination:AgentBox?,
                     val item:String,val evidence:String,val expected:String,val destinationEvidence:String="",val purchase:GoldQuote?=null) {
    fun agrees(other:AgentPlan):Boolean = goal==other.goal && gesture==other.gesture && item==other.item && purchase==other.purchase &&
        (goal!=FarmGoal.NAVIGATE || evidence==other.evidence) && box!=null && other.box!=null && box.agrees(other.box) &&
        (if(destination==null) other.destination==null else other.destination!=null && destination.agrees(other.destination))
    fun harvestTap()=goal==FarmGoal.HARVEST && gesture=="TAP"
    fun targetLimits():Boolean {
        if(Regex("(?i)\\b(buy|purchase|diamond|gem|premium|payment|real.money|spend|cash|delete)\\b").containsMatchIn(listOf(item,evidence,expected,destinationEvidence).joinToString(" "))) return false
        if(goal==FarmGoal.BUY) {
            if(purchase?.valid()!=true || item.isBlank() || gesture!="TAP" || destination!=null ||
                evidence!="coin restock" || expected!="coin balance and stock verified")return false
        } else if(purchase!=null)return false
        val b=box ?: return false
        fun singleTile(q:AgentBox)=q.x2-q.x1<=180 && q.y2-q.y1<=220
        return b.valid() && (when(gesture) {
            "TAP" -> destination==null
            "DRAG" -> destination?.let { it.valid() && abs(b.x-it.x)+abs(b.y-it.y)>=35 }==true
            else -> false
        }) &&
            (!(goal in setOf(FarmGoal.HARVEST,FarmGoal.PLANT) && gesture=="TAP") || singleTile(b)) && (!(goal in setOf(FarmGoal.HARVEST,FarmGoal.PLANT) && gesture=="DRAG") || destination?.let(::singleTile)==true)
    }
    fun spec(g:CaptureGeometry):GestureSpec? {
        if(!targetLimits()) return null
        val a=box?.screen(g) ?: return null
        if(gesture=="TAP") return GestureSpec.tap(a.first,a.second)
        val b=destination?.screen(g) ?: return null
        return GestureSpec.drag(a.first,a.second,b.first,b.second)
    }

}

/** Bounded translation and scale around an independently grounded anchor. */
internal fun relativeBox(source:AgentBox,oldAnchor:AgentBox,newAnchor:AgentBox):AgentBox? {
    if(!source.valid() || !oldAnchor.valid() || !newAnchor.valid())return null
    val sx=(newAnchor.x2-newAnchor.x1).toDouble()/(oldAnchor.x2-oldAnchor.x1)
    val sy=(newAnchor.y2-newAnchor.y1).toDouble()/(oldAnchor.y2-oldAnchor.y1)
    if(sx !in .5..2.0 || sy !in .5..2.0 || kotlin.math.abs(sx/sy-1.0)>.20)return null
    fun x(v:Int)=kotlin.math.round(newAnchor.x+(v-oldAnchor.x)*sx).toInt()
    fun y(v:Int)=kotlin.math.round(newAnchor.y+(v-oldAnchor.y)*sy).toInt()
    return AgentBox(x(source.x1),y(source.y1),x(source.x2),y(source.y2)).takeIf { it.valid() }
}
