// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core.export

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StaticExportOutputTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun `exports every byte and reports absent providers or empty files`() {
        val file = files.newFile()
        assertThrows(IOException::class.java) { writeStaticExport(file, ByteArrayOutputStream()) }
        val bytes = ByteArray(100_001) { it.toByte() }
        file.writeBytes(bytes)
        assertThrows(IOException::class.java) { writeStaticExport(file, null) }
        val result = ByteArrayOutputStream()
        writeStaticExport(file, result)
        assertArrayEquals(bytes, result.toByteArray())
    }

    @Test
    fun `closing the provider can still fail after a complete copy`() {
        val file = files.newFile().apply { writeText("data") }
        val result = object : ByteArrayOutputStream() {
            override fun close() = throw IOException()
        }
        assertThrows(IOException::class.java) { writeStaticExport(file, result) }
        assertArrayEquals(file.readBytes(), result.toByteArray())
    }
}
