// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectFileOrderTest {
    private class SavingFile(name: String, val time: Long) : File(name) {
        var reads = 0
        override fun lastModified() = if (reads++ == 0) time else Long.MAX_VALUE
    }

    @Test
    fun `concurrent saves cannot change sort keys and ties keep their original order`() {
        val files = List(128) { SavingFile("project$it", (it % 7).toLong()) }
        val sorted = files.toTypedArray<File>().newestProjectsFirst()
        assertEquals(files.sortedByDescending { it.time }, sorted)
        assertTrue(files.all { it.reads == 1 })
        assertTrue(emptyArray<File>().newestProjectsFirst().isEmpty())
    }
}
