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
    @Test fun build55OpenSickleResumesWithoutStockOrNewTap() {
        // Recorded capture-pixel boxes; viewport inferred for regression only.
        val w=2688;val h=1216
        val source=rf("field-tool-foice",Region(826,353,194,193),.86)
        val scene=listOf(rf("rss",Region(421,893,248,248),.93),
            rf("orderboard",Region(1387,630,132,167),.88),source,
            ripe.copy(bounds=Region(737,422,159,105)),ripe.copy(bounds=Region(984,430,155,93)),
            ripe.copy(bounds=Region(1109,488,140,80)))
        assertTrue(Navigation.harvestPicker(scene))
        assertFalse(Navigation.harvestBlocked(scene))
        assertFalse(Navigation.nonFieldModal(scene))
        assertTrue(Navigation.propose(scene,w,h,false).isEmpty())
        assertNull(BuiltInReflex.open(FarmTask.HARVEST,scene,w,h,emptySet()))
        val plan=BuiltInReflex.resumeHarvest(scene,w,h).first()
        assertEquals("DRAG",plan.gesture)
        assertEquals(BuiltInReflex.box(source.bounds,w,h),plan.box)
        assertEquals(BuiltInReflex.box(Region(1109,488,140,80),w,h),plan.destination)
        assertTrue(TaskPolicy.permits(FarmTask.HARVEST,plan,null,true))
        assertFalse(TaskPolicy.permits(FarmTask.HARVEST,plan,null,false))
        assertTrue(BuiltInReflex.resumeHarvest(scene,w,h,plan).isNotEmpty())
        assertTrue(BuiltInReflex.resumeHarvest(scene.filter { it.fieldState!=FieldState.RIPE },w,h).isEmpty())
        val blocked=SceneObject(ObjectKind.DETECTED_UNKNOWN,"ui:blocked","blocked",tile,0f,0f,.8,ObjectEvidence.CATALOG_LABEL)
        assertTrue(BuiltInReflex.resumeHarvest(scene+blocked,w,h).isEmpty())
        assertTrue(BuiltInReflex.resumeHarvest(scene+source.copy(bounds=Region(1300,300,160,160)),w,h).isEmpty())
        val target=ripe.copy(bounds=Region(1109,488,140,80),fieldState=FieldState.EMPTY)
        val after=scene.filter { it.fieldState!=FieldState.RIPE }+target
        assertFalse(BuiltInReflex.verified(plan,after,w,h,12.0))
        assertTrue(BuiltInReflex.verified(plan,after,w,h,12.0,true))
        assertFalse(BuiltInReflex.verified(plan,after,w,h,1.0,true))
        assertFalse(BuiltInReflex.verified(plan,after+blocked,w,h,12.0,true))
    }
    @Test fun navigationSpecificContextCanConfirmWithoutCloseIcon() {
        val nav=Navigation.propose(farm,w,h,false).single()
        val label=SceneObject(ObjectKind.DETECTED_UNKNOWN,"ui:context:truck","truck",tile,0f,0f,.8,ObjectEvidence.CATALOG_LABEL)
        assertTrue(Navigation.verified(nav,listOf(label),w,h,20.0))
        assertFalse(Navigation.verified(nav,listOf(label.copy(id="ui:context:shop")),w,h,20.0))
        assertFalse(Navigation.verified(nav,listOf(label),w,h,1.0))
    }
    @Test fun relativeMemoryRemapsAndRejectsOffscreen() {
        val old=AgentBox(400,400,500,500);val source=AgentBox(200,300,260,360)
        assertEquals(AgentBox(300,400,360,460),relativeBox(source,old,AgentBox(500,500,600,600)))
        assertNull(relativeBox(source,old,AgentBox(60,60,160,160)))
        assertNull(relativeBox(source,old,AgentBox(500,500,850,600)))
    }
}
