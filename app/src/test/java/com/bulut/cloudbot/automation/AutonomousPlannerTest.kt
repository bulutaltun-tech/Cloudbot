package com.bulut.cloudbot.automation

import org.junit.Assert.*
import org.junit.Test

class AutonomousPlannerTest {
    private fun op(task:FarmTask,priority:Int,x:Int=100)=Opportunity(task,
        AgentPlan(task.goal,"TAP",AgentBox(x,300,x+80,380),null,"","visible target","visible result"),OpportunityRoute.VISIBLE,priority)
    @Test fun choosesObservedOpportunityNotEnumOrder() {
        val p=AutonomousPlanner();val plant=op(FarmTask.PLANT,70);val truck=op(FarmTask.TRUCK,98)
        assertEquals(truck,p.choose(listOf(plant,truck),1000))
        assertEquals(truck,p.choose(listOf(truck),1100))
        assertNull(p.choose(emptyList(),1100))
        assertEquals(plant,p.choose(listOf(plant),1200))
    }
    @Test fun retryLimitAndOtherTargetsContinue() {
        val p=AutonomousPlanner();val a=op(FarmTask.PLANT,90);val b=op(FarmTask.PLANT,90,450)
        p.failed(a.task,a.plan,1000,false)
        assertEquals(b,p.choose(listOf(a,b),1001))
        assertEquals(a,p.choose(listOf(a),1000+ActionTiming.CONFIRM_RETRY_MS))
        p.failed(a.task,a.plan,14000,false)
        assertNull(p.choose(listOf(a),1_000_000))
        assertEquals(b,p.choose(listOf(a,b),1_000_000))
        p.failed(b.task,b.plan,1_000_000,true)
        assertNull(p.choose(listOf(b),2_000_000))
        p.reset();assertEquals(a,p.choose(listOf(a),2_000_000))
    }
    @Test fun cooldownFairnessAndIdleBackoff() {
        val p=AutonomousPlanner()
        val a=op(FarmTask.HARVEST,95);val b=op(FarmTask.FEED,80)
        p.succeeded(a.task,a.plan,1000,8000)
        assertEquals(b,p.choose(listOf(a,b),1100))
        assertEquals(b,p.choose(listOf(a,b),9000)) // age prevents starvation
        assertEquals(listOf(1500L,3000L,6000L,10000L,10000L,10000L,10000L),(1..7).map { p.waitMs() })
        assertEquals(1500L,p.waitMs(sceneChanged=true))
        p.active();assertEquals(1500L,p.waitMs())
    }
}
