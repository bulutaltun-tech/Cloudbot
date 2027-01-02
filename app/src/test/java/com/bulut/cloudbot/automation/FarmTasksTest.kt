package com.bulut.cloudbot.automation

import org.junit.Assert.*
import org.junit.Test

class FarmTasksTest {
    private fun plan(goal:FarmGoal,evidence:String,gesture:String="TAP",item:String="") =
        AgentPlan(goal,gesture,null,null,item,evidence,"visible result")
    @Test fun opportunityScopeRestrictsGoalAndSubtasks() {
        assertEquals(28,FarmTask.entries.size)
        assertTrue(TaskPolicy.permits(FarmTask.TRUCK,plan(FarmGoal.ORDER,"truck order"),null,false))
        assertFalse(TaskPolicy.permits(FarmTask.TRUCK,plan(FarmGoal.ORDER,"truck boat crate"),null,false))
        assertFalse(TaskPolicy.permits(FarmTask.TRUCK,plan(FarmGoal.SELL,"truck"),null,false))
        assertFalse(TaskPolicy.permits(FarmTask.SHOP,plan(FarmGoal.SELL,"shop visitor"),null,false))
        assertFalse(TaskPolicy.permits(FarmTask.FEED,plan(FarmGoal.FEED,"pet dog"),null,false))
        assertTrue(TaskPolicy.permits(FarmTask.BOAT_SEND,plan(FarmGoal.ORDER,"send boat"),null,false))
    }
    @Test fun pickerPhaseCannotTapAgain() {
        val tap=plan(FarmGoal.HARVEST,"ripe wheat",item="wheat")
        val drag=plan(FarmGoal.HARVEST,"sickle","DRAG","wheat")
        assertTrue(TaskPolicy.permits(FarmTask.HARVEST,tap,"crop",false))
        assertFalse(TaskPolicy.permits(FarmTask.HARVEST,tap,"crop",true))
        assertFalse(TaskPolicy.permits(FarmTask.HARVEST,drag,"crop",false))
        assertTrue(TaskPolicy.permits(FarmTask.HARVEST,drag,"crop",true))
        assertFalse(TaskPolicy.permits(FarmTask.HARVEST,tap,"decor",false))
    }
    @Test fun taskTypesRetainLegacyMemoryNamesWithoutAQueue() {
        assertEquals(FarmGoal.BUY,FarmTask.RESTOCK.goal)
        assertEquals(FarmGoal.ORDER,FarmTask.valueOf("TRUCK").goal)
        assertFalse(TaskPolicy.permits(FarmTask.RESTOCK,plan(FarmGoal.BUY,"coin restock",item="wheat"),"crop",false))
    }
}
