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
        const val MAX_ERRORS = 60
        const val MAX_AGENT_ENTRIES = 80
        const val MAX_ENTRIES = MAX_ERRORS + MAX_AGENT_ENTRIES
    }

    @Synchronized
    fun record(code: ErrorCode, error: Throwable? = null): Boolean = try {
        val entry = ErrorEntry(System.currentTimeMillis(), code, ErrorTrace.from(error), build)
        write(bounded(listOf(entry) + read()))
        true
    } catch (_: Exception) {
        // Diagnostics must not cause a second exception or log private data elsewhere.
        false
    }

    private val traceWorker=java.util.concurrent.ThreadPoolExecutor(1,1,20,java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue<Runnable>(128),java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy())
        .apply { allowCoreThreadTimeOut(true) }
    private val traceGeneration=java.util.concurrent.atomic.AtomicLong()
    /** Only internal stage/reason tags and numeric measurements; never raw prompts, responses or screenshots. */
    internal fun recordAgent(phase:String,detail:String):Boolean = try {
        val generation=traceGeneration.get()
        val time=System.currentTimeMillis()
        traceWorker.execute { writeAgent(phase,detail,time,generation) }
        true
    } catch(_:Exception) { false }

    @Synchronized
    private fun writeAgent(phase:String, detail:String,time:Long,generation:Long): Boolean = try {
        require(generation==traceGeneration.get())
        require(phase.matches(Regex("[A-Z_]{1,40}")))
        val safe=detail.take(600).replace(Regex("[^A-Za-z0-9_=.,:; +/()\\[\\]-]"),"_")
        val entry=ErrorEntry(time,ErrorCode.AGENT_TRACE,"$phase: $safe",build)
        write(bounded(listOf(entry)+read()))
        true
    } catch (_: Exception) { false }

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
                ErrorCode.valueOf(if(item.getString("code")=="QWEN_FAILED") "LEGACY_MODEL_FAILED" else item.getString("code")),
                item.getString("trace").take(ErrorTrace.MAX_CHARS),
                item.optLong("build", -1L).takeIf { it > 0 }
            )
        }
    }

    @Synchronized
    fun clear(): Boolean = try {
        traceGeneration.incrementAndGet()
        traceWorker.queue.clear()
        write(emptyList())
        true
    } catch (_: Exception) {
        false
    }

    // Preserve the original 60-error capacity; traces have their own bounded quota.
    private fun bounded(entries: List<ErrorEntry>): List<ErrorEntry> =
        (entries.filter { it.code!=ErrorCode.AGENT_TRACE }.take(MAX_ERRORS)+
            entries.filter { it.code==ErrorCode.AGENT_TRACE }.take(MAX_AGENT_ENTRIES)).sortedByDescending { it.timeMillis }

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
