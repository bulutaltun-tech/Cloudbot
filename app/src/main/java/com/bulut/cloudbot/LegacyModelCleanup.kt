package com.bulut.cloudbot

import android.content.Context
import java.io.File

/** Only the former app-owned weights and partials, never the catalog, YOLO or teaching data. */
internal object LegacyModelCleanup {
    private const val directory="qwen3vl-52d6c8ffea26cc873ac5ad116f8631268d7eb503"
    private val names=listOf("Qwen3VL-2B-Instruct-Q4_K_M.gguf","mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf")
    fun removeWeights(files:File):Boolean {
        val dir=File(files,directory)
        if(!dir.exists())return true
        if(dir.canonicalFile.parentFile!=files.canonicalFile || dir.canonicalFile.name!=directory)return false
        var ok=true
        for(name in names.flatMap { listOf(it,it+".part") }) {
            val file=File(dir,name)
            if(file.exists() && (file.canonicalFile.parentFile!=dir.canonicalFile || !file.isFile || !file.delete()))ok=false
        }
        if(ok && dir.list()?.isEmpty()==true)dir.delete()
        return ok
    }
    fun run(context:Context) {
        // Preserve performance history; all actual behavior samples live in separate, untouched stores.
        runCatching {
            val old=context.getSharedPreferences("qwen_agent_history",Context.MODE_PRIVATE)
            val current=context.getSharedPreferences("reflex_agent_history",Context.MODE_PRIVATE)
            val editor=current.edit()
            for((key,value) in old.all) if(value is Int && !current.contains(key))editor.putInt(key,value)
            if(editor.commit())old.edit().clear().apply()
            val transfer=context.getSharedPreferences("cloudbot_transfer",Context.MODE_PRIVATE)
            if(transfer.getString("kind",null)=="model") {
                transfer.edit().remove("kind").remove("status").apply()
                context.getSystemService(android.app.NotificationManager::class.java)?.cancel(72)
            }
            check(removeWeights(context.filesDir)) { "Retired model cleanup incomplete" }
        }.onFailure {
            (context as? CloudBotApplication)?.errors?.record(com.bulut.cloudbot.diagnostics.ErrorCode.LEGACY_MODEL_FAILED,it)
        }
    }
}
