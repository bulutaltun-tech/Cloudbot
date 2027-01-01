package com.bulut.cloudbot.automation
import org.junit.Assert.*
import org.junit.Test

class ReflexPlannerTest {
    private fun world(task:FarmTask,learned:Boolean=false,ripe:Boolean=false,fallback:Boolean=false)=
        WorldState(task,1000L,intArrayOf(0),5,learned,ripe,fallback,0)
    @Test fun allTaughtTasksUseNoModel() {
        FarmTask.entries.filter { it!=FarmTask.HARVEST }.forEach {
            assertEquals(it.name,AgentRoute.MEMORY,ReflexPlanner.choose(world(it,learned=true,fallback=false)))
            assertEquals(it.name,AgentRoute.MEMORY,ReflexPlanner.choose(world(it,learned=true,fallback=true)))
        }
        assertEquals(AgentRoute.HARVEST,ReflexPlanner.choose(world(FarmTask.HARVEST,ripe=true)))
    }
    @Test fun unknownNeverForcesModelAndReasoningIsExceptional() {
        assertEquals(AgentRoute.WAIT,ReflexPlanner.choose(world(FarmTask.PLANT)))
        assertEquals(AgentRoute.REASON,ReflexPlanner.choose(world(FarmTask.PLANT,fallback=true)))
        val b=FallbackBudget(2,100)
        assertTrue(b.consume(FarmTask.PLANT,10));assertFalse(b.consume(FarmTask.PLANT,1000))
        assertFalse(b.consume(FarmTask.TRUCK,99));assertTrue(b.consume(FarmTask.TRUCK,110))
        assertFalse(b.consume(FarmTask.BOAT_SEND,1000))
        b.reset();assertTrue(b.consume(FarmTask.PLANT,0))
    }
    @Test fun plannerFindsLeastCostAlternativeAndRequiresPreconditions() {
        val actions=listOf(
            GoapAction("expensive",setOf(AgentFact.OBSERVED),setOf(AgentFact.DONE),99),
            GoapAction("prepare",setOf(AgentFact.OBSERVED),setOf(AgentFact.GROUNDED),1),
            GoapAction("finish",setOf(AgentFact.GROUNDED),setOf(AgentFact.DONE),2))
        assertEquals(listOf("prepare","finish"),GoalPlanner.solve(setOf(AgentFact.OBSERVED),setOf(AgentFact.DONE),actions)?.actions?.map{it.id})
        assertNull(GoalPlanner.solve(emptySet(),setOf(AgentFact.DONE),actions))
    }
    @Test fun behaviorTreeDoesNotExecuteAfterFailedCondition() {
        var unsafe=false;var fallback=false
        val node=Selector(Sequence(Condition{false},Action{unsafe=true;NodeStatus.SUCCESS}),
            Action{fallback=true;NodeStatus.RUNNING})
        assertEquals(NodeStatus.RUNNING,node.tick());assertFalse(unsafe);assertTrue(fallback)
        val retry=Retry(2,Action{NodeStatus.FAILURE})
        assertEquals(NodeStatus.RUNNING,retry.tick());assertEquals(NodeStatus.FAILURE,retry.tick())
        var now=0L
        val timeout=Timeout(10,{now},Action{NodeStatus.RUNNING})
        assertEquals(NodeStatus.RUNNING,timeout.tick());now=10L;assertEquals(NodeStatus.FAILURE,timeout.tick())
        assertEquals(NodeStatus.SUCCESS,Recovery(Action{NodeStatus.FAILURE},Action{NodeStatus.SUCCESS}).tick())
    }
    @Test fun transitionsRequireTargetAndExpectedResult() {
        assertFalse(TransitionGate.distinct(30.0,0.1))
        assertFalse(TransitionGate.distinct(0.0,30.0))
        assertTrue(TransitionGate.distinct(4.0,12.0))
        assertFalse(TransitionGate.matchesResult(8.0,1.0,1.0))
        assertFalse(TransitionGate.matchesResult(2.0,10.0,1.0))
        assertTrue(TransitionGate.matchesResult(2.0,3.0,4.0))
    }
}
