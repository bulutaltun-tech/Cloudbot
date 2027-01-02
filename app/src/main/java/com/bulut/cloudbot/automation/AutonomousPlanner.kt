package com.bulut.cloudbot.automation

/** Opportunities exist only when a current frame grounds a plan. Nothing is enqueued ahead of time. */
internal enum class OpportunityRoute { FIELD, LEARNED_HARVEST, MEMORY, VISIBLE, PURCHASE, NAVIGATION }
internal data class Opportunity(val task:FarmTask,val plan:AgentPlan,val route:OpportunityRoute,val urgency:Int)
internal class VisualSelector {
    private data class History(val task:FarmTask,val plan:AgentPlan,val until:Long,val failures:Int,val uncertain:Boolean)
    private val history=mutableListOf<History>()
    private val lastRun=mutableMapOf<FarmTask,Long>()
    private var idleScans=0
    private fun same(a:AgentPlan,b:AgentPlan):Boolean =
        a.goal==b.goal && (a.goal !in setOf(FarmGoal.HARVEST,FarmGoal.PLANT) || a.gesture==b.gesture) && (a.item==b.item || a.item.isEmpty() || b.item.isEmpty()) &&
            (a.destination ?: a.box)?.let { x -> (b.destination ?: b.box)?.let { y -> x.agrees(y) || y.agrees(x) } }==true
    fun reset(){history.clear();lastRun.clear();idleScans=0}
    fun choose(options:List<Opportunity>,now:Long):Opportunity? {
        history.removeAll { !it.uncertain && it.failures==0 && it.until<now-ActionTiming.LONG_RETRY_MS }
        if(history.count { it.uncertain }>=256)return null
        return options.filter { o -> history.none { it.task==o.task && same(it.plan,o.plan) && (it.uncertain || now<it.until) } }
            .maxWithOrNull(compareBy<Opportunity> { o ->
                val age=lastRun[o.task]?.let { (now-it).coerceAtLeast(0) } ?: 180_000L
                o.urgency+(age/5000L).toInt().coerceAtMost(36)
            }.thenBy { it.route!=OpportunityRoute.MEMORY }.thenByDescending { it.plan.box?.y ?: 0.0 })
    }
    fun failed(task:FarmTask,plan:AgentPlan,now:Long,dispatched:Boolean) {
        val matching=history.filter { it.task==task && same(it.plan,plan) }
        val n=(matching.maxOfOrNull { it.failures } ?: 0)+1
        history.removeAll(matching.toSet())
        // Uncertain post-dispatch outcome is quarantined for the user-started session, not retried blindly.
        history.add(History(task,plan,now+if(n>=2) ActionTiming.LONG_RETRY_MS else ActionTiming.CONFIRM_RETRY_MS,n,
            dispatched || n>=2 || matching.any { it.uncertain }))
        if(history.size>256) {
            val removable=history.indexOfFirst { !it.uncertain }
            if(removable>=0)history.removeAt(removable)
        }
    }
    fun succeeded(task:FarmTask,plan:AgentPlan,now:Long,delay:Long) {
        history.removeAll { it.task==task && same(it.plan,plan) && !it.uncertain }
        history.add(History(task,plan,now+delay,0,false))
        lastRun[task]=now;idleScans=0
        if(history.size>256) { val removable=history.indexOfFirst { !it.uncertain };if(removable>=0)history.removeAt(removable) }
    }
    fun waitMs(sceneChanged:Boolean=false,openPicker:Boolean=false):Long {
        if(sceneChanged) idleScans=0
        idleScans=idleScans.coerceAtMost(5)+1
        return (1_500L * (1L shl (idleScans-1))).coerceAtMost(if(openPicker) 2500L else 10_000L)
    }
    fun active(){idleScans=0}
}


// Source compatibility for the existing regression suite.
internal typealias AutonomousPlanner = VisualSelector
