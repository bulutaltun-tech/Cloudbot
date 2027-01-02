package com.bulut.cloudbot.vision

/** Explicit model semantics, separate from inventory identities. No invented catalog entries. */
internal data class RfSemantic(val label:SceneLabel,val state:FieldState?=null)
internal object RfSceneMapping {
    private val fields=mapOf("empty-field" to FieldState.EMPTY,"field-cell-empty" to FieldState.EMPTY,
        "field-cell-first-empty" to FieldState.EMPTY,"field-cell-mature" to FieldState.RIPE,
        "field-cell-first-mature" to FieldState.RIPE)
    private val controls=setOf("barn","silo","rss","house","truck","orderboard","chicken-coop","valley-sign",
        "friends-button","village-sign","derby","field-tool-seed","field-tool-foice","harvest-tool","close-button")
    fun resolve(name:String,lexicon:SceneLexicon):RfSemantic {
        fields[name]?.let { return RfSemantic(SceneLabel(ObjectKind.FIELD,"visual:"+name,name),it) }
        if(name in controls || name.startsWith("rss-") || name.endsWith("-button"))
            return RfSemantic(SceneLabel(ObjectKind.DETECTED_UNKNOWN,"visual:"+name,name))
        if(name.startsWith("crop-")) {
            val crop=lexicon.resolve(name.removePrefix("crop-").replace(Regex("-[0-9]+$"),""))
            if(crop?.kind==ObjectKind.CROP) {
                // Stage number alone is not maturity evidence.
                return RfSemantic(crop)
            }
        }
        return RfSemantic(lexicon.resolve(name) ?: SceneLabel(ObjectKind.DETECTED_UNKNOWN,"rfdetr:"+name,name))
    }
}
