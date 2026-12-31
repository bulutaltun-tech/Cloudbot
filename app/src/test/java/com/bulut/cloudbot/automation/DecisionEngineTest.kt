package com.bulut.cloudbot.automation

import com.bulut.cloudbot.vision.Region
import com.bulut.cloudbot.vision.VisionMatch
import org.junit.Assert.*
import org.junit.Test

class DecisionEngineTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)
    private val d = "d".repeat(64)
    private val rule = VisualRule(a,b)
    private val match = VisionMatch(Region(20,20,40,40),.98,.98,1.0,40f,40f)
    private val engine = DecisionEngine()
    private fun choose(state: ScreenState) = engine.choose(listOf(rule),state) { Experience() }
    @Test fun onlyKnownPreconditionWithAbsentOutcomeCanAct() {
        assertEquals(rule,choose(ScreenState(mapOf(a to match,b to null),1000)))
        assertNull(choose(ScreenState(mapOf(a to match),1000)))
        assertNull(choose(ScreenState(mapOf(a to match,b to match),1000)))
        assertNull(choose(ScreenState(mapOf(a to match.copy(hsvScore=.5),b to null),1000)))
        assertNull(choose(ScreenState(mapOf(a to null,b to null),1000)))
    }
    @Test fun automatedTargetMustRemainStableOnAnotherFrame() {
        val before=ScreenState(mapOf(a to match,b to null),1000)
        assertEquals(match,engine.stableTrigger(rule,before,before.copy(capturedAt=1800)))
        assertNull(engine.stableTrigger(rule,before,before))
        assertNull(engine.stableTrigger(rule,before,ScreenState(mapOf(a to match,b to match),1800)))
        assertNull(engine.stableTrigger(rule,before,ScreenState(mapOf(a to match.copy(screenX=55f),b to null),1800)))
        assertNull(engine.stableTrigger(rule,before,ScreenState(mapOf(a to match.copy(shapeScore=.93),b to null),1800)))
    }
    @Test fun verificationRequiresBothTransitionConditions() {
        assertTrue(engine.verified(rule,ScreenState(mapOf(a to null,b to match),1200)))
        assertFalse(engine.verified(rule,ScreenState(mapOf(a to match,b to match),1200)))
        assertFalse(engine.verified(rule,ScreenState(mapOf(b to match),1200)))
        assertFalse(engine.verified(rule,ScreenState(mapOf(a to null,b to null),1200)))
    }
    @Test fun rankerCannotBypassPreconditionAndInvalidScoresAreIgnored() {
        val other = VisualRule(c,d,5)
        val state = ScreenState(mapOf(a to match,b to null,c to null,d to null),1000)
        val ai = DecisionEngine(RuleRanker { r,_,_ -> if (r == other) 1000.0 else 1.0 })
        assertEquals(rule,ai.choose(listOf(rule,other),state) { Experience() })
        assertNull(DecisionEngine(RuleRanker { _,_,_ -> Double.NaN }).choose(listOf(rule),state) { Experience() })
    }
    @Test fun recoveryRejectsOldOrFutureObservations() {
        assertTrue(RecoveryPolicy.fresh(1000,1000))
        assertFalse(RecoveryPolicy.fresh(1000,1001))
        assertFalse(RecoveryPolicy.fresh(5000,1000))
    }
    @Test(expected=IllegalArgumentException::class) fun sameMarkerCannotVerifyItself() { VisualRule(a,a) }
}
