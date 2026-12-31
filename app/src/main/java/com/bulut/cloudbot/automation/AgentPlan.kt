package com.bulut.cloudbot.automation

import com.bulut.cloudbot.capture.CaptureGeometry
import com.bulut.cloudbot.access.GestureSpec
import org.json.JSONObject
import kotlin.math.abs

/** No arbitrary commands; Qwen must produce a bounded visual plan. */
enum class FarmGoal { HARVEST, PLANT, PRODUCE, FEED, COLLECT, FISH, SELL, ORDER, TOWN, EVENT, STOCK, NAVIGATE, WAIT }
data class AgentBox(val x1:Int,val y1:Int,val x2:Int,val y2:Int) {
    val x get()=(x1+x2)/2.0
    val y get()=(y1+y2)/2.0
    fun valid()=x1 in 0..999 && y1 in 0..999 && x2 in 1..1000 && y2 in 1..1000 &&
        x2-x1 in 12..450 && y2-y1 in 12..450 && x in 20.0..980.0 && y in 25.0..975.0
    fun agrees(b:AgentBox):Boolean {
        val ox=(minOf(x2,b.x2)-maxOf(x1,b.x1)).coerceAtLeast(0)
        val oy=(minOf(y2,b.y2)-maxOf(y1,b.y1)).coerceAtLeast(0)
        return abs(x-b.x)<=minOf(28.0,(x2-x1)*.35) && abs(y-b.y)<=minOf(28.0,(y2-y1)*.35) &&
            ox*oy>=minOf((x2-x1)*(y2-y1),(b.x2-b.x1)*(b.y2-b.y1))*.60
    }
    fun screen(g:CaptureGeometry): Pair<Float,Float>? =
        if(!valid()) null else g.toScreen((x*g.imageWidth/1000.0-.5).toFloat(),(y*g.imageHeight/1000.0-.5).toFloat())
}
data class AgentPlan(val goal:FarmGoal,val gesture:String,val box:AgentBox?,val destination:AgentBox?,
                     val item:String,val evidence:String,val expected:String) {
    fun agrees(other:AgentPlan):Boolean = goal==other.goal && gesture==other.gesture && item==other.item &&
        box!=null && other.box!=null && box.agrees(other.box) &&
        (if(destination==null) other.destination==null else other.destination!=null && destination.agrees(other.destination))
    fun spec(g:CaptureGeometry):GestureSpec? {
        val a=box?.screen(g) ?: return null
        if(gesture=="TAP") return GestureSpec.tap(a.first,a.second)
        val b=destination?.screen(g) ?: return null
        return GestureSpec.drag(a.first,a.second,b.first,b.second)
    }
    companion object {
        fun obj(text:String):JSONObject? { return runCatching {
            val clean=text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            if(!clean.startsWith("{") || !clean.endsWith("}")) return null
            JSONObject(clean)
        }.getOrNull() }
        fun parse(text:String):AgentPlan? { return runCatching {
            val j=obj(text) ?: return null
            val goal=FarmGoal.valueOf(j.getString("goal"))
            if(goal==FarmGoal.WAIT) return AgentPlan(goal,"WAIT",null,null,"","","")
            if(j.opt("safe")!=true) return null
            val gesture=j.getString("gesture")
            if(gesture !in listOf("TAP","DRAG")) return null
            fun read(name:String):AgentBox? {
                val a=j.optJSONArray(name) ?: return null
                if(a.length()!=4) return null
                val n=(0..3).map { a.get(it).toString().toIntOrNull() ?: return null }
                return AgentBox(n[0],n[1],n[2],n[3]).takeIf { it.valid() }
            }
            val box=read("box") ?: return null
            val dst=if(gesture=="DRAG") read("destination") ?: return null else null
            if(dst!=null && abs(box.x-dst.x)+abs(box.y-dst.y)<35) return null
            val item=j.optString("item")
            if(item.isNotEmpty() && !item.matches(Regex("[a-z][a-z0-9_]{0,80}"))) return null
            val evidence=j.getString("evidence").trim()
            val expected=j.getString("expected").trim()
            if(evidence.length !in 4..180 || expected.length !in 4..180) return null
            // Never convert a proposed purchase, premium-currency or external action to a gesture.
            if(Regex("(?i)\\b(buy|purchase|diamond|gem|premium|payment|real.money|spend|cash)\\b").containsMatchIn(evidence+" "+expected)) return null
            AgentPlan(goal,gesture,box,dst,item,evidence,expected)
        }.getOrNull() }
    }
}
