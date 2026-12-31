package com.bulut.cloudbot.update

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Streaming binary patch, exact copy/literal commands. No archive extraction or native code. */
object DeltaFormat {
    const val MAX_APK_BYTES = 1_073_741_824L
    private val magic = "CBDLT001".toByteArray(Charsets.US_ASCII)
    private const val BUFFER = 128 * 1024
    fun sha256(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                hash.update(buffer,0,n)
            }
        }
        return hex(hash.digest())
    }
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }

    fun apply(base: File,delta: File,output: File,expectedBase: String,expectedTarget: String,
              targetSize: Long,progress: (Long, Long) -> Unit = { _,_ -> }) {
        require(base != output && delta != output)
        require(base.length() in 1L..MAX_APK_BYTES && targetSize in 1L..MAX_APK_BYTES)
        require(expectedBase == sha256(base))
        try {
            RandomAccessFile(base,"r").use { old ->
                DataInputStream(BufferedInputStream(delta.inputStream())).use { patch ->
                    val header = ByteArray(8).also { patch.readFully(it) }
                    require(header.contentEquals(magic))
                    val baseSha = ByteArray(32).also { patch.readFully(it) }
                    val targetSha = ByteArray(32).also { patch.readFully(it) }
                    require(hex(baseSha) == expectedBase && hex(targetSha) == expectedTarget)
                    val baseSize = patch.readLong()
                    require(baseSize == old.length() && patch.readLong() == targetSize)
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(BUFFER)
                    var written = 0L
                    BufferedOutputStream(output.outputStream()).use { out ->
                        while (true) {
                            val op = patch.readUnsignedByte()
                            if (op == 0) break
                            require(op == 1 || op == 2)
                            val offset = if (op == 1) patch.readLong() else 0L
                            var length = patch.readInt().toLong()
                            require(length > 0 && length <= targetSize - written)
                            if (op == 1) {
                                require(offset >= 0 && offset <= baseSize && length <= baseSize-offset)
                                old.seek(offset)
                            }
                            while (length > 0) {
                                val count = minOf(length,buffer.size.toLong()).toInt()
                                if (op == 1) old.readFully(buffer,0,count) else patch.readFully(buffer,0,count)
                                out.write(buffer,0,count)
                                digest.update(buffer,0,count)
                                written += count
                                length -= count
                                progress(written,targetSize)
                            }
                        }
                        require(written == targetSize && patch.read() == -1)
                    }
                    require(hex(digest.digest()) == expectedTarget)
                }
            }
        } catch (e: Exception) {
            output.delete()
            throw e
        }
    }
}
