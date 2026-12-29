// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.io.File
import kotlin.test.*

class DesktopFileDropsTest {
    private var ready = true
    private var painting = false
    private val opened = mutableListOf<File>()
    private val imported = mutableListOf<List<File>>()
    private val drops = DesktopFileDrops({ ready }, { painting }, { opened.add(it) }).apply {
        gallery = { imported.add(it) }
    }
    private val one = listOf(File("Lake.ora"))
    private val mixed = one + File("Ink.revquill")

    @Test fun homeImportsSingleAndMixedDropsWithoutOpeningACanvas() {
        for (files in listOf(one, mixed)) {
            assertTrue(drops.enter(true))
            assertTrue(drops.hoveringHome)
            assertTrue(drops.over(true))
            val delivery = assertNotNull(drops.release(files))
            assertFalse(drops.hoveringHome)
            assertNull(drops.release(files))
            delivery()
        }
        assertEquals(listOf(one, mixed), imported)
        assertTrue(opened.isEmpty())
        assertEquals(listOf(mixed.last()) to one, splitHomeDrop(mixed))
    }

    @Test fun exitUnsupportedDataAndReadFailuresClearTheHover() {
        assertFalse(drops.enter(false))
        assertFalse(drops.hoveringHome)
        assertTrue(drops.enter(true))
        drops.exit()
        assertFalse(drops.hoveringHome)
        assertNull(drops.release(one))
        assertTrue(drops.enter(true))
        assertFalse(drops.over(false))
        assertFalse(drops.hoveringHome)
        assertTrue(drops.enter(true))
        assertNull(drops.release(emptyList()))
        assertFalse(drops.hoveringHome)
        assertTrue(imported.isEmpty())
    }

    @Test fun busyDialogOrReplacedFolderInvalidatesHoverOrDeferredImport() {
        ready = false
        assertFalse(drops.enter(true))
        ready = true
        assertTrue(drops.enter(true))
        ready = false
        assertFalse(drops.over(true))
        assertFalse(drops.hoveringHome)
        ready = true
        assertTrue(drops.enter(true))
        val pending = assertNotNull(drops.release(one))
        ready = false
        pending()
        ready = true
        assertTrue(drops.enter(true))
        val stale = assertNotNull(drops.release(one))
        drops.gallery = { fail("Must not retarget the drop") }
        stale()
        assertTrue(drops.enter(true))
        drops.gallery = null
        assertFalse(drops.hoveringHome)
        assertFalse(drops.enter(true))
        assertTrue(imported.isEmpty())
    }

    @Test fun canvasKeepsSingleFileOpenAndRejectsStaleCrossPageDelivery() {
        assertTrue(drops.enter(true))
        val stale = assertNotNull(drops.release(one))
        painting = true
        stale()
        assertTrue(drops.enter(true))
        assertFalse(drops.hoveringHome)
        assertNull(drops.release(mixed))
        assertTrue(drops.enter(true))
        assertNotNull(drops.release(one)).invoke()
        assertEquals(one, opened)
        assertTrue(imported.isEmpty())
    }
}
