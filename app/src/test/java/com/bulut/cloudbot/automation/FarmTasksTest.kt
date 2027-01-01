package com.bulut.cloudbot.automation

import org.junit.Assert.*
import org.junit.Test

class FarmTasksTest {
    private fun plan(goal:FarmGoal,evidence:String,gesture:String="TAP",item:String="") =
        AgentPlan(goal,gesture,null,null,item,evidence,"visible result")
    @Test fun selectionRestrictsGoalAndSubtasks() {
        assertEquals(27,FarmTask.entries.size)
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
    @Test fun waitAndUnchangedScreenAreBounded() {
        assertFalse(TaskTiming.ready(1000,1000+TaskTiming.WAIT_MS))
        assertTrue(TaskTiming.ready(1000+TaskTiming.WAIT_MS,1000+TaskTiming.WAIT_MS))
        assertTrue(TaskTiming.suppressSameScene(2000,1000,1.0))
        assertFalse(TaskTiming.suppressSameScene(2000,1000,3.0))
        assertFalse(TaskTiming.suppressSameScene(1000+TaskTiming.SAME_SCENE_MS,1000,0.0))
    }
}

