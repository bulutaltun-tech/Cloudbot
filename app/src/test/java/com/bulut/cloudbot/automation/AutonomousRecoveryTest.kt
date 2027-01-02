package com.bulut.cloudbot.automation

import com.bulut.cloudbot.vision.*
import org.junit.Assert.*
import org.junit.Test

class AutonomousRecoveryTest {
    private fun rf(cls:String,box:Region,score:Double=.92,state:FieldState?=null)=SceneObject(
        if(state==null) ObjectKind.DETECTED_UNKNOWN else ObjectKind.FIELD,"visual:"+cls,cls,box,0f,0f,score,
        ObjectEvidence.RF_DETR_CANDIDATE,fieldState=state,detectorClass=cls)
    private val w=2400;private val h=1080
    // RF objects reproduced from log normalized to an assumed viewport; field bounds were not logged.
    private val farm=listOf(rf("orderboard",Region(1055,656,136,152)),rf("house",Region(1304,418,328,324),.87),
        rf("truck",Region(1054,782,190,147),.87),rf("rss",Region(172,815,168,200),.80))
    private val tile=Region(650,450,120,80)
    private val ripe=SceneObject(ObjectKind.FIELD,null,"ripe",tile,0f,0f,.55,ObjectEvidence.FIELD_PATTERN,fieldState=FieldState.RIPE)
    @Test fun logShapeProducesProbeAndNavigationButNotBlindDrag() {
        val tap=BuiltInReflex.open(FarmTask.HARVEST,farm+ripe,w,h,setOf("wheat"))!!
        assertEquals("open field picker probe",tap.expected)
        assertEquals("",tap.item)
        assertTrue(TaskPolicy.permits(FarmTask.HARVEST,tap,null,false))
        assertNull(BuiltInReflex.followup(tap,farm+ripe,w,h,emptyMap(),setOf("wheat")){20.0})
        val nav=Navigation.propose(farm+ripe,w,h,false).single()
        assertEquals("inspect orderboard",nav.evidence)
        assertTrue(TaskPolicy.permits(FarmTask.EXPLORE,nav,null,false))
        assertFalse(Navigation.verified(nav,farm,w,h,20.0))
        assertNull(BuiltInReflex.open(FarmTask.HARVEST,listOf(ripe),w,h,setOf("wheat")))
        assertNull(BuiltInReflex.open(FarmTask.HARVEST,farm+ripe.copy(bounds=farm.first().bounds),w,h,setOf("wheat")))
    }
    @Test fun unknownCropRequiresNewToolAndPositiveSelectedTile() {
        val tap=BuiltInReflex.open(FarmTask.HARVEST,farm+ripe,w,h,setOf("wheat"))!!
        val tool=rf("harvest-tool",Region(850,340,90,80))
        val picker=listOf(rf("field-cell-first-mature",tile,state=FieldState.RIPE),rf("field-tool-foice",Region(790,290,230,200)),tool)
        assertNull(BuiltInReflex.followup(tap,picker,w,h,emptyMap(),setOf("wheat")){1.0})
        val drag=BuiltInReflex.followup(tap,picker,w,h,emptyMap(),setOf("wheat")){20.0}!!
        assertTrue(TaskPolicy.permits(FarmTask.HARVEST,drag,null,true))
        assertFalse(TaskPolicy.permits(FarmTask.HARVEST,drag,null,false))
        assertFalse(BuiltInReflex.verified(drag,listOf(ripe),w,h,20.0))
        assertTrue(BuiltInReflex.verified(drag,listOf(rf("field-cell-empty",tile,state=FieldState.EMPTY)),w,h,20.0))
    }
    @Test fun paymentAndModalNeverStartExploration() {
        val blocked=SceneObject(ObjectKind.DETECTED_UNKNOWN,"ui:blocked","blocked",tile,0f,0f,.8,ObjectEvidence.CATALOG_LABEL)
        assertTrue(Navigation.propose(farm+blocked,w,h,false).isEmpty())
        assertNull(BuiltInReflex.open(FarmTask.HARVEST,farm+ripe+blocked,w,h,setOf("wheat")))
        val c=rf("close-button",Region(1900,80,60,60))
        val nav=Navigation.propose(farm,w,h,false).single()
        assertFalse(Navigation.verified(nav,listOf(c,blocked),w,h,20.0))
        assertTrue(Navigation.verified(nav,listOf(c),w,h,20.0))
        assertEquals("close view",Navigation.propose(listOf(c),w,h,true).single().evidence)
    }
    @Test fun relativeMemoryRemapsAndRejectsOffscreen() {
        val old=AgentBox(400,400,500,500);val source=AgentBox(200,300,260,360)
        assertEquals(AgentBox(300,400,360,460),relativeBox(source,old,AgentBox(500,500,600,600)))
        assertNull(relativeBox(source,old,AgentBox(60,60,160,160)))
        assertNull(relativeBox(source,old,AgentBox(500,500,850,600)))
    }
}
