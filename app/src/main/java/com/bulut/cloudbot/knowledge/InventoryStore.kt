package com.bulut.cloudbot.knowledge

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Separate from the immutable bundled catalog; app updates do not replace observations. */
class InventoryStore(context: Context) : SQLiteOpenHelper(context.applicationContext,"farm_inventory.sqlite",null,2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE observation (
            item_id TEXT PRIMARY KEY NOT NULL,
            amount INTEGER NOT NULL CHECK(amount BETWEEN 0 AND 1000000),
            observed_at INTEGER NOT NULL CHECK(observed_at>0),
            origin TEXT NOT NULL CHECK(origin='manual')
        )""".trimIndent())
        createVisual(db)
    }
    private fun createVisual(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE visual_observation (item_id TEXT PRIMARY KEY NOT NULL, amount INTEGER NOT NULL CHECK(amount BETWEEN 0 AND 1000000), observed_at INTEGER NOT NULL CHECK(observed_at>0))")
    }
    override fun onUpgrade(db: SQLiteDatabase,oldVersion: Int,newVersion: Int) {
        if(oldVersion==1 && newVersion==2) { createVisual(db);return }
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
    internal fun saveVisual(item:CatalogItem,amount:Int,now:Long) {
        require(item.kind!="machine")
        val o=InventoryObservation(item.id,amount,now)
        val values=ContentValues().apply { put("item_id",o.itemId);put("amount",o.amount);put("observed_at",o.observedAt) }
        check(writableDatabase.insertWithOnConflict("visual_observation",null,values,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
    }
    internal fun invalidateAllVisual() { writableDatabase.delete("visual_observation",null,null) }
    internal fun invalidateVisual(id:String) { writableDatabase.delete("visual_observation","item_id=?",arrayOf(id)) }
    fun forget(id: String) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.delete("observation","item_id=?",arrayOf(id))
            db.delete("visual_observation","item_id=?",arrayOf(id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    internal fun freshVisual(now:Long):Map<String,Int> {
        val result=linkedMapOf<String,Int>()
        readableDatabase.rawQuery("SELECT item_id,amount,observed_at FROM visual_observation",null).use { c ->
            while(c.moveToNext()) if(now-c.getLong(2) in 0..InventoryAssessment.MAX_AGE_MS) result[c.getString(0)]=c.getInt(1)
        }
        return result
    }
    fun snapshot(): Map<String,InventoryObservation> {
        val result = linkedMapOf<String,InventoryObservation>()
        readableDatabase.rawQuery("SELECT item_id,amount,observed_at FROM observation",null).use { c ->
            while (c.moveToNext()) {
                val entry = InventoryObservation(c.getString(0),c.getInt(1),c.getLong(2))
                result[entry.itemId] = entry
            }
        }
        readableDatabase.rawQuery("SELECT item_id,amount,observed_at FROM visual_observation",null).use { c ->
            while(c.moveToNext()) {
                val entry=InventoryObservation(c.getString(0),c.getInt(1),c.getLong(2))
                if(entry.observedAt>(result[entry.itemId]?.observedAt ?: 0L))result[entry.itemId]=entry
            }
        }
        return result.toMap()
    }
}
