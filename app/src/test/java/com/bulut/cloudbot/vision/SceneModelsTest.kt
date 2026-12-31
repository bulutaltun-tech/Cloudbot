package com.bulut.cloudbot.vision

import com.bulut.cloudbot.capture.CaptureGeometry
import org.junit.Assert.*
import org.junit.Test

class SceneModelsTest {
    private val geometry = CaptureGeometry(10,20,2000,1000,1000,500)

    @Test fun exactCatalogLabelsDoNotInventIdentities() {
        val wheat = SceneLabel(ObjectKind.CROP,"wheat","Buğday")
        val cow = SceneLabel(ObjectKind.ANIMAL,"cow","Cow")
        val product = SceneLabel(ObjectKind.PRODUCT,"milk","Milk")
        val lexicon = SceneLexicon(listOf("wheat" to wheat,"Buğday" to wheat,"Cow" to cow,
            "milk" to product,"İnek" to cow,"cow" to product))
        assertEquals(wheat,lexicon.resolve("  WHEAT "))
        assertEquals(cow,lexicon.resolve("İNEK"))
        assertEquals(product,lexicon.resolve("Milk"))
        assertNull(lexicon.resolve("Cow")) // collision
        assertNull(lexicon.resolve("Wheat 15"))
        assertNull(lexicon.resolve("unknown player"))
    }

    @Test fun mappedCoordinatesAndInvalidInputs() {
        val obj = sceneObject(ObjectKind.MACHINE,"bakery","Bakery",Region(100,50,40,20),
            geometry,.95,ObjectEvidence.LOCAL_REFERENCE,1.22)!!
        assertEquals(250f,obj.screenX,.01f)
        assertEquals(140f,obj.screenY,.01f)
        assertEquals(1.22,obj.scale!!,.0001)
        assertNull(sceneObject(ObjectKind.FIELD,null,"Field",Region(990,10,40,20),
            geometry,.55,ObjectEvidence.FIELD_PATTERN))
        assertNull(sceneObject(ObjectKind.FIELD,null,"Field",Region(0,0,10,10),
            geometry,Double.NaN,ObjectEvidence.FIELD_PATTERN))
    }

    @Test fun fieldProposalsRequireACluster() {
        val cluster = listOf(Region(50,50,40,25),Region(90,50,40,25),Region(70,75,40,25))
        val isolated = Region(700,350,40,25)
        assertEquals(cluster,repeatedFieldPatches(cluster+isolated))
        assertTrue(repeatedFieldPatches(cluster.take(2)).isEmpty())
        assertTrue(repeatedFieldPatches(List(3) { cluster[0] }).isEmpty())
    }

    @Test fun scaleSearchAndRoundRobinAreBounded() {
        assertEquals(listOf(.65,.82,1.0,1.22,1.5),sceneScales(null,1000,500))
        assertTrue(sceneScales(ReferenceCalibration(1000,500),2000,1000).all { it in .5..2.0 })
        assertEquals(listOf(4,5,0,1),scenePage((0..5).toList(),4))
        assertEquals(listOf(1,0),scenePage(listOf(0,1),1))
        assertTrue(scenePage(emptyList<Int>(),0).isEmpty())
    }

    @Test fun conflictingReferencesWithholdIdentityButLabelsRemainSeparate() {
        fun candidate(id: String,x: Int,evidence: ObjectEvidence) = sceneObject(
            ObjectKind.ANIMAL,id,id,Region(x,50,40,30),geometry,.95,evidence)!!
        val a = candidate("cow",50,ObjectEvidence.LOCAL_REFERENCE)
        val b = candidate("pig",50,ObjectEvidence.LOCAL_REFERENCE)
        val c = candidate("cow",200,ObjectEvidence.LOCAL_REFERENCE)
        val label = candidate("cow",50,ObjectEvidence.CATALOG_LABEL)
        assertEquals(setOf(c,label),mergeScene(listOf(a,b,c,label)).toSet())
        assertEquals(listOf(a),mergeScene(listOf(a,a)))
    }
}
