package com.bulut.cloudbot.knowledge

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Separate from the immutable bundled catalog; app updates do not replace observations. */
class InventoryStore(context: Context) : SQLiteOpenHelper(context.applicationContext,"farm_inventory.sqlite",null,1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE observation (
            item_id TEXT PRIMARY KEY NOT NULL,
            amount INTEGER NOT NULL CHECK(amount BETWEEN 0 AND 1000000),
            observed_at INTEGER NOT NULL CHECK(observed_at>0),
            origin TEXT NOT NULL CHECK(origin='manual')
        )""".trimIndent())
    }
    override fun onUpgrade(db: SQLiteDatabase,oldVersion: Int,newVersion: Int) {
        // No prior inventory schema shipped. Never silently drop user observations.
        error("Unsupported inventory migration: $oldVersion to $newVersion")
    }
    fun save(item: CatalogItem, amount: Int, now: Long = System.currentTimeMillis()) {
        require(item.kind != "machine")
        val validated = InventoryObservation(item.id,amount,now)
        val values = ContentValues().apply {
            put("item_id",validated.itemId); put("amount",validated.amount)
            put("observed_at",validated.observedAt); put("origin","manual")
        }
        check(writableDatabase.insertWithOnConflict("observation",null,values,SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }
    fun forget(id: String) { writableDatabase.delete("observation","item_id=?",arrayOf(id)) }
    fun snapshot(): Map<String,InventoryObservation> {
        val result = linkedMapOf<String,InventoryObservation>()
        readableDatabase.rawQuery("SELECT item_id,amount,observed_at FROM observation",null).use { c ->
            while (c.moveToNext()) {
                val entry = InventoryObservation(c.getString(0),c.getInt(1),c.getLong(2))
                result[entry.itemId] = entry
            }
        }
        return result.toMap()
    }
}
