package com.bulut.cloudbot

import android.app.Application
import android.os.Process
import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorJournal
import kotlin.system.exitProcess

class CloudBotApplication : Application() {
    lateinit var errors: ErrorJournal
        private set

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
