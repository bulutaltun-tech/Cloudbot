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
    data class Index(val lexicon: SceneLexicon,val references: List<ReferenceEntry>,val learned: List<LearnedExample> = emptyList())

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
        for (domain in catalog.domains.filter { it.category in setOf("tree_crop","town_building","farm_animal","pet","sanctuary") }) {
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
            aliases.add(domain.id to label)
            animals[domain.id.removePrefix("farm_animal_")]?.let { aliases.add(it to label) }
        }
        for (name in listOf("Tarla","Field")) aliases.add(name to SceneLabel(ObjectKind.FIELD,"field","Tarla"))
        for (name in listOf("Silo","Barn","Ambar","Depo")) {
            val id=if(name=="Silo") "silo" else "barn"
            aliases.add(name to SceneLabel(ObjectKind.DETECTED_UNKNOWN,"visual:stock-header:"+id,name))
        }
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
        val examples = app.visualLearning.examples()
        val learned = examples.map { e ->
            val item = catalog.item(e.label.id)
            val domain = catalog.domains.firstOrNull { it.id == e.label.id }
            val type = if (item != null) kind(item) else when(domain?.category) {
                "tree_crop" -> ObjectKind.CROP
                "town_building" -> ObjectKind.MACHINE
                "farm_animal","pet","sanctuary" -> ObjectKind.ANIMAL
                else -> ObjectKind.PRODUCT
            }
            val label = SceneLabel(type,if(e.negative) NEGATIVE_PREFIX+e.label.id else e.label.id,
                if(e.negative) "NOT "+e.label.name else e.label.name+" ("+e.state.name+")")
            ReferenceEntry(label,e.reference)
        }
        // Most recent approvals first; old manual references remain available in rotation.
        return Index(SceneLexicon(aliases),(learned+refs.sortedBy { it.reference.id }).distinctBy { it.reference.id },examples)
    }
}

