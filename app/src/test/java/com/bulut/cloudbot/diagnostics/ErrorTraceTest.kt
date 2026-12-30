package com.bulut.cloudbot.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorTraceTest {
    @Test
    fun masksMessagesFromEveryCauseAndFileNames() {
        val inner = IllegalArgumentException("password=secret-value")
        inner.stackTrace = arrayOf(StackTraceElement("com.bulut.cloudbot.Engine","read","private-token.txt",42))
        val outer = IllegalStateException("Bearer private-token",inner)
        outer.addSuppressed(IllegalStateException("suppressed-password"))
        val trace = ErrorTrace.from(outer)
        assertTrue(trace.contains("IllegalStateException"))
        assertTrue(trace.contains("IllegalArgumentException"))
        assertTrue(trace.contains("com.bulut.cloudbot.Engine.read (line 42)"))
        listOf("secret-value","private-token","suppressed-password").forEach {
            assertFalse(trace.contains(it))
        }
    }

    @Test
    fun traceIsBoundedAndRejectsUnexpectedIdentifiers() {
        val error = IllegalStateException("secret")
        error.stackTrace = Array(100) {
            StackTraceElement("a".repeat(150),"method","path",it)
        }
        error.stackTrace = error.stackTrace.clone().also {
            it[0] = StackTraceElement("bad class: private value","method","path",0)
        }
        val trace = ErrorTrace.from(error)
        assertTrue(trace.length <= ErrorTrace.MAX_CHARS)
        assertTrue(trace.contains("[masked]"))
        assertFalse(trace.contains("private value"))
    }

    @Test
    fun codesAreUniqueAndReportContainsStableFields() {
        assertEquals(ErrorCode.entries.size,ErrorCode.entries.map { it.id }.distinct().size)
        val entry = ErrorEntry(0,ErrorCode.CAPTURE_FAILED,ErrorTrace.from(null))
        assertTrue(entry.report().contains("CB-CAP-001"))
        assertTrue(entry.report().contains("Ekran yakalama"))
        assertTrue(entry.report().contains("Stack trace yok."))
    }
}
