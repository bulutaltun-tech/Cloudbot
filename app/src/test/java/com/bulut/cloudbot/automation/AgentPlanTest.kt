package com.bulut.cloudbot.automation

import com.bulut.cloudbot.capture.CaptureGeometry
import org.junit.Assert.*
import org.junit.Test

class AgentPlanTest {
    private val box=AgentBox(100,200,200,300)
    @Test fun normalizedBoundsAndStableConfirmation() {
        assertTrue(box.valid())
        assertFalse(AgentBox(-1,0,200,200).valid())
        assertFalse(AgentBox(100,100,900,900).valid())
        assertTrue(box.agrees(AgentBox(108,208,208,308)))
        assertFalse(box.agrees(AgentBox(500,200,600,300)))
        val g=CaptureGeometry(10,20,1000,500,1000,500)
        val p=AgentPlan(FarmGoal.HARVEST,"TAP",box,null,"","ripe crop","crop removed")
        val spec=p.spec(g)!!
        assertEquals(160f,spec.x,.01f)
        assertEquals(145f,spec.y,.01f)
        assertFalse(p.agrees(p.copy(goal=FarmGoal.SELL)))
        assertFalse(p.agrees(p.copy(box=AgentBox(500,200,600,300))))
    }
    @Test fun localPixelChangeGate() {
        assertEquals(0.0,AgentFingerprint.difference(intArrayOf(0xff00),intArrayOf(0xff00)),.001)
        assertEquals(255.0,AgentFingerprint.difference(intArrayOf(0),intArrayOf(0xffffff)),.001)
    }
    private val tap=AgentPlan(FarmGoal.HARVEST,"TAP",null,null,"","ripe crop","crop removed")
    private val drag=tap.copy(gesture="DRAG",destinationEvidence="empty field")
    @Test fun nativeGroundingShapesAndCoordinateAliases() {
        val inputs=listOf(
            """{"bbox_2d":[100,200,200,300]}""",
            """[{"bbox_2d":[100,200,200,300],"label":"ripe crop"}]""",
            """{"objects":[{"bbox_2d":[100,200,200,300]}]}""",
            """{"box":[100.0,200.0,200.0,300.0],"missing":false}""",
            """{"bbox":["100","200","200","300"]}""",
            "```json\n{\"bbox_2d\":[100,200,200,300]}\n```"
        )
        for(raw in inputs) {
            val result=tap.groundDetailed(raw)
            assertEquals(raw,GroundState.OK,result.state)
            assertEquals(box,result.plan?.box)
        }
    }
    @Test fun invalidAndAmbiguousGroundingNeverBecomeGestures() {
        val cases=mapOf(
            """{"missing":true}""" to GroundState.MISSING,
            """{"missing":"false","bbox_2d":[100,200,200,300]}""" to GroundState.INVALID_JSON,
            """{"label":"crop"}""" to GroundState.NO_BOX,
            """{"safe":false,"bbox_2d":[100,200,200,300]}""" to GroundState.UNSAFE,
            """{"label":"premium diamond","bbox_2d":[100,200,200,300]}""" to GroundState.UNSAFE,
            """{"bbox_2d":[100,200]}""" to GroundState.INVALID_BOX,
            """{"bbox_2d":[100.5,200,200,300]}""" to GroundState.INVALID_BOX,
            """{"bbox_2d":[-1,200,200,300]}""" to GroundState.INVALID_BOX,
            """{"bbox_2d":[100,200,104,300]}""" to GroundState.BOX_OUTSIDE_LIMITS,
            """{"bbox_2d":[100,200,800,900]}""" to GroundState.BOX_OUTSIDE_LIMITS,
            """{"bbox_2d":[100,200,200,300],"box":[500,200,600,300]}""" to GroundState.AMBIGUOUS,
            """[{"bbox_2d":[100,200,200,300]},{"bbox_2d":[500,200,600,300]}]""" to GroundState.AMBIGUOUS,
            """{"bbox_2d":[100,200,200,300],"destination":[500,200,600,300]}""" to GroundState.AMBIGUOUS,
            """{"bbox_2d":[100,200,200,300]} garbage""" to GroundState.INVALID_JSON
        )
        for((raw,state) in cases) {
            val result=tap.groundDetailed(raw)
            assertEquals(raw,state,result.state)
            assertNull(result.plan)
        }
    }
    @Test fun dragRequiresSeparateSafeDestinationAndIndependentAgreement() {
        val located=drag.ground("""{"source":{"bbox_2d":[100,200,200,300]},"destination":{"bbox_2d":[500,200,600,300]}}""")!!
        assertEquals(box,located.box)
        assertEquals(AgentBox(500,200,600,300),located.destination)
        assertNull(drag.ground("""{"bbox_2d":[100,200,200,300]}"""))
        assertEquals(GroundState.DRAG_TOO_SHORT,drag.groundDetailed("""{"bbox_2d":[100,200,200,300],"destination":[101,201,201,301]}""").state)
        val next=drag.ground("""{"bbox_2d":[105,205,205,305],"destination":[505,205,605,305]}""")!!
        assertTrue(located.agrees(next))
        assertFalse(located.agrees(next.copy(destination=AgentBox(700,200,800,300))))
        assertNotNull(next.spec(CaptureGeometry(0,0,2400,1080,2400,1080)))
    }
    @Test fun planningWithoutCoordinatesAndSafetyReasons() {
        val raw="""{"goal":"HARVEST","safe":true,"gesture":"TAP","item":"","evidence":"ripe wheat","expected":"wheat removed"}"""
        assertEquals(PlanState.OK,AgentPlan.parseDetailed(raw,false).state)
        assertEquals(PlanState.INVALID_BOX,AgentPlan.parseDetailed(raw,true).state)
        assertEquals(PlanState.UNSAFE,AgentPlan.parseDetailed(raw.replace("true","false"),false).state)
        val unsafe="""{"goal":"PLANT","safe":true,"gesture":"DRAG","item":"","evidence":"seed bag","expected":"seed planted","destinationEvidence":"premium diamond button"}"""
        assertEquals(PlanState.UNSAFE,AgentPlan.parseDetailed(unsafe,false).state)
        assertEquals(PlanState.WAIT,AgentPlan.parseDetailed("""{"goal":"WAIT"}""",false).state)
    }
    @Test fun catalogAliasesAndHarvestStep() {
        val aliases=AgentCatalogAliases(listOf(CatalogAlias("wheat",listOf("Wheat","Wheat crop")),CatalogAlias("corn",listOf("Corn")),CatalogAlias("shared1",listOf("Shared")),CatalogAlias("shared2",listOf("Shared"))))
        assertEquals("wheat",aliases.resolve("Wheat Crop"))
        assertEquals("wheat",aliases.resolve(" WHEAT "))
        assertNull(aliases.resolve("wheat invented"))
        assertNull(aliases.resolve("Shared"))
        val p=AgentPlan.parseDetailed("""{"goal":"Harvest","safe":true,"gesture":"tap","item":"Wheat Crop","evidence":"ripe wheat tile","expected":"crop harvested","region":"MID_LEFT"}""",false).plan!!
        assertEquals(FarmGoal.HARVEST,p.goal)
        assertEquals("Wheat Crop",p.item)
        assertEquals(AgentRegion.MID_LEFT,p.region)
        assertTrue(p.expected.contains("tool picker"))
        assertEquals(PlanState.INVALID_ITEM,AgentPlan.parseDetailed("""{"goal":"HARVEST","safe":true,"gesture":"TAP","item":42,"evidence":"ripe wheat","expected":"crop harvested"}""",false).state)
    }
    @Test fun wholeFarmRejectedButFocusedCoordinatesMapBack() {
        val full=tap.groundDetailed("""{"bbox_2d":[0,0,1000,1000]}""")
        assertEquals("TOO_LARGE",full.detail)
        assertNull(full.plan)
        assertEquals("[0.0,0.0,1000.0,1000.0]",full.rawSource)
        assertNull(TargetWindow.around(AgentBox(0,0,1000,1000)))
        val window=TargetWindow(170,240,430,550)
        val crop=window.pixels(1024,463)
        val raw="""{"bbox_2d":[454,38,854,582]}"""
        val focused=tap.groundDetailed(raw,crop)
        assertEquals(GroundState.OK,focused.state)
        assertNotNull(focused.plan?.spec(CaptureGeometry(0,0,1024,463,1024,463)))
        assertTrue(focused.box!!.x in 330.0..350.0)
        assertNull(tap.groundDetailed("""{"bbox_2d":[0,0,1000,1000]}""",crop).plan)
        assertNull(drag.groundDetailed(raw,crop).plan)
        val outside=tap.groundDetailed("""{"bbox_2d":[-12,100,1050,200]}""")
        assertEquals("OUT_OF_RANGE",outside.detail)
        assertEquals("[-12.0,100.0,1050.0,200.0]",outside.rawSource)
    }
    @Test fun smallTargetPhysicalSizeAndWheatEvidence() {
        val small=AgentBox(100,200,108,208)
        assertTrue(small.valid())
        assertNull(small.screen(CaptureGeometry(0,0,1000,500,1000,500)))
        assertNotNull(small.screen(CaptureGeometry(0,0,3000,1500,3000,1500)))
        assertTrue(WheatCue.supports(IntArray(25){0xffcf32}))
        assertFalse(WheatCue.supports(IntArray(25){0x5eaf37}))
        assertFalse(WheatCue.supports(IntArray(25){0xdedede}))
    }
    @Test fun schemaConstrainedPlanningAndTextTypes() {
        val schema=AgentResponseSchema.plan()
        assertEquals("object",schema.getString("type"))
        assertEquals("string",schema.getJSONObject("properties").getJSONObject("evidence").getString("type"))
        assertFalse(schema.getBoolean("additionalProperties"))
        val valid="""{"goal":"HARVEST","safe":true,"gesture":"TAP","item":"wheat","evidence":"a yellow wheat crop in the center of the field","expected":"open tool picker","region":"TOP_CENTER"}"""
        assertEquals(PlanState.OK,AgentPlan.parseDetailed(valid,false).state)
        assertEquals(PlanState.INVALID_EVIDENCE,AgentPlan.parseDetailed(valid.replace("\"a yellow wheat crop in the center of the field\"","{\"target\":\"wheat\"}"),false).state)
    }
    @Test fun modelSelectedRegionRefinementMapsBothObservations() {
        val window=AgentRegion.TOP_CENTER.window()
        val first=tap.groundDetailed("""{"bbox_2d":[354,554,454,700]}""",window.pixels(1024,463)).plan!!
        val refined=TargetWindow.around(first.box!!)!!
        assertEquals(TargetWindow(352,127,572,377),refined)
        val raw="""{"bbox_2d":[484,585,688,845]}"""
        val a=tap.groundDetailed(raw,refined.pixels(1024,463)).plan!!
        val b=tap.groundDetailed(raw,refined.pixels(1024,463)).plan!!
        assertTrue(a.agrees(b))
        assertTrue(a.box!!.x in 470.0..490.0)
        assertNotNull(a.spec(CaptureGeometry(0,0,1024,463,1024,463)))
    }
}
