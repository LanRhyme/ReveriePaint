// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.nio.file.Files
import kotlin.test.*

class ExportDestinationTest {
    @Test fun lateEmptyFileBlocksStaticPsdAndAnimationExport() {
        val directory = Files.createTempDirectory("export-race").toFile()
        try {
            assertTrue(Core.newDocument(8, 6))
            for (extension in DocumentFiles.exportExtensions + listOf("gif", "zip")) {
                val file = directory.resolve("new.$extension")
                val selected = FileVersion.observe(file)
                assertTrue(file.createNewFile())
                val failure = assertFailsWith<FileFailure>(extension) {
                    if (extension == "gif" || extension == "zip") {
                        exportAnimation(file, listOf(0), -1, 12, false, selected)
                    } else {
                        DocumentFiles.export(file, 300, null, selected)
                    }
                }
                assertEquals(FileError.CHANGED, failure.issue, extension)
                assertTrue(file.isFile)
                assertEquals(0L, file.length())
            }
        } finally {
            Core.closeDocument()
            directory.deleteRecursively()
        }
    }
}
