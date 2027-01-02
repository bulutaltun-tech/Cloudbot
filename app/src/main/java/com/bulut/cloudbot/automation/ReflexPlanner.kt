package com.bulut.cloudbot.automation

/** Planning facts describe evidence, not assumed game progress. Effects are predicted
 * milestones only. The runner must independently observe every transition. */
internal enum class AgentFact { OBSERVED, LEARNED, RIPE, BUILTIN, PROPOSED, GROUNDED, DONE }
internal enum class AgentRoute { MEMORY, HARVEST, BUILTIN, WAIT }
internal data class GoapAction(val id:String,val requires:Set<AgentFact>,val adds:Set<AgentFact>,val cost:Int,val route:AgentRoute?=null)
internal data class GoapPath(val actions:List<GoapAction>,val cost:Int)
internal object GoalPlanner {
    fun solve(initial:Set<AgentFact>,goal:Set<AgentFact>,actions:List<GoapAction>):GoapPath? {
        data class Node(val facts:Set<AgentFact>,val path:List<GoapAction>,val cost:Int)
        val queue=java.util.PriorityQueue<Node>(compareBy<Node>{it.cost}.thenBy{it.path.size})
        val best=mutableMapOf<Set<AgentFact>,Int>()
        queue.add(Node(initial,emptyList(),0));best[initial]=0
        var visits=0
        while(queue.isNotEmpty() && visits++<128) {
            val n=queue.remove()
            if(n.cost!=best[n.facts]) continue
            if(n.facts.containsAll(goal)) return GoapPath(n.path,n.cost)
            for(a in actions) {
                if(a.cost<=0 || !n.facts.containsAll(a.requires)) continue
                val facts=n.facts+a.adds
                if(facts==n.facts) continue
                val cost=n.cost+a.cost
                if(cost<(best[facts] ?: Int.MAX_VALUE)) {
                    best[facts]=cost;queue.add(Node(facts,n.path+a,cost))
                }
            }
        }
        return null
    }
}
internal enum class NodeStatus { SUCCESS, FAILURE, RUNNING }
internal fun interface AgentNode { fun tick():NodeStatus }
internal class Sequence(private vararg val nodes:AgentNode):AgentNode {
    override fun tick():NodeStatus { for(n in nodes) { val s=n.tick();if(s!=NodeStatus.SUCCESS)return s };return NodeStatus.SUCCESS }
}
internal class Selector(private vararg val nodes:AgentNode):AgentNode {
    override fun tick():NodeStatus { for(n in nodes) { val s=n.tick();if(s!=NodeStatus.FAILURE)return s };return NodeStatus.FAILURE }
}
internal class Condition(private val predicate:()->Boolean):AgentNode {
    override fun tick()=if(predicate()) NodeStatus.SUCCESS else NodeStatus.FAILURE
}
internal class Action(private val execute:()->NodeStatus):AgentNode { override fun tick()=execute() }
internal class Retry(private val limit:Int,private val child:AgentNode):AgentNode {
    private var failures=0
    override fun tick():NodeStatus {
        val result=child.tick()
        if(result==NodeStatus.SUCCESS) failures=0
        if(result!=NodeStatus.FAILURE) return result
        failures++
        return if(failures<limit.coerceAtLeast(1)) NodeStatus.RUNNING else NodeStatus.FAILURE
    }
}
internal class Timeout(private val millis:Long,private val clock:()->Long,private val child:AgentNode):AgentNode {
    private var start:Long?=null
    override fun tick():NodeStatus {
        val now=clock();val first=start ?: now.also{start=it}
        if(now-first>=millis) return NodeStatus.FAILURE
        return child.tick().also { if(it!=NodeStatus.RUNNING)start=null }
    }
}
internal class Recovery(private val primary:AgentNode,private val recovery:AgentNode):AgentNode {
    override fun tick():NodeStatus = when(val status=primary.tick()) { NodeStatus.FAILURE -> recovery.tick();else -> status }
}
internal data class WorldState(val task:FarmTask,val observedAt:Long,val fingerprint:IntArray,
    val candidates:Int,val learned:Boolean,val ripe:Boolean,val stockKnown:Int,
    val objects:List<TrackedObservation> = emptyList(),
    val stock:Map<String,com.bulut.cloudbot.knowledge.InventoryObservation> = emptyMap(),
    val sceneChanged:Boolean=true,val builtin:Boolean=false)
internal object ReflexPlanner {
    private val actions=listOf(
        GoapAction("built-in visual routine",setOf(AgentFact.OBSERVED,AgentFact.BUILTIN),setOf(AgentFact.PROPOSED),1,AgentRoute.BUILTIN),
        GoapAction("learned transition",setOf(AgentFact.OBSERVED,AgentFact.LEARNED),setOf(AgentFact.PROPOSED),1,AgentRoute.MEMORY),
        GoapAction("ripe crop reference",setOf(AgentFact.OBSERVED,AgentFact.RIPE),setOf(AgentFact.PROPOSED),2,AgentRoute.HARVEST),
        GoapAction("independent grounding",setOf(AgentFact.PROPOSED),setOf(AgentFact.GROUNDED),1),
        GoapAction("fresh dispatch and observed verification",setOf(AgentFact.GROUNDED),setOf(AgentFact.DONE),1))
    fun choose(world:WorldState):AgentRoute {
        val facts=mutableSetOf(AgentFact.OBSERVED)
        if(world.builtin) facts.add(AgentFact.BUILTIN)
        if(world.task !in setOf(FarmTask.HARVEST,FarmTask.RESTOCK,FarmTask.EXPLORE) && world.learned) facts.add(AgentFact.LEARNED)
        if(world.task==FarmTask.HARVEST && world.ripe) facts.add(AgentFact.RIPE)
        return GoalPlanner.solve(facts,setOf(AgentFact.DONE),actions)?.actions?.firstOrNull()?.route ?: AgentRoute.WAIT
    }
}
internal object TransitionGate {
    fun distinct(scene:Double,target:Double)=scene.isFinite() && target.isFinite() && scene>=1.5 && target>=8.0
    fun matchesResult(scene:Double,source:Double,dest:Double)=scene in 0.0..4.0 && source in 0.0..5.0 && dest in 0.0..5.0
}
