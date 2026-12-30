package com.bulut.cloudbot.diagnostics

/** Privacy by design: omit exception messages and file names (including causes and suppressed exceptions). */
object ErrorTrace {
    const val MAX_CHARS = 4096
    private const val MAX_CAUSES = 4
    private const val MAX_FRAMES = 24
    private val identifier = Regex("[a-zA-Z0-9_.$<>-]{1,160}")

    private fun safe(value: String): String =
        if (identifier.matches(value)) value else "[masked]"

    fun from(error: Throwable?): String {
        if (error == null) return ""
        val lines = mutableListOf<String>()
        val seen = mutableListOf<Throwable>()
        var cause: Throwable? = error
        while (cause != null && seen.size < MAX_CAUSES) {
            val current = cause
            if (seen.any { it === current }) {
                lines += "[cause cycle]"
                break
            }
            if (seen.isNotEmpty()) lines += "Caused by:"
            seen += current
            lines += safe(current.javaClass.name) + " [message masked]"
            val frames = current.stackTrace
            for (frame in frames.take(MAX_FRAMES)) {
                lines += "  at " + safe(frame.className) + "." + safe(frame.methodName) +
                    " (line " + frame.lineNumber + ")"
            }
            if (frames.size > MAX_FRAMES) lines += "[additional frames omitted]"
            cause = current.cause
        }
        if (seen.size == MAX_CAUSES && cause != null) lines += "[additional causes omitted]"
        val trace = lines.joinToString("\n")
        return if (trace.length <= MAX_CHARS) trace
        else trace.take(MAX_CHARS - 16) + "\n[trace limited]"
    }
}
