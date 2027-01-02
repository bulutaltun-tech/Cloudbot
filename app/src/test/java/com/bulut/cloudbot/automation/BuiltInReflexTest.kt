package com.bulut.cloudbot.automation

import com.bulut.cloudbot.vision.*
import org.junit.Assert.*
import org.junit.Test

class BuiltInReflexTest {
    private val w=1000;private val h=1000
    private val crops=setOf("wheat","corn")
    private val tile=Region(450,480,100,80)
    private fun o(name:String,r:Region,kind:ObjectKind=ObjectKind.DETECTED_UNKNOWN,
        id:String?="visual:"+name,state:FieldState?=null,evidence:ObjectEvidence=ObjectEvidence.RF_DETR_CANDIDATE,score:Double=.94)=
        SceneObject(kind,id,name,r,0f,0f,score,evidence,fieldState=state,detectorClass=if(evidence==ObjectEvidence.RF_DETR_CANDIDATE) name else null)
    private fun pattern(state:FieldState)=o("field",tile,ObjectKind.FIELD,null,state,ObjectEvidence.FIELD_PATTERN,.55)
    private val aggregate=o("empty-field",Region(350,400,450,300),ObjectKind.FIELD,state=FieldState.EMPTY)
    private val opening=listOf(pattern(FieldState.EMPTY),aggregate)
    private fun open()=BuiltInReflex.open(FarmTask.PLANT,opening,w,h,crops)!!
    private val picker=listOf(o("field-cell-first-empty",tile,ObjectKind.FIELD,state=FieldState.EMPTY),
        o("field-tool-seed",Region(100,200,240,260)),
        o("wheat",Region(140,250,80,80),ObjectKind.CROP,"wheat"))
    @Test fun independentTileRequiredAndAggregateNeverTapped() {
        assertEquals(AgentBox(450,480,550,560),open().box)
        assertNull(BuiltInReflex.open(FarmTask.PLANT,listOf(aggregate),w,h,crops))
        assertNull(BuiltInReflex.open(FarmTask.PLANT,listOf(pattern(FieldState.EMPTY)),w,h,crops))
        assertNull(BuiltInReflex.open(FarmTask.PLANT,opening+o("close-button",Region(800,100,30,30)),w,h,crops))
        assertNull(BuiltInReflex.open(FarmTask.PLANT,opening+o("negative",tile,id="learn_negative:wheat",evidence=ObjectEvidence.LOCAL_REFERENCE),w,h,crops))
        val plan=open()
        assertTrue(TaskPolicy.permits(FarmTask.PLANT,plan,null,false))
        assertEquals(plan,VisualSelector().choose(listOf(Opportunity(FarmTask.PLANT,plan,OpportunityRoute.FIELD,90)),1)?.plan)
        assertNull(BuiltInReflex.open(FarmTask.PLANT,opening,w,h,crops,plan.copy(box=AgentBox(100,100,200,200))))
    }
    @Test fun seedRequiresSelectedTileDistinctIconAndPositiveStock() {
        val tap=open()
        assertNull(BuiltInReflex.followup(tap,picker,w,h,emptyMap(),crops){20.0})
        assertNotNull(BuiltInReflex.followup(tap,picker,w,h,mapOf("wheat" to 1),crops){20.0})
        assertNull(BuiltInReflex.followup(tap,picker,w,h,mapOf("wheat" to 0),crops){20.0})
        assertNull(BuiltInReflex.followup(tap,picker,w,h,mapOf("wheat" to 5),crops){1.0})
        assertNull(BuiltInReflex.followup(tap,picker.drop(1),w,h,mapOf("wheat" to 5),crops){20.0})
        val drag=BuiltInReflex.followup(tap,picker,w,h,mapOf("wheat" to 5),crops){20.0}!!
        assertEquals("DRAG",drag.gesture);assertEquals("wheat",drag.item);assertEquals(tap.box,drag.destination)
        assertTrue(TaskPolicy.permits(FarmTask.PLANT,drag,"crop",false))
        val planted=listOf(pattern(FieldState.PLANTED),o("crop-wheat-1",tile,ObjectKind.CROP,"wheat"))
        assertTrue(BuiltInReflex.verified(drag,planted,w,h,12.0))
        assertFalse(BuiltInReflex.verified(drag,planted,w,h,1.0))
        assertFalse(BuiltInReflex.verified(drag,emptyList(),w,h,20.0))
        assertFalse(BuiltInReflex.verified(drag,planted+picker,w,h,20.0))
    }
    @Test fun alreadyOpenSeedPickerRequiresPositiveStockAndExactEmptyTile() {
        val active=listOf(o("field-cell-first-empty",tile,ObjectKind.FIELD,state=FieldState.EMPTY),
            o("field-tool-seed",Region(250,320,180,140)),
            o("wheat",Region(300,370,60,60),ObjectKind.CROP,"wheat"))
        assertTrue(BuiltInReflex.resumePlant(active,w,h,emptyMap(),crops).isEmpty())
        assertTrue(BuiltInReflex.resumePlant(active,w,h,mapOf("wheat" to 0),crops).isEmpty())
        val plan=BuiltInReflex.resumePlant(active,w,h,mapOf("wheat" to 5),crops).single()
        assertEquals("DRAG",plan.gesture)
        assertEquals("wheat",plan.item)
        assertTrue(TaskPolicy.permits(FarmTask.PLANT,plan,"crop",false))
        assertTrue(BuiltInReflex.resumePlant(active.drop(1),w,h,mapOf("wheat" to 5),crops).isEmpty())
    }
    @Test fun stockContextAndTwoFramesAndNoAmbiguousNumbers() {
        val count=OcrCandidate("12",Region(160,315,25,15),0f,0f)
        val hud=OcrCandidate("999",Region(900,20,30,15),0f,0f)
        val read=VisualStock.read(picker,listOf(count,hud),w,h,crops)!!
        assertEquals(mapOf("wheat" to 12),read.counts)
        assertTrue(VisualStock.consensus(read,null).isEmpty())
        assertEquals(read.counts,VisualStock.consensus(read,read))
        assertTrue(VisualStock.consensus(read,read.copy(counts=mapOf("wheat" to 11))).isEmpty())
        assertNull(VisualStock.read(picker.drop(2),listOf(count),w,h,crops))
        assertNull(VisualStock.read(picker,listOf(count,count.copy(value="13")),w,h,crops))
        assertNull(VisualStock.read(picker,listOf(count.copy(value="12/50")),w,h,crops))
    }
    @Test fun harvestCannotUseUnidentifiedCropOrPickerContainer() {
        val ripe=listOf(pattern(FieldState.RIPE),o("field-cell-mature",tile,ObjectKind.FIELD,state=FieldState.RIPE))
        assertEquals("open field picker probe",BuiltInReflex.open(FarmTask.HARVEST,ripe,w,h,crops)?.expected)
        val tap=BuiltInReflex.open(FarmTask.HARVEST,ripe+o("crop-wheat-4",tile,ObjectKind.CROP,"wheat"),w,h,crops)!!
        val tools=listOf(o("field-cell-first-mature",tile,ObjectKind.FIELD,state=FieldState.RIPE),
            o("field-tool-foice",Region(100,200,240,260)))
        assertNull(BuiltInReflex.followup(tap,tools,w,h,emptyMap(),crops){20.0})
        val drag=BuiltInReflex.followup(tap,tools+o("harvest-tool",Region(140,250,80,80)),w,h,emptyMap(),crops){20.0}!!
        assertNotNull(BuiltInReflex.followup(tap,listOf(tools.first(),o("harvest-tool",Region(140,250,80,80))),w,h,emptyMap(),crops){20.0})
        assertNull(BuiltInReflex.followup(tap,listOf(o("harvest-tool",Region(140,250,80,80))),w,h,emptyMap(),crops){20.0})
        assertTrue(BuiltInReflex.verified(drag,opening,w,h,12.0))
        assertFalse(BuiltInReflex.verified(drag,ripe,w,h,12.0))
    }
}
