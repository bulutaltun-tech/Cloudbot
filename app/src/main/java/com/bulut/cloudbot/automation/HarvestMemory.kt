package com.bulut.cloudbot.automation

import android.content.Context
import com.bulut.cloudbot.vision.DebugSnapshot
import org.json.JSONArray
import org.json.JSONObject

/** Bounded local behavior memory. Only verified harvest transitions are retained;
 * a match is a hypothesis, never permission to dispatch a gesture. */
internal class HarvestMemory(context: Context) {
    private val prefs = context.getSharedPreferences("harvest_behavior_v1", Context.MODE_PRIVATE)
    private data class Sample(val item:String,val width:Int,val height:Int,val source:AgentBox,val crop:AgentBox,
                              val scene:IntArray,val tool:IntArray,val ripe:IntArray,val result:IntArray,val gone:IntArray,val afterScene:IntArray)
    private fun box(b:AgentBox)=JSONArray(listOf(b.x1,b.y1,b.x2,b.y2))
    private fun array(a:IntArray)=JSONArray(a.toList())
    private fun readBox(j:JSONArray)=AgentBox(j.getInt(0),j.getInt(1),j.getInt(2),j.getInt(3))
    private fun read(j:JSONArray,n:Int):IntArray {
        require(j.length()==n)
        return IntArray(n) { j.getInt(it) }
    }
    private fun decode(j:JSONObject)=Sample(j.getString("item"),j.getInt("w"),j.getInt("h"),
        readBox(j.getJSONArray("source")),readBox(j.getJSONArray("crop")),read(j.getJSONArray("scene"),576),
        read(j.getJSONArray("tool"),144),read(j.getJSONArray("ripe"),144),read(j.getJSONArray("result"),144),
        read(j.getJSONArray("gone"),144),read(j.getJSONArray("afterScene"),576))
    private fun encode(s:Sample)=JSONObject().put("item",s.item).put("w",s.width).put("h",s.height)
        .put("source",box(s.source)).put("crop",box(s.crop)).put("scene",array(s.scene))
        .put("tool",array(s.tool)).put("ripe",array(s.ripe)).put("result",array(s.result)).put("gone",array(s.gone)).put("afterScene",array(s.afterScene))
    private fun load():List<Sample> = runCatching {
        val a=JSONArray(prefs.getString("samples","[]") ?: "[]")
        (0 until minOf(a.length(),16)).mapNotNull { i -> runCatching { decode(a.getJSONObject(i)) }.getOrNull() }
            .filter { it.source.valid() && it.crop.valid() }
    }.getOrDefault(emptyList())
    private fun diff(a:IntArray,b:IntArray)=AgentFingerprint.difference(a,b)
    @Synchronized fun save(item:String,source:AgentBox,crop:AgentBox,before:DebugSnapshot,after:DebugSnapshot):Boolean {
        val g=before.geometry ?: return false
        if(g!=after.geometry || item.isBlank() || !source.valid() || !crop.valid() ||
            crop.x2-crop.x1>180 || crop.y2-crop.y1>220) return false
        val tool=AgentFingerprint.local(before.bitmap,source)
        val ripe=AgentFingerprint.local(before.bitmap,crop)
        val result=AgentFingerprint.local(after.bitmap,crop)
        val gone=AgentFingerprint.local(after.bitmap,source)
        if(!HarvestTransitionGate.distinct(source,crop,diff(tool,gone),diff(ripe,result))) return false
        val s=Sample(item,g.width,g.height,source,crop,AgentFingerprint.screen(before.bitmap),tool,ripe,result,gone,AgentFingerprint.screen(after.bitmap))
        val old=load().filterNot { it.item==item && it.source.agrees(source) && it.crop.agrees(crop) && diff(it.scene,s.scene)<4.0 }
        prefs.edit().putString("samples",JSONArray((listOf(s)+old).take(16).map(::encode)).toString()).apply()
        return true
    }
    private fun aspect(w:Int,h:Int,otherW:Int,otherH:Int)=w>0 && h>0 && otherW>0 && otherH>0 &&
        kotlin.math.abs(w.toDouble()/h/(otherW.toDouble()/otherH)-1.0)<=.04
    @Synchronized fun hasPickerExample(item:String,crop:AgentBox,frame:DebugSnapshot):Boolean {
        val g=frame.geometry ?: return false
        return load().any { it.item==item && aspect(it.width,it.height,g.width,g.height) && relativeBox(it.source,it.crop,crop)!=null }
    }
    /** Relocate a previously taught picker relative to a currently grounded crop.
     * Require independent local crop/tool fingerprints and a newly appeared tool. */
    @Synchronized fun picker(item:String,crop:AgentBox,preTap:DebugSnapshot,picker:DebugSnapshot):AgentBox? {
        val g=picker.geometry ?: return null
        if(g!=preTap.geometry) return null
        val ripe=AgentFingerprint.local(picker.bitmap,crop)
        val matches=load().mapNotNull { s ->
            if(s.item!=item || !aspect(s.width,s.height,g.width,g.height) || diff(s.ripe,ripe)>6.0)return@mapNotNull null
            val source=relativeBox(s.source,s.crop,crop) ?: return@mapNotNull null
            if(diff(s.tool,AgentFingerprint.local(picker.bitmap,source))>5.0 ||
                !PickerGate.valid(source,crop,diff(AgentFingerprint.local(preTap.bitmap,source),
                    AgentFingerprint.local(picker.bitmap,source))))return@mapNotNull null
            source
        }
        val first=matches.firstOrNull() ?: return null
        return first.takeIf { matches.all { m -> m.agrees(it) } }
    }
    @Synchronized fun verifies(item:String,source:AgentBox,crop:AgentBox,before:DebugSnapshot,after:DebugSnapshot):Boolean {
        val g=before.geometry ?: return false
        if(g!=after.geometry) return false
        val tool=AgentFingerprint.local(before.bitmap,source)
        val ripe=AgentFingerprint.local(before.bitmap,crop)
        val end=AgentFingerprint.local(after.bitmap,crop)
        val gone=AgentFingerprint.local(after.bitmap,source)
        if(!HarvestTransitionGate.distinct(source,crop,diff(tool,gone),diff(ripe,end))) return false
        return load().any { s -> s.item==item && aspect(s.width,s.height,g.width,g.height) &&
            relativeBox(s.source,s.crop,crop)?.agrees(source)==true &&
            diff(s.tool,tool)<=5.0 && diff(s.ripe,ripe)<=6.0 && diff(s.result,end)<=5.0 && diff(s.gone,gone)<=5.0 }
    }
    /** A failed execution retires the matching scene rather than repeatedly replaying it. */
    @Synchronized fun retire(item:String,source:AgentBox,crop:AgentBox,frame:DebugSnapshot) {
        val kept=load().filterNot { it.item==item && relativeBox(it.source,it.crop,crop)?.agrees(source)==true && diff(it.tool,AgentFingerprint.local(frame.bitmap,source))<=5.0 }
        prefs.edit().putString("samples",JSONArray(kept.map(::encode)).toString()).apply()
    }
}
