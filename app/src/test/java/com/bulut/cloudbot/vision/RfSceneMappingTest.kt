package com.bulut.cloudbot.vision

import org.junit.Assert.*
import org.junit.Test

class RfSceneMappingTest {
    private val wheat=SceneLabel(ObjectKind.CROP,"wheat","Buğday")
    private val popcorn=SceneLabel(ObjectKind.MACHINE,"popcorn_pot","Patlamış mısır makinesi")
    private val lexicon=SceneLexicon(listOf("wheat" to wheat,"popcorn_pot" to popcorn))
    @Test fun mappingSeparatesCatalogAndStructures() {
        assertEquals(popcorn,RfSceneMapping.resolve("popcorn-pot",lexicon).label)
        assertEquals(wheat,RfSceneMapping.resolve("crop-wheat-4",lexicon).label)
        assertNull(RfSceneMapping.resolve("crop-wheat-4",lexicon).state)
        assertEquals(FieldState.EMPTY,RfSceneMapping.resolve("empty-field",lexicon).state)
        assertEquals("visual:field-cell-first-empty",RfSceneMapping.resolve("field-cell-first-empty",lexicon).label.id)
        assertEquals("visual:field-tool-foice",RfSceneMapping.resolve("field-tool-foice",lexicon).label.id)
        assertEquals("visual:harvest-tool",RfSceneMapping.resolve("harvest-tool",lexicon).label.id)
        assertEquals("visual:village-sign",RfSceneMapping.resolve("village-sign",lexicon).label.id)
        assertEquals("visual:derby",RfSceneMapping.resolve("derby",lexicon).label.id)
        assertEquals("visual:rss",RfSceneMapping.resolve("rss",lexicon).label.id)
        assertEquals("visual:barn",RfSceneMapping.resolve("barn",lexicon).label.id)
        assertEquals("visual:field-tool-seed",RfSceneMapping.resolve("field-tool-seed",lexicon).label.id)
        assertEquals("rfdetr:unknown-decoration",RfSceneMapping.resolve("unknown-decoration",lexicon).label.id)
    }
    @Test fun normalizeDoesNotResolveAmbiguousAliases() {
        val other=SceneLabel(ObjectKind.PRODUCT,"other","other")
        val ambiguous=SceneLexicon(listOf("popcorn_pot" to popcorn,"popcorn-pot" to other))
        assertNull(ambiguous.resolve("popcorn pot"))
    }
}
