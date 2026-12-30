// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class ExportDestinationTest {
    @Test fun lateEmptyFileBlocksStaticPsdAndAnimationExport() {
        val directory = Files.createTempDirectory("export-race").toFile()
        try {
            assertTrue(Core.newDocument(8, 6))
            fun reject(name: String, export: (File, FileVersion) -> Unit) {
                val file = directory.resolve(name)
                val selected = FileVersion.observe(file)
                assertTrue(file.createNewFile())
                val failure = assertFailsWith<FileFailure>(name) { export(file, selected) }
                assertEquals(FileError.CHANGED, failure.issue, name)
                assertTrue(file.isFile)
                assertEquals(0L, file.length())
            }
            for (extension in DocumentFiles.exportExtensions) {
                reject("static.$extension") { file, selected -> DocumentFiles.export(file, 300, null, selected) }
            }
            for (extension in animationExportExtensions) {
                reject("animation.$extension") { file, selected ->
                    exportAnimation(file, listOf(0), -1, 12, false, selected)
                }
            }
        } finally {
            Core.closeDocument()
            directory.deleteRecursively()
        }
    }
}
