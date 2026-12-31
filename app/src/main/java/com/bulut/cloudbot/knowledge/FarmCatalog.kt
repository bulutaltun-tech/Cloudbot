package com.bulut.cloudbot.knowledge

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.bulut.cloudbot.vision.VisualReference
import java.io.File
import java.security.MessageDigest

data class CatalogItem(
    val id: String, val name: String, val kind: String, val machineId: String?,
    val level: Int?, val minutes: Int?, val recipeComplete: Boolean, val source: String
) {
    val moduleId: String get() = if (kind == "machine") "catalog_machines" else "catalog_products"
    fun references(): List<VisualReference> = listOf("before","after").map {
        VisualReference(moduleId, "$id:$it")
    }
}
data class CatalogIngredient(val itemId: String, val quantity: Int, val source: String)

/** Compact immutable index; no network, no ongoing polling or image decoding. */
class FarmCatalog private constructor(
    val items: List<CatalogItem>,
    private val recipes: Map<String,List<CatalogIngredient>>
) {
    private val byId = items.associateBy { it.id }
    private val refById by lazy { items.flatMap { it.references() }.associateBy { it.id } }
    private val refByModuleTopic by lazy { refById.values.associateBy { it.moduleId to it.topic } }
    fun item(id: String): CatalogItem? = byId[id]
    fun ingredients(id: String): List<CatalogIngredient> = recipes[id].orEmpty()
    fun reference(id: String): VisualReference? = refById[id]
    fun reference(module: String, topic: String): VisualReference? = refByModuleTopic[module to topic]

    companion object {
        private const val ASSET = "knowledge/farm_catalog_v1.sqlite"
        private const val SHA256 = "c88fb9ffec9952fad7e2f70c4d69c3bf8f148d339f219358697841ba3b74214f"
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

        private fun database(context: Context): SQLiteDatabase {
            val file = File(context.noBackupFilesDir,"farm_catalog_v1.sqlite")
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
            database(context).use { db ->
                check(db.version == 1)
                db.rawQuery("SELECT m.id,m.name,m.level,s.url FROM machine m JOIN source s ON s.id=m.source_id ORDER BY m.level,m.id",null).use { c ->
                    while (c.moveToNext()) items.add(CatalogItem(c.getString(0),c.getString(1),"machine",null,c.getInt(2),null,false,c.getString(3)))
                }
                db.rawQuery("SELECT p.id,p.name,p.kind,p.machine_id,p.level,p.minutes,p.recipe_complete,s.url FROM product p JOIN source s ON s.id=p.source_id ORDER BY p.level,p.id",null).use { c ->
                    while (c.moveToNext()) items.add(CatalogItem(c.getString(0),c.getString(1),c.getString(2),
                        if (c.isNull(3)) null else c.getString(3),
                        if (c.isNull(4)) null else c.getInt(4),
                        if (c.isNull(5)) null else c.getInt(5),c.getInt(6)==1,c.getString(7)))
                }
                db.rawQuery("SELECT i.product_id,i.ingredient_id,i.quantity,s.url FROM ingredient i JOIN source s ON s.id=i.source_id ORDER BY i.product_id,i.ingredient_id",null).use { c ->
                    while (c.moveToNext()) recipes.getOrPut(c.getString(0)) { mutableListOf() }
                        .add(CatalogIngredient(c.getString(1),c.getInt(2),c.getString(3)))
                }
            }
            check(items.isNotEmpty() && items.map { it.id }.distinct().size == items.size)
            return FarmCatalog(items,recipes)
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
