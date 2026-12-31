package com.bulut.cloudbot

import android.app.Application
import android.os.Process
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorJournal
import kotlin.system.exitProcess
import com.bulut.cloudbot.knowledge.FarmKnowledge
import com.bulut.cloudbot.knowledge.FarmKnowledgeLoader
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

    val visualReferences by lazy { VisualReferenceStore(this) }

    fun selectedVisualReference(): VisualReference? {
        val id = visualReferences.selectedId() ?: return null
        val catalog = farmKnowledge ?: return null
        return catalog.modules.asSequence().flatMap { module ->
            module.mechanics.asSequence().map { VisualReference(module.id,it) }
        }.firstOrNull { it.id == id && visualReferences.has(it) }
    }

    val updates by lazy { com.bulut.cloudbot.update.UpdateManager(this,errors) }

    override fun onCreate() {
        super.onCreate()
        errors = ErrorJournal(this)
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
