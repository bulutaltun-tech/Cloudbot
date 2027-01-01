package com.bulut.cloudbot.automation

import com.bulut.cloudbot.capture.CaptureGeometry
import com.bulut.cloudbot.access.GestureSpec
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener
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
                     val item:String,val evidence:String,val expected:String,val destinationEvidence:String="") {
    fun agrees(other:AgentPlan):Boolean = goal==other.goal && gesture==other.gesture && item==other.item &&
        box!=null && other.box!=null && box.agrees(other.box) &&
        (if(destination==null) other.destination==null else other.destination!=null && destination.agrees(other.destination))
    fun spec(g:CaptureGeometry):GestureSpec? {
        val a=box?.screen(g) ?: return null
        if(gesture=="TAP") return GestureSpec.tap(a.first,a.second)
        val b=destination?.screen(g) ?: return null
        return GestureSpec.drag(a.first,a.second,b.first,b.second)
    }
    /** Re-ground the named target independently. Accept only an unambiguous bounded box. */
    fun ground(text:String):AgentPlan? = groundDetailed(text).plan
    fun groundDetailed(text:String):GroundResult {
        val value=jsonValue(text) ?: return GroundResult(GroundState.INVALID_JSON)
        val j=singleTarget(value) ?: return GroundResult(GroundState.AMBIGUOUS)
        if(j.has("missing")) {
            if(j.opt("missing")==true) return GroundResult(GroundState.MISSING)
            if(j.opt("missing")!=false) return GroundResult(GroundState.INVALID_JSON)
        }
        if((j.has("safe") && j.opt("safe")!=true) || (j.has("ambiguous") && j.opt("ambiguous")!=false) ||
            Regex("(?i)\\b(buy|purchase|diamond|gem|premium|payment|real.money|spend|cash)\\b").containsMatchIn(j.optString("label")))
            return GroundResult(GroundState.UNSAFE)
        val source=readBox(j,"bbox_2d","box","bbox","source")
        if(source.state!=GroundState.OK) return source
        val box=source.box!!
        val dest=if(gesture=="DRAG") readBox(j,"destination","destination_bbox_2d") else null
        if(dest!=null && dest.state!=GroundState.OK) return GroundResult(dest.state,box=box)
        if(gesture=="TAP" && listOf("destination","destination_bbox_2d").any { j.has(it) && !j.isNull(it) })
            return GroundResult(GroundState.AMBIGUOUS,box=box)
        val end=dest?.box
        if(end!=null && abs(box.x-end.x)+abs(box.y-end.y)<35) return GroundResult(GroundState.DRAG_TOO_SHORT,box=box,destination=end)
        return GroundResult(GroundState.OK,copy(box=box,destination=end),box,end)
    }
    companion object {
        internal fun jsonValue(text:String):Any? = runCatching {
            val clean=text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            if(clean.length>8000 || !(clean.startsWith("{") || clean.startsWith("["))) return null
            val tokener=JSONTokener(clean)
            val value=tokener.nextValue()
            if(tokener.nextClean()!='\u0000') return null
            value
        }.getOrNull()
        fun obj(text:String):JSONObject? = jsonValue(text) as? JSONObject
        private fun singleTarget(value:Any):JSONObject? {
            if(value is JSONArray) return if(value.length()==1) value.optJSONObject(0) else null
            val root=value as? JSONObject ?: return null
            val containers=listOf("objects","detections","targets","boxes").filter { root.has(it) }
            if(containers.isEmpty()) return root
            if(containers.size!=1 || listOf("bbox_2d","box","bbox","source","destination","destination_bbox_2d","missing").any { root.has(it) }) return null
            val list=root.optJSONArray(containers.single()) ?: return null
            return if(list.length()==1) list.optJSONObject(0) else null
        }
        private fun readBox(j:JSONObject,vararg names:String):GroundResult {
            val keys=names.filter { j.has(it) && !j.isNull(it) }
            if(keys.isEmpty()) return GroundResult(GroundState.NO_BOX)
            if(keys.size!=1) return GroundResult(GroundState.AMBIGUOUS)
            val v=j.opt(keys.single())
            val arr=if(v is JSONObject) {
                val inside=listOf("bbox_2d","box","bbox").filter { v.has(it) }
                if(inside.size!=1 || v.opt("missing")==true) return GroundResult(GroundState.AMBIGUOUS)
                v.optJSONArray(inside.single())
            } else v as? JSONArray
            if(arr==null || arr.length()!=4) return GroundResult(GroundState.INVALID_BOX)
            val n=(0..3).map {
                val value=arr.opt(it)
                val number=when(value) {
                    is Number -> value.toDouble()
                    is String -> value.toDoubleOrNull()
                    else -> null
                } ?: return GroundResult(GroundState.INVALID_BOX)
                if(!number.isFinite() || number !in 0.0..1000.0 || number%1.0!=0.0)
                    return GroundResult(GroundState.INVALID_BOX)
                number.toInt()
            }
            val box=AgentBox(n[0],n[1],n[2],n[3])
            return GroundResult(if(box.valid()) GroundState.OK else GroundState.BOX_OUTSIDE_LIMITS,box=box)
        }
        fun parse(text:String,requireBox:Boolean=true):AgentPlan? = parseDetailed(text,requireBox).plan
        fun parseDetailed(text:String,requireBox:Boolean=true):PlanResult {
            val j=obj(text) ?: return PlanResult(PlanState.INVALID_JSON)
            val goal=runCatching { FarmGoal.valueOf(j.optString("goal")) }.getOrNull() ?: return PlanResult(PlanState.UNKNOWN_GOAL)
            if(goal==FarmGoal.WAIT) return PlanResult(PlanState.WAIT,AgentPlan(goal,"WAIT",null,null,"","",""))
            if(j.opt("safe")!=true) return PlanResult(PlanState.UNSAFE)
            val gesture=j.optString("gesture")
            if(gesture !in listOf("TAP","DRAG")) return PlanResult(PlanState.INVALID_GESTURE)
            val box=readBox(j,"box").takeIf { it.state==GroundState.OK }?.box
            val dst=if(gesture=="DRAG") readBox(j,"destination").takeIf { it.state==GroundState.OK }?.box else null
            if(requireBox && (box==null || (gesture=="DRAG" && dst==null))) return PlanResult(PlanState.INVALID_BOX)
            if(requireBox && dst!=null && box!=null && abs(box.x-dst.x)+abs(box.y-dst.y)<35) return PlanResult(PlanState.INVALID_BOX)
            val item=j.optString("item")
            if(item.isNotEmpty() && !item.matches(Regex("[a-z][a-z0-9_]{0,80}"))) return PlanResult(PlanState.INVALID_ITEM)
            val evidence=j.optString("evidence").trim()
            val expected=j.optString("expected").trim()
            val vague=setOf("visible target","visible result","target","result","object","success","unknown","none","action","state change","observable state change")
            val destText=j.optString("destinationEvidence").trim()
            val texts=listOf(evidence,expected)+(if(gesture=="DRAG") listOf(destText) else emptyList())
            if(texts.any { it.length !in 4..180 || it.lowercase(java.util.Locale.ROOT) in vague })
                return PlanResult(PlanState.INVALID_EVIDENCE)
            // Fixed restrictions cover source, expected result AND drag destination.
            if(Regex("(?i)\\b(buy|purchase|diamond|gem|premium|payment|real.money|spend|cash)\\b").containsMatchIn(texts.joinToString(" ")))
                return PlanResult(PlanState.UNSAFE)
            return PlanResult(PlanState.OK,AgentPlan(goal,gesture,box,dst,item,evidence,expected,destText))
        }

    }
}

enum class GroundState { OK, INVALID_JSON, AMBIGUOUS, MISSING, UNSAFE, NO_BOX, INVALID_BOX, BOX_OUTSIDE_LIMITS, DRAG_TOO_SHORT }
data class GroundResult(val state:GroundState,val plan:AgentPlan?=null,val box:AgentBox?=null,val destination:AgentBox?=null)

enum class PlanState { OK, WAIT, INVALID_JSON, UNKNOWN_GOAL, UNSAFE, INVALID_GESTURE, INVALID_BOX, INVALID_ITEM, INVALID_EVIDENCE }
data class PlanResult(val state:PlanState,val plan:AgentPlan?=null)
