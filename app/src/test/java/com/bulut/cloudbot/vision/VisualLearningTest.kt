package com.bulut.cloudbot.vision

import com.bulut.cloudbot.automation.AgentBox
import org.junit.Assert.*
import org.junit.Test

class VisualLearningTest {
    private val wheat=LearningLabel("wheat","Buğday")
    private val positive=LearnedExample(wheat,LearningState.RIPE,false,"a".repeat(64))
    private val negative=LearnedExample(wheat,LearningState.RIPE,true,"b".repeat(64))
    private val flower=LearnedExample(LearningLabel("local_decor_flower","Çiçek"),LearningState.OTHER,false,"c".repeat(64))
    private val target=Region(100,100,40,40)
    private fun observation(example:LearnedExample,region:Region=target,score:Double=.98,
                            evidence:ObjectEvidence=ObjectEvidence.LOCAL_REFERENCE)=
        SceneObject(ObjectKind.CROP,example.label.id,example.label.name,region,120f,120f,score,evidence,
            referenceId=example.reference.id)

    @Test fun cropUsesSameNormalizedBoundsAndRejectsInvalidRegion() {
        assertEquals(Region(144,130,72,33), learningRegion(AgentBox(100,200,150,250),1440,650))
        assertNull(learningRegion(AgentBox(0,0,1000,1000),1440,650))
        assertNull(learningRegion(AgentBox(100,100,102,102),1440,650))
    }
    @Test fun onlyStrongMatchingEvidenceAvoidsReviewAndStateMatters() {
        assertEquals(LearningMatch.APPROVED,learningMatch(listOf(positive),listOf(observation(positive)),"wheat",LearningState.RIPE,target))
        assertEquals(LearningMatch.UNKNOWN,learningMatch(listOf(positive),listOf(observation(positive,score=.95)),"wheat",LearningState.RIPE,target))
        assertEquals(LearningMatch.UNKNOWN,learningMatch(listOf(positive),listOf(observation(positive,Region(200,200,40,40))),"wheat",LearningState.RIPE,target))
        assertEquals(LearningMatch.UNKNOWN,learningMatch(listOf(positive),listOf(observation(positive)),"wheat",LearningState.GROWING,target))
        assertEquals(LearningMatch.UNKNOWN,learningMatch(listOf(positive),listOf(observation(positive,evidence=ObjectEvidence.CATALOG_LABEL)),"wheat",LearningState.RIPE,target))
    }
    @Test fun negativeAndCorrectedIdentityVetoCandidate() {
        assertEquals(LearningMatch.NEGATIVE,learningMatch(listOf(positive,negative),listOf(observation(positive),observation(negative)),"wheat",LearningState.RIPE,target))
        assertEquals(LearningMatch.NEGATIVE,learningMatch(listOf(flower),listOf(observation(flower)),"wheat",LearningState.RIPE,target))
        assertEquals(LearningMatch.APPROVED,learningMatch(listOf(positive),emptyList(),"wheat",LearningState.RIPE,target,positive.digest))
        assertEquals(LearningMatch.NEGATIVE,learningMatch(listOf(negative),emptyList(),"wheat",LearningState.RIPE,target,negative.digest))
        assertNotEquals(positive.reference.id,negative.reference.id)
    }
    @Test fun negativeEvidenceSurvivesSceneMerge() {
        val pos=observation(positive)
        val neg=observation(negative).copy(id=NEGATIVE_PREFIX+"wheat")
        assertEquals(setOf(pos,neg),mergeScene(listOf(pos,neg)).toSet())
    }
}
