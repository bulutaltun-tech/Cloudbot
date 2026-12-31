package com.bulut.cloudbot.download

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class ResumableFileTest {
    @get:Rule val folder=TemporaryFolder()
    private val payload=ByteArray(256*1024+15) { (it%251).toByte() }
    private fun sha(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
    private class Response(private val status:Int,private val body:ByteArray,private val range:String?=null,
                           private val stream:InputStream=ByteArrayInputStream(body)):HttpURLConnection(URL("https://example.invalid")) {
        override fun connect()=Unit
        override fun disconnect()=Unit
        override fun usingProxy()=false
        override fun getResponseCode()=status
        override fun getInputStream()=stream
        override fun getHeaderField(name:String?)=when(name) {
            "Content-Range" -> range
            "Content-Length" -> body.size.toString()
            else -> null
        }
    }
    @Test fun resumesExactRangeAndVerifies() {
        val target=folder.root.resolve("file.bin");val n=12345
        ResumableFile.partial(target).writeBytes(payload.copyOfRange(0,n))
        val seen=mutableListOf<Long>()
        ResumableFile.download(target,payload.size.toLong(),sha(payload),"test",TransferControl {}) { off ->
            seen.add(off);Response(206,payload.copyOfRange(n,payload.size),"bytes $n-${payload.size-1}/${payload.size}")
        }
        assertEquals(listOf(n.toLong()),seen)
        assertArrayEquals(payload,target.readBytes());assertFalse(ResumableFile.partial(target).exists())
    }
    @Test fun ignoredRangeRestartsSafely() {
        val target=folder.root.resolve("full.bin")
        ResumableFile.partial(target).writeBytes(byteArrayOf(9,9,9))
        ResumableFile.download(target,payload.size.toLong(),sha(payload),"test",TransferControl {}) { off ->
            assertEquals(3L,off);Response(200,payload)
        }
        assertArrayEquals(payload,target.readBytes())
    }
    @Test fun badRangeAndBadHashNeverPromoted() {
        val a=folder.root.resolve("range.bin")
        ResumableFile.partial(a).writeBytes(byteArrayOf(0,1))
        try { ResumableFile.download(a,payload.size.toLong(),sha(payload),"test",TransferControl {}) {
            Response(206,payload,"bytes 0-${payload.size-1}/${payload.size}")
        }; fail("wrong range") } catch(_:TransferIntegrity) {}
        assertFalse(a.exists())
        val b=folder.root.resolve("hash.bin")
        try { ResumableFile.download(b,payload.size.toLong(),"0".repeat(64),"test",TransferControl {}) { Response(200,payload) };fail("wrong SHA") }
        catch(_:TransferIntegrity) {}
        assertFalse(b.exists());assertFalse(ResumableFile.partial(b).exists())
    }
    @Test fun pausePreservesPartialAndResumeWorks() {
        val target=folder.root.resolve("pause.bin")
        val token=TransferControl {}
        val cutoff=128*1024
        val stream=object:InputStream() {
            var at=0
            override fun read():Int { throw AssertionError("Unexpected single read") }
            override fun read(b:ByteArray,off:Int,len:Int):Int {
                if(at>=cutoff) { token.pause();throw TransferPaused() }
                val n=minOf(len,cutoff-at);payload.copyInto(b,off,at,at+n);at+=n;return n
            }
        }
        try { ResumableFile.download(target,payload.size.toLong(),sha(payload),"test",token) { Response(200,payload,stream=stream) };fail("pause") }
        catch(_:TransferPaused) {}
        assertFalse(target.exists())
        val n=ResumableFile.partial(target).length().toInt();assertTrue(n>0 && n<payload.size)
        ResumableFile.download(target,payload.size.toLong(),sha(payload),"test",TransferControl {}) { off ->
            assertEquals(n.toLong(),off)
            Response(206,payload.copyOfRange(n,payload.size),"bytes $n-${payload.size-1}/${payload.size}")
        }
        assertArrayEquals(payload,target.readBytes())
    }
}
