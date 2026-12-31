package com.bulut.cloudbot.vision

import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.knowledge.CatalogItem

/** Reads the existing v12 catalog and the user's existing reference library; never writes either. */
object SceneCatalog {
    private fun kind(item: CatalogItem) = when (item.kind) {
        "machine" -> ObjectKind.MACHINE
        "crop" -> ObjectKind.CROP
        else -> ObjectKind.PRODUCT
    }

    data class ReferenceEntry(val label: SceneLabel,val reference: VisualReference)
    data class Index(val lexicon: SceneLexicon,val references: List<ReferenceEntry>)

    /** Called on the reference worker, never on the accessibility callback. */
    fun index(app: CloudBotApplication): Index {
        val aliases = mutableListOf<Pair<String,SceneLabel>>()
        val refs = mutableListOf<ReferenceEntry>()
        val catalog = app.farmCatalog ?: error("Scene catalog unavailable")
        for (item in catalog.items) {
            val label = SceneLabel(kind(item),item.id,item.name)
            listOfNotNull(item.name,item.id,item.wikiName).forEach { aliases.add(it to label) }
            item.references().filter { app.visualReferences.has(it) }.forEach { ref ->
                val state = if (ref.topic.endsWith(":before")) "önce" else "sonra"
                refs.add(ReferenceEntry(label.copy(name=item.name+" ("+state+")"),ref))
            }
        }
        val animals = mapOf(
            "chicken" to "Tavuk","cow" to "İnek","pig" to "Domuz","sheep" to "Koyun",
            "lamb" to "Kuzu","goat" to "Keçi","honey_bee" to "Bal arısı",
            "duck" to "Ördek","squirrel" to "Sincap","lobster" to "Istakoz"
        )
        for (domain in catalog.domains.filter { it.recognitionReferences().isNotEmpty() }) {
            val kind = when (domain.category) {
                "tree_crop" -> ObjectKind.CROP
                "town_building" -> ObjectKind.MACHINE
                else -> ObjectKind.ANIMAL
            }
            val label = SceneLabel(kind,domain.id,domain.name)
            domain.recognitionReferences().filter { app.visualReferences.has(it) }.forEach { ref ->
                refs.add(ReferenceEntry(label,ref))
            }
            aliases.add(domain.name to label)
            animals[domain.id.removePrefix("farm_animal_")]?.let { aliases.add(it to label) }
        }
        for (name in listOf("Tarla","Field")) aliases.add(name to SceneLabel(ObjectKind.FIELD,"field","Tarla"))
        val modules = mapOf("crops" to ObjectKind.FIELD,"orchard" to ObjectKind.CROP,
            "farm_animals" to ObjectKind.ANIMAL,"pets" to ObjectKind.ANIMAL,
            "sanctuary" to ObjectKind.ANIMAL,"feed" to ObjectKind.MACHINE,"production" to ObjectKind.MACHINE)
        app.farmKnowledge?.modules?.forEach { module ->
            val kind = modules[module.id] ?: return@forEach
            module.mechanics.forEach { topic ->
                val ref = VisualReference(module.id,topic)
                if (app.visualReferences.has(ref)) {
                    // A user-labeled module reference is not a species or product identification.
                    refs.add(ReferenceEntry(SceneLabel(kind,ref.id,topic),ref))
                }
            }
        }
        return Index(SceneLexicon(aliases),refs.distinctBy { it.reference.id }.sortedBy { it.reference.id })
    }
}

