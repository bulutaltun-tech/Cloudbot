package com.bulut.cloudbot.knowledge

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object FarmKnowledgeLoader {
    private const val ASSET = "knowledge/farm_mechanics.json"

    fun load(context: Context): FarmKnowledge {
        val root = context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText())
        }
        require(root.getInt("schemaVersion") == 1)
        val sourceJson = root.getJSONObject("sources")
        val sources = sourceJson.keys().asSequence().associateWith { sourceJson.getString(it) }
        val modules = root.getJSONArray("modules")
        val entries = List(modules.length()) { index ->
            val item = modules.getJSONObject(index)
            FarmModule(
                id = item.getString("id"),
                title = item.getString("title"),
                area = item.getString("area"),
                minFarmLevel = if (item.isNull("minFarmLevel")) null else item.getInt("minFarmLevel"),
                requires = item.getJSONArray("requires").strings(),
                seasonal = item.getBoolean("seasonal"),
                sourceIds = item.getJSONArray("sourceIds").strings(),
                mechanics = item.getJSONArray("mechanics").strings(),
                observations = item.getJSONArray("observations").strings()
            )
        }
        return FarmKnowledge(root.getString("reviewedOn"), sources, entries)
    }

    private fun JSONArray.strings(): List<String> = List(length()) { getString(it) }
}
