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
}
