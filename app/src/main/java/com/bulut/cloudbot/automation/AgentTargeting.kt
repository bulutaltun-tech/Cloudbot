package com.bulut.cloudbot.automation

import java.text.Normalizer
import java.util.Locale

internal data class CatalogAlias(val id:String,val names:List<String>)
internal class AgentCatalogAliases(entries:List<CatalogAlias>) {
    private fun key(s:String)=Normalizer.normalize(s.trim(),Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(Regex("[_\\-\\s]+")," ")
    private val ids=entries.map { it.id }.toSet()
    private val names=entries.flatMap { e -> (e.names+e.id).map { key(it) to e.id } }.groupBy({ it.first },{ it.second }).mapValues { it.value.distinct() }
    fun resolve(value:String):String? = if(value.isBlank()) "" else if(value in ids) value else names[key(value)]?.singleOrNull()
}
internal object WheatCue {
    fun golden(rgb:Int):Boolean {
        val r=rgb ushr 16 and 255;val g=rgb ushr 8 and 255;val b=rgb and 255
        return r>=125 && g>=85 && r>=g*.95 && g>b*1.45 && r-b>=55 && g-b>=30
    }
    fun supports(samples:IntArray):Boolean = samples.isNotEmpty() && samples.count(::golden)*100>=samples.size*55
}
