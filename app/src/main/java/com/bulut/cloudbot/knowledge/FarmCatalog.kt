package com.bulut.cloudbot.knowledge

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.bulut.cloudbot.vision.VisualReference
import java.io.File
import java.security.MessageDigest

data class CatalogItem(
    val id: String, val name: String, val kind: String, val machineId: String?,
    val level: Int?, val minutes: Int?, val recipeComplete: Boolean, val source: String,
    val maxPrice10: Int? = null, val batchOutput: Int? = null, val buildCoins: Int? = null,
    val unitPrice: Int? = null, val xpMin: Int? = null, val xpMax: Int? = null,
    val productionSeconds: Int? = null, val buildSeconds: Int? = null,
    val origin: String? = null, val reputationLevel: Int? = null, val wikiName: String? = null,
    val price10Source: String? = null, val footprint: String? = null,
    val masteredSeconds: Int? = null, val masterySource: String? = null,
    val batchSource: String? = null, val feedServings: Int? = null
) {
    val moduleId: String get() = if (kind == "machine") "catalog_machines" else "catalog_products"
    fun references(): List<VisualReference> = listOf("before","after").map {
        VisualReference(moduleId, "$id:$it")
    }
}
data class CatalogIngredient(val itemId: String, val quantity: Int, val source: String)

data class CatalogAcquisition(val optionGroup: Int, val itemId: String, val quantity: Int)
data class CatalogMachineInstance(val ordinal: Int, val level: Int, val cost: Int?)

data class CatalogDomainFact(val field: String, val value: String, val unit: String, val source: String)
data class CatalogDomain(val id: String, val category: String, val name: String,
    val level: Int?, val reputationLevel: Int?, val source: String, val facts: List<CatalogDomainFact>) {
    fun recognitionReferences(): List<VisualReference> =
        if (category in setOf("farm_animal","pet","sanctuary","tree_crop","town_building"))
            (1..3).map { VisualReference("scene_domain","$id:visual:$it") } else emptyList()
}

/** Compact immutable index; no network, no ongoing polling or image decoding. */
class FarmCatalog private constructor(
    val items: List<CatalogItem>,
    private val recipes: Map<String,List<CatalogIngredient>>,
    private val acquisition: Map<String,List<CatalogAcquisition>>,
    private val instances: Map<String,List<CatalogMachineInstance>>,
    val domains: List<CatalogDomain>
) {
    private val byId = items.associateBy { it.id }
    private val refById by lazy { (items.flatMap { it.references() } + domains.flatMap { it.recognitionReferences() }).associateBy { it.id } }
    private val refByModuleTopic by lazy { refById.values.associateBy { it.moduleId to it.topic } }
    fun item(id: String): CatalogItem? = byId[id]
    fun ingredients(id: String): List<CatalogIngredient> = recipes[id].orEmpty()
    /** Different option groups represent alternative acquisition methods, not required recipe inputs. */
    fun acquisitionRequirements(id: String): List<CatalogAcquisition> = acquisition[id].orEmpty()
    fun machineInstances(id: String): List<CatalogMachineInstance> = instances[id].orEmpty()
    /** Transitive dependency IDs, each once; includes raw prerequisites, not a production schedule. */
    fun dependencies(id: String): Set<String> {
        val result = linkedSetOf<String>()
        fun visit(key: String) {
            ingredients(key).forEach { if (result.add(it.itemId)) visit(it.itemId) }
        }
        visit(id)
        result.remove(id)
        return result
    }
    fun reference(id: String): VisualReference? = refById[id]
    fun reference(module: String, topic: String): VisualReference? = refByModuleTopic[module to topic]

    companion object {
        private fun android.database.Cursor.intOrNull(index: Int): Int? = if (isNull(index)) null else getInt(index)
        private const val ASSET = "knowledge/farm_catalog_v12.sqlite"
        private const val SHA256 = "6d9fa3f37daed8a0ea886cfa08a5a46a6492a8e6859267a2a7ca9067baa0d18d"
        private fun digest(file: File): String {
            val sha = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    sha.update(buffer,0,n)
                }
            }
            return sha.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
        }

        @Synchronized
        private fun database(context: Context): SQLiteDatabase {
            val file = File(context.noBackupFilesDir,"farm_catalog_v12.sqlite")
            if (!file.isFile || digest(file) != SHA256) {
                val staging = File.createTempFile("farm_catalog_", ".tmp", context.noBackupFilesDir)
                try {
                    context.assets.open(ASSET).use { input ->
                        staging.outputStream().use { output -> input.copyTo(output) }
                    }
                    check(digest(staging) == SHA256) { "Catalog checksum mismatch" }
                    check(staging.renameTo(file)) { "Catalog install failed" }
                } finally { staging.delete() }
            }
            return SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY)
        }

        fun load(context: Context): FarmCatalog {
            val items = mutableListOf<CatalogItem>()
            val recipes = mutableMapOf<String,MutableList<CatalogIngredient>>()
            val acquisition = mutableMapOf<String,MutableList<CatalogAcquisition>>()
            val instances = mutableMapOf<String,MutableList<CatalogMachineInstance>>()
            val domains = mutableListOf<CatalogDomain>()
            val domainFacts = mutableMapOf<String,MutableList<CatalogDomainFact>>()
            database(context).use { db ->
                check(db.version == 12)
                db.rawQuery("SELECT m.id,m.name,m.level,s.url,m.build_coins,m.build_seconds,m.xp,m.footprint FROM machine m JOIN source s ON s.id=m.source_id ORDER BY m.level,m.id",null).use { c ->
                    while (c.moveToNext()) items.add(CatalogItem(c.getString(0),c.getString(1),"machine",null,c.getInt(2),null,false,c.getString(3),buildCoins = c.intOrNull(4),
                        buildSeconds = c.intOrNull(5), xpMin = c.intOrNull(6), xpMax = c.intOrNull(6), footprint = c.getString(7)))
                }
                db.rawQuery("SELECT p.id,p.name,p.kind,p.machine_id,p.level,p.minutes,p.recipe_complete,s.url,p.price10,p.batch_output,p.unit_price,p.xp_min,p.xp_max,p.production_seconds,p.origin,p.reputation_level,p.wiki_name,t.url,p.mastered_seconds,u.url,v.url,p.feed_servings FROM product p JOIN source s ON s.id=p.source_id LEFT JOIN source t ON t.id=p.price10_source LEFT JOIN source u ON u.id=p.mastery_source LEFT JOIN source v ON v.id=p.batch_source ORDER BY p.level,p.id",null).use { c ->
                    while (c.moveToNext()) items.add(CatalogItem(c.getString(0),c.getString(1),c.getString(2),
                        if (c.isNull(3)) null else c.getString(3),
                        if (c.isNull(4)) null else c.getInt(4),
                        if (c.isNull(5)) null else c.getInt(5),c.getInt(6)==1,c.getString(7),
                        if (c.isNull(8)) null else c.getInt(8),
                        c.intOrNull(9), unitPrice = c.intOrNull(10), xpMin = c.intOrNull(11),
                        xpMax = c.intOrNull(12), productionSeconds = c.intOrNull(13), origin = c.getString(14),
                        reputationLevel = c.intOrNull(15), wikiName = c.getString(16), price10Source = c.getString(17), masteredSeconds = c.intOrNull(18),
                        masterySource = c.getString(19), batchSource = c.getString(20), feedServings = c.intOrNull(21)))
                }
                db.rawQuery("SELECT i.product_id,i.ingredient_id,i.quantity,s.url FROM ingredient i JOIN source s ON s.id=i.source_id ORDER BY i.product_id,i.ingredient_id",null).use { c ->
                    while (c.moveToNext()) recipes.getOrPut(c.getString(0)) { mutableListOf() }
                        .add(CatalogIngredient(c.getString(1),c.getInt(2),c.getString(3)))
                }
                db.rawQuery("SELECT product_id,option_group,item_id,quantity FROM acquisition_requirement ORDER BY product_id,option_group,item_id",null).use { c ->
                    while (c.moveToNext()) acquisition.getOrPut(c.getString(0)) { mutableListOf() }
                        .add(CatalogAcquisition(c.getInt(1),c.getString(2),c.getInt(3)))
                }
                db.rawQuery("SELECT machine_id,ordinal,level,cost FROM machine_instance ORDER BY machine_id,ordinal",null).use { c ->
                    while (c.moveToNext()) instances.getOrPut(c.getString(0)) { mutableListOf() }
                        .add(CatalogMachineInstance(c.getInt(1),c.getInt(2),c.intOrNull(3)))
                }
                db.rawQuery("SELECT f.entry_id,f.field,f.value,f.unit,s.url FROM domain_fact f JOIN source s ON s.id=f.source_id ORDER BY f.field",null).use { c ->
                    while (c.moveToNext()) domainFacts.getOrPut(c.getString(0)) { mutableListOf() }
                        .add(CatalogDomainFact(c.getString(1),c.getString(2),c.getString(3),c.getString(4)))
                }
                db.rawQuery("SELECT d.id,d.category,d.name,d.level,d.reputation_level,s.url FROM domain_entry d JOIN source s ON s.id=d.source_id ORDER BY d.category,d.level,d.name",null).use { c ->
                    while (c.moveToNext()) domains.add(CatalogDomain(c.getString(0),c.getString(1),c.getString(2),c.intOrNull(3),c.intOrNull(4),c.getString(5),domainFacts[c.getString(0)].orEmpty()))
                }
            }
            check(items.isNotEmpty() && items.map { it.id }.distinct().size == items.size)
            return FarmCatalog(items,recipes,acquisition,instances,domains)
        }

        /** Original diagnostic patterns. Never exposed as actionable VisualReferences. */
        @Synchronized
        fun calibration(context: Context, id: String): ByteArray? {
            database(context).use { db ->
                db.rawQuery("SELECT png FROM calibration WHERE id=? AND usage='calibration_only'",arrayOf(id)).use { c ->
                    return if (c.moveToFirst()) c.getBlob(0) else null
                }
            }
        }
    }
}

