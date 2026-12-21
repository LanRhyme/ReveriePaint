/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.plugin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile

class PluginFileTransferTest {
    private fun job(id: String = "pick", source: String? = null) = PluginFileJob(
        jobId = id,
        pluginId = "org.example.reader",
        kind = if (source == null) PluginFileJobs.KIND_PICK else PluginFileJobs.KIND_SAVE,
        docGen = 1,
        authEpoch = 1,
        createdAt = 0,
        dir = File("."),
        fingerprint = null,
        multiple = true,
        mimeTypes = emptyList(),
        suggestedName = "",
        mimeType = "",
        sourceJobId = source,
        sourceIndex = 0,
    )

    // Simulate an unknown-length provider without allocating or writing gigabytes.
    private class Stream(var remaining: Long) : InputStream() {
        override fun read(): Int = error("expected block reads")

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining == 0L) return -1
            val size = minOf(remaining, len.toLong()).toInt()
            remaining -= size
            return size
        }
    }

    private class Sink : OutputStream() {
        var total = 0L
        override fun write(b: Int) = error("expected block writes")
        override fun write(b: ByteArray, off: Int, len: Int) {
            assertTrue(len <= 64 * 1024)
            total += len
        }
    }

    @Test
    fun `one pick can stage multiple files beyond the old job limit with long offsets`() {
        val pick = job()
        val sink = Sink()
        val sizes = listOf(100L shl 20, 80L shl 20, (1L shl 31) + 17)
        for (size in sizes) {
            val result = streamPluginFile(Stream(size), sink, pick, { Long.MAX_VALUE }) { true }
            assertNull(result.error)
            assertFalse(result.aborted)
            assertEquals(size, result.bytes)
        }
        assertEquals(sizes.sum(), sink.total)
    }

    @Test
    fun `read the final chunk past the signed int boundary and return empty at eof`() {
        val file = File.createTempFile("plugin-file", ".bin")
        try {
            val offset = (1L shl 31) + 9
            RandomAccessFile(file, "rw").use {
                it.seek(offset)
                it.write(byteArrayOf(18, 23))
            }
            assertArrayEquals(byteArrayOf(18, 23), readStaged(file, offset, 4096))
            assertArrayEquals(byteArrayOf(), readStaged(file, offset + 2, 4096))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `save source survives cache eviction until the save is finished`() {
        val pick = job().apply {
            state = PluginFileJobs.STATE_READY
            totalBytes = 300L shl 20
        }
        val save = job("save", pick.jobId)
        assertTrue(PluginFileJobs.evictionCandidates(listOf(pick), pick.jobId).isEmpty())
        val active = listOf(pick, save)
        assertTrue(PluginFileJobs.evictionCandidates(active, null).isEmpty())
        save.state = PluginFileJobs.STATE_RUNNING
        assertTrue(PluginFileJobs.evictionCandidates(active, null).isEmpty())
        save.state = PluginFileJobs.STATE_DONE
        save.totalBytes = pick.totalBytes
        assertEquals(listOf(pick), PluginFileJobs.evictionCandidates(active, null))
    }

    @Test
    fun `low space cancellation and revoked access stop staging`() {
        val sink = Sink()
        val lowSpace = streamPluginFile(Stream(32), sink, job(), { 0L }) { true }
        assertNotNull(lowSpace.error)
        val cancelled = job().apply { cancel.set(true) }
        assertTrue(streamPluginFile(Stream(32), sink, cancelled) { true }.aborted)
        assertEquals(0L, sink.total)
        val large = Stream(8L shl 20)
        assertTrue(streamPluginFile(large, sink, job()) { false }.aborted)
        assertTrue(large.remaining > 0)
    }
}
