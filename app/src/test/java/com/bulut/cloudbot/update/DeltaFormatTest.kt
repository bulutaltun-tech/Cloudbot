package com.bulut.cloudbot.update

import org.junit.Assert.*
import org.junit.Test
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class DeltaFormatTest {
    @Test fun copyAndLiteralProduceExactBytes() {
        val dir = Files.createTempDirectory("cloud-delta-test").toFile()
        try {
            val base = File(dir,"base").apply { writeText("abcdef") }
            val expected = File(dir,"expected").apply { writeText("cde-abc") }
            val out = File(dir,"out")
            val patch = File(dir,"delta")
            val bh = DeltaFormat.sha256(base)
            val th = DeltaFormat.sha256(expected)
            DataOutputStream(patch.outputStream()).use { s ->
                s.write("CBDLT001".toByteArray(Charsets.US_ASCII))
                s.write(MessageDigest.getInstance("SHA-256").digest(base.readBytes()))
                s.write(MessageDigest.getInstance("SHA-256").digest(expected.readBytes()))
                s.writeLong(base.length()); s.writeLong(expected.length())
                s.writeByte(1); s.writeLong(2); s.writeInt(3)
                s.writeByte(2); s.writeInt(1); s.writeByte('-'.code)
                s.writeByte(1); s.writeLong(0); s.writeInt(3)
                s.writeByte(0)
            }
            DeltaFormat.apply(base,patch,out,bh,th,expected.length())
            assertArrayEquals(expected.readBytes(),out.readBytes())
            patch.appendBytes(byteArrayOf(1))
            try {
                DeltaFormat.apply(base,patch,out,bh,th,expected.length())
                fail("Trailing data must fail")
            } catch (_: IllegalArgumentException) { assertFalse(out.exists()) }
        } finally { dir.deleteRecursively() }
    }
}
