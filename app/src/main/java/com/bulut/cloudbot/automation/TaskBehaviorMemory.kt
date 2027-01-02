package com.bulut.cloudbot.automation

import android.content.Context
import com.bulut.cloudbot.vision.DebugSnapshot
import org.json.JSONArray
import org.json.JSONObject

/** Private bounded transition signatures from explicit user demonstrations.
 * Coordinates are never executed alone: scene and local patches must match
 * twice, then the normal foreground, scope, overlay and fresh-frame gates run. */
internal class TaskBehaviorMemory(context:Context) {
    private val prefs=context.getSharedPreferences("task_behavior_v2",Context.MODE_PRIVATE)
    private data class Sample(val task:FarmTask,val plan:AgentPlan,val width:Int,val height:Int,
        val before:IntArray,val after:IntArray,val source:IntArray,val sourceAfter:IntArray,
        val dest:IntArray?,val destAfter:IntArray?,val successes:Int=0,val failures:Int=0)
    private fun arr(a:IntArray)=JSONArray(a.toList())
    private fun read(j:JSONArray,n:Int):IntArray { require(j.length()==n);return IntArray(n){j.getInt(it)} }
    private fun box(a:AgentBox)=JSONArray(listOf(a.x1,a.y1,a.x2,a.y2))
    private fun box(a:JSONArray)=AgentBox(a.getInt(0),a.getInt(1),a.getInt(2),a.getInt(3))
    private fun encode(s:Sample)=JSONObject().put("task",s.task.name).put("gesture",s.plan.gesture)
        .put("item",s.plan.item).put("evidence",s.plan.evidence).put("expected",s.plan.expected)
        .put("destinationEvidence",s.plan.destinationEvidence).put("box",box(s.plan.box!!))
        .put("w",s.width).put("h",s.height).put("before",arr(s.before)).put("after",arr(s.after))
        .put("source",arr(s.source)).put("sourceAfter",arr(s.sourceAfter)).put("ok",s.successes).put("fail",s.failures).apply {
            s.plan.destination?.let { put("destination",box(it)) };s.dest?.let { put("dest",arr(it)) };s.destAfter?.let { put("destAfter",arr(it)) }
        }
    private fun decode(j:JSONObject):Sample {
        val task=FarmTask.valueOf(j.getString("task"))
        val plan=AgentPlan(task.goal,j.getString("gesture"),box(j.getJSONArray("box")),
            j.optJSONArray("destination")?.let{box(it)},j.getString("item"),j.getString("evidence"),
            j.getString("expected"),j.optString("destinationEvidence"))
        require(plan.targetLimits() && plan.gesture in setOf("TAP","DRAG") && task !in setOf(FarmTask.HARVEST,FarmTask.RESTOCK,FarmTask.EXPLORE))
        return Sample(task,plan,j.getInt("w"),j.getInt("h"),read(j.getJSONArray("before"),576),read(j.getJSONArray("after"),576),
            read(j.getJSONArray("source"),144),read(j.getJSONArray("sourceAfter"),144),
            j.optJSONArray("dest")?.let{read(it,144)},j.optJSONArray("destAfter")?.let{read(it,144)},j.optInt("ok"),j.optInt("fail"))
    }
    private var cached:List<Sample>?=null
    private fun load():List<Sample> = cached ?: runCatching {
        val a=JSONArray(prefs.getString("samples","[]") ?: "[]")
        (0 until minOf(a.length(),128)).mapNotNull { runCatching{decode(a.getJSONObject(it))}.getOrNull() }
    }.getOrDefault(emptyList()).also { cached=it }
    private fun write(samples:List<Sample>) {
        val bounded=samples.take(128)
        prefs.edit().putString("samples",JSONArray(bounded.map(::encode)).toString()).apply()
        cached=bounded
    }
    private fun diff(a:IntArray,b:IntArray)=AgentFingerprint.difference(a,b)
    private fun matches(s:Sample,f:DebugSnapshot,screen:IntArray=AgentFingerprint.screen(f.bitmap)):Boolean {
        val g=f.geometry ?: return false
        val b=s.plan.box ?: return false
        if(s.failures>=3 || kotlin.math.abs(g.width.toDouble()/g.height/(s.width.toDouble()/s.height)-1.0)>.04 || s.plan.spec(g)==null ||
            diff(s.before,screen)>3.0 || diff(s.source,AgentFingerprint.local(f.bitmap,b))>4.0) return false
        val d=s.plan.destination
        val regions=listOfNotNull(b,d).mapNotNull { com.bulut.cloudbot.vision.learningRegion(it,f.sourceWidth,f.sourceHeight) }
        if(f.objects.any { o -> o.id?.startsWith(com.bulut.cloudbot.vision.NEGATIVE_PREFIX)==true &&
            regions.any { com.bulut.cloudbot.vision.sameObject(it,o.bounds) } }) return false
        return d==null || (s.dest?.let { diff(it,AgentFingerprint.local(f.bitmap,d))<=4.0 }==true)
    }
    @Synchronized fun candidate(task:FarmTask,frame:DebugSnapshot,previous:AgentPlan?=null):AgentPlan? {
        val candidates=load().filter { it.task==task && matches(it,frame) && (previous==null || previous.agrees(it.plan)) }
            .sortedByDescending { it.successes }
        val best=candidates.firstOrNull()?.plan ?: return null
        return best.takeIf { candidates.all { c -> c.plan.agrees(best) } }
    }
    @Synchronized fun opportunities(frame:DebugSnapshot):Map<FarmTask,AgentPlan> {
        val screen=AgentFingerprint.screen(frame.bitmap)
        return load().filter { matches(it,frame,screen) }.groupBy { it.task }.mapNotNull { (task,samples) ->
            val best=samples.maxByOrNull { it.successes }?.plan ?: return@mapNotNull null
            if(samples.all { it.plan.agrees(best) }) task to best else null
        }.toMap()
    }
    @Synchronized fun save(task:FarmTask,plan:AgentPlan,before:DebugSnapshot,after:DebugSnapshot):Boolean {
        val g=before.geometry ?: return false
        val b=plan.box ?: return false
        if(task in setOf(FarmTask.HARVEST,FarmTask.RESTOCK,FarmTask.EXPLORE) || g!=after.geometry || plan.gesture !in setOf("TAP","DRAG") ||
            plan.spec(g)==null || !TaskPolicy.permits(task,plan,null,false))return false
        val d=plan.destination
        if(plan.gesture=="DRAG" && (d==null || kotlin.math.abs(b.x-d.x)+kotlin.math.abs(b.y-d.y)<35))return false
        val pre=AgentFingerprint.screen(before.bitmap);val post=AgentFingerprint.screen(after.bitmap)
        val source=AgentFingerprint.local(before.bitmap,b);val sa=AgentFingerprint.local(after.bitmap,b)
        val dest=d?.let { AgentFingerprint.local(before.bitmap,it) };val da=d?.let { AgentFingerprint.local(after.bitmap,it) }
        // A changed target is required; a timer or unrelated animation does not qualify.
        val localChange=if(d==null) diff(source,sa) else if(dest!=null && da!=null) diff(dest,da) else 0.0
        if(!TransitionGate.distinct(diff(pre,post),localChange))return false
        val s=Sample(task,plan,g.width,g.height,pre,post,source,sa,dest,da)
        val existing=load().filterNot { it.task==task && it.plan.agrees(plan) && diff(it.before,pre)<=3.0 }
        // Keep a separate quota per task so new teaching cannot starve all other tasks.
        val same=existing.filter { it.task==task }.take(4)
        write(listOf(s)+same+existing.filter { it.task!=task });return true
    }
    @Synchronized fun verify(task:FarmTask,plan:AgentPlan,before:DebugSnapshot,after:DebugSnapshot):Boolean {
        if(before.geometry!=after.geometry)return false
        val b=plan.box ?: return false
        val d=plan.destination
        val samples=load()
        val s=samples.firstOrNull { it.task==task && it.plan.agrees(plan) && matches(it,before) } ?: return false
        val sourceAfter=AgentFingerprint.local(after.bitmap,b)
        val targetChanged=if(d==null)diff(AgentFingerprint.local(before.bitmap,b),sourceAfter)>=8.0
            else diff(AgentFingerprint.local(before.bitmap,d),AgentFingerprint.local(after.bitmap,d))>=8.0
        val ok=targetChanged && TransitionGate.matchesResult(diff(s.after,AgentFingerprint.screen(after.bitmap)),
            diff(s.sourceAfter,sourceAfter),if(d==null) 0.0 else s.destAfter?.let { diff(it,AgentFingerprint.local(after.bitmap,d)) } ?: 255.0)
        write(samples.map { if(it===s) it.copy(successes=it.successes+(if(ok)1 else 0),failures=if(ok)0 else it.failures+1) else it })
        return ok
    }
}
