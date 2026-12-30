// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LayerColorLabelArchiveTest {
    private val limits = RasterLimits(64, 4096, 8, 32768, 1024)
    private val bottom = RasterLayer("Paper", true, 255, locked = true, alphaLocked = true)
    private val top = RasterLayer("Ink", true, 255)

    @Test
    fun taggedPaintMustNotBecomeProtectedPaperOrBeSilentlyStrippedOnPsdExport() {
        fun document(label: Int, paper: Boolean) = RasterDocument(
            4, 3, listOf(bottom.copy(isBackground = paper, colorLabel = label), top), 1,
        )
        assertTrue(document(0, false).canUseRevpBackground())
        assertTrue(document(8, true).canUseRevpBackground())
        for (label in 1..8) {
            val tagged = document(label, false)
            limits.validate(tagged)
            assertFalse(tagged.canUseRevpBackground())
            val bytes = ByteArrayOutputStream()
            if (label == 7) {
                val failure = assertFailsWith<ProjectFormatException> {
                    writePsd(bytes, limits, tagged, { _, _ -> error("read") }, { error("render") })
                }
                assertEquals(ProjectIssue.FEATURES, failure.issue)
                assertEquals(0, bytes.size())
            } else {
                writePsd(bytes, limits, tagged, { _, pixels -> pixels.fill(0) }, { it.fill(0) })
                val file = Files.createTempFile("color-label", ".psd").toFile()
                try {
                    file.writeBytes(bytes.toByteArray())
                    assertEquals(tagged, readPsd(file, limits) {}.document)
                } finally {
                    file.delete()
                }
            }
        }
        for (label in listOf(-1, 9, Int.MAX_VALUE)) {
            assertFailsWith<ProjectFormatException> { limits.validate(document(label, false)) }
        }
    }
}
