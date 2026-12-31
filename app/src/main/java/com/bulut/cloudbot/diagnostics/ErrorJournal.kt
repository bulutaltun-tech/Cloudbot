package com.bulut.cloudbot.diagnostics

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/** Process-wide, private, bounded journal. Call record() from a module's error path. */
class ErrorJournal(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.filesDir, "cloudbot-errors.json"))

    private val build: Long? by lazy {
        runCatching {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        }.getOrNull()
    }

    companion object {
        const val MAX_ENTRIES = 60
    }

    @Synchronized
    fun record(code: ErrorCode, error: Throwable? = null): Boolean = try {
        val entry = ErrorEntry(System.currentTimeMillis(), code, ErrorTrace.from(error), build)
        write((listOf(entry) + read()).take(MAX_ENTRIES))
        true
    } catch (_: Exception) {
        // Diagnostics must not cause a second exception or log private data elsewhere.
        false
    }

    @Synchronized
    fun read(): List<ErrorEntry> {
        val bytes = try {
            file.readFully()
        } catch (e: FileNotFoundException) {
            if (file.baseFile.exists()) throw e
            return emptyList()
        }
        val array = JSONArray(bytes.toString(Charsets.UTF_8))
        return (0 until minOf(array.length(), MAX_ENTRIES)).map { index ->
            val item = array.getJSONObject(index)
            ErrorEntry(
                item.getLong("time"),
                ErrorCode.valueOf(item.getString("code")),
                item.getString("trace").take(ErrorTrace.MAX_CHARS),
                item.optLong("build", -1L).takeIf { it > 0 }
            )
        }
    }

    @Synchronized
    fun clear(): Boolean = try {
        write(emptyList())
        true
    } catch (_: Exception) {
        false
    }

    private fun write(entries: List<ErrorEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(JSONObject()
                .put("time", entry.timeMillis)
                .put("code", entry.code.name)
                .put("trace", entry.trace)
                .put("build", entry.build ?: -1L))
        }
        val data = array.toString().toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(data)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
