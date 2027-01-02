package com.bulut.cloudbot

import android.app.Application
import android.os.Process
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorJournal
import kotlin.system.exitProcess
import com.bulut.cloudbot.knowledge.FarmKnowledge
import com.bulut.cloudbot.knowledge.FarmKnowledgeLoader
import com.bulut.cloudbot.knowledge.FarmCatalog
import com.bulut.cloudbot.vision.VisualReference
import com.bulut.cloudbot.vision.VisualReferenceStore

class CloudBotApplication : Application() {
    lateinit var errors: ErrorJournal
        private set

    val farmKnowledge: FarmKnowledge? by lazy {
        try {
            FarmKnowledgeLoader.load(this)
        } catch (e: Exception) {
            errors.record(ErrorCode.KNOWLEDGE_FAILED, e)
            null
        }
    }

    private val referencesDelegate = lazy { VisualReferenceStore(this) }
    val visualReferences by referencesDelegate
    val visualLearning by lazy { com.bulut.cloudbot.vision.VisualLearning(this,visualReferences) }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if(::errors.isInitialized) errors.recordAgent("RESOURCE","reason=TRIM_MEMORY level=$level")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            if(referencesDelegate.isInitialized()) visualReferences.clearCache()
            if(detectorDelegate.isInitialized()) detectorVision.release()
        }
    }

    val farmCatalog: FarmCatalog? by lazy {
        try { FarmCatalog.load(this) }
        catch (e: Exception) { errors.record(ErrorCode.KNOWLEDGE_FAILED,e); null }
    }

    internal val taskBehavior by lazy { com.bulut.cloudbot.automation.TaskBehaviorMemory(this) }
    internal val harvestMemory by lazy { com.bulut.cloudbot.automation.HarvestMemory(this) }

    val inventory by lazy { com.bulut.cloudbot.knowledge.InventoryStore(this) }

    fun knownReference(moduleId: String, topic: String): VisualReference? {
        if (moduleId == "catalog_products" || moduleId == "catalog_machines")
            return farmCatalog?.reference(moduleId,topic)
        val module = farmKnowledge?.module(moduleId) ?: return null
        return if (topic in module.mechanics) VisualReference(moduleId,topic) else null
    }

    fun reference(id: String): VisualReference? {
        val existing = farmKnowledge?.modules?.asSequence()?.flatMap { module ->
            module.mechanics.asSequence().map { VisualReference(module.id,it) }
        }?.firstOrNull { it.id == id }
        return (existing ?: farmCatalog?.reference(id))?.takeIf { visualReferences.has(it) }
    }

    fun selectedVisualReference(): VisualReference? =
        visualReferences.selectedId()?.let { reference(it) }

    val updates by lazy { com.bulut.cloudbot.update.UpdateManager(this,errors) }
    private val detectorDelegate=lazy { com.bulut.cloudbot.vision.RfDetrEngine(this,errors) }
    val detectorVision by detectorDelegate

    override fun onCreate() {
        super.onCreate()
        errors = ErrorJournal(this)
        LegacyModelCleanup.run(this)
        // Retire only the old selected-task queue; taught behaviors and inventory are separate.
        getSharedPreferences("farm_task_queue_v1",MODE_PRIVATE).edit().clear().apply()
        if(android.os.Build.VERSION.SDK_INT>=30) Thread({
            runCatching {
                val manager=getSystemService(android.app.ActivityManager::class.java) ?: return@runCatching
                val prefs=getSharedPreferences("process_exit_diagnostics",MODE_PRIVATE)
                val seen=prefs.getLong("last_exit",0)
                val exits=manager.getHistoricalProcessExitReasons(packageName,0,8).filter { it.timestamp>seen }
                exits.sortedBy { it.timestamp }.forEach {
                    errors.recordAgent("PROCESS_EXIT","reason=${it.reason} timestamp=${it.timestamp} status=${it.status} pssKB=${it.pss} rssKB=${it.rss}")
                }
                if(exits.isNotEmpty()) prefs.edit().putLong("last_exit",exits.maxOf { it.timestamp }).apply()
            }
        },"cloudbot-exit-diagnostics").start()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                errors.record(ErrorCode.APP_CRASH, error)
            } finally {
                // Preserve Android's normal crash handling; do not try to continue a broken process.
                if (previous != null) previous.uncaughtException(thread, error)
                else {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
            }
        }
    }
}


