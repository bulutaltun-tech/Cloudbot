package com.bulut.cloudbot.automation

import android.content.Context
import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.vision.VisualReference
import org.json.JSONArray
import org.json.JSONObject

/** User-defined local rules, catalog-validated references and bounded outcome counters.
 * No screenshots, coordinates, package history, credentials or unverified recipes are persisted.
 */
class AutomationKnowledge(private val app: CloudBotApplication) {
    private val prefs = app.getSharedPreferences("automation_rules",Context.MODE_PRIVATE)
    fun reference(id: String): VisualReference? =
        app.farmKnowledge?.modules?.asSequence()?.flatMap { m ->
            m.mechanics.asSequence().map { VisualReference(m.id,it) }
        }?.firstOrNull { it.id == id && app.visualReferences.has(it) }

    fun rules(): List<VisualRule> {
        val rows = JSONArray(prefs.getString("rules","[]") ?: "[]")
        require(rows.length() <= RecoveryPolicy.MAX_RULES)
        return (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            VisualRule(row.getString("trigger"),row.getString("outcome"),row.getInt("priority"))
        }.distinctBy { it.id }
    }
    fun pending(): String? = prefs.getString("trigger",null)
    fun selectTrigger(ref: VisualReference) {
        require(reference(ref.id) != null)
        prefs.edit().putString("trigger",ref.id).apply()
    }
    fun saveOutcome(ref: VisualReference) {
        val trigger = pending() ?: error("Select trigger first")
        require(reference(trigger) != null && reference(ref.id) != null)
        val rule = VisualRule(trigger,ref.id)
        val previous = rules().filterNot { it.trigger == trigger }
        require(previous.size < RecoveryPolicy.MAX_RULES)
        val rows = JSONArray()
        (previous + rule).forEach { r ->
            rows.put(JSONObject().put("trigger",r.trigger).put("outcome",r.outcome).put("priority",r.priority))
        }
        val edit = prefs.edit().putString("rules",rows.toString()).remove("trigger")
        val retained = (previous + rule).map { it.id }.toSet()
        prefs.all.keys.filter { (it.startsWith("ok:") || it.startsWith("fail:")) &&
            it.substringAfter(':') !in retained }.forEach { edit.remove(it) }
        edit.apply()
    }
    fun clearRules() { prefs.edit().clear().apply() }
    fun experience(id: String) = Experience(prefs.getInt("ok:$id",0),prefs.getInt("fail:$id",0))
    fun record(id: String, verified: Boolean) {
        val key = (if (verified) "ok:" else "fail:") + id
        prefs.edit().putInt(key,(prefs.getInt(key,0).coerceIn(0,9999)+1).coerceAtMost(10000)).apply()
    }
}
