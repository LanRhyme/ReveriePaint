// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.model.GradientMapSwatchCodec
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import org.junit.Assume.assumeTrue

class DesktopGradientMapStoreTest {
    private val root = createTempDirectory("gradient-map-swatches").toFile()
    private val file = root.resolve("gradient_map_swatches.json")
    private val lock = root.resolve("gradient_map_swatches.lock")
    private val store = DesktopGradientMapStore(root)

    @Test
    fun damagedFillLibraryCannotBeRewrittenOrBlockMappingEdits() {
        val fill = DesktopGradientMapStore(root, DesktopGradientMapStore.Library.FILL)
        val data = root.resolve("custom_gradient_presets.json")
        val ramp = fill.add("Fill", stops).single()
        val mixed = data.readText().dropLast(1) + ",{}]"
        data.writeText(mixed)
        assertFailsWith<IOException> { fill.read() }
        assertFailsWith<IOException> { fill.delete(ramp.id) }
        assertFailsWith<IOException> { fill.add("Second", stops) }
        assertEquals(stops, store.add("Map", stops).single().stops)
        assertEquals(mixed, data.readText())
    }

    private val stops = listOf(
        GradientColorStop(.012345679f, 0x00123456),
        GradientColorStop(.67123455f, 0x80010203.toInt()),
        GradientColorStop(.99f, -1),
    )

    @AfterTest fun cleanup() { root.deleteRecursively() }

    @Test fun restartKeepsNamesArgbAndStopPositionsIndependentOfCanvasSettingsAndPalettes() {
        val settings = root.resolve("settings.properties").apply { writeText("gradient_stops=0:-1,1:0") }
        val palettes = root.resolve("palettes.properties").apply { writeText("version=1\ncount=0") }
        assertTrue(store.read().isEmpty())
        assertFalse(file.exists())
        val input = stops.toMutableList()
        val saved = store.add("夜色 \"🌙\"", input)
        input.clear()
        val item = saved.single()
        assertEquals(item.id, UUID.fromString(item.id).toString())
        assertEquals(stops, item.stops)
        assertEquals("夜色 \"🌙\"", item.name)
        assertEquals(saved, GradientMapSwatchCodec.decode(file.readText()))
        assertEquals(saved, DesktopGradientMapStore(root).read())
        assertEquals("gradient_stops=0:-1,1:0", settings.readText())
        assertEquals("version=1\ncount=0", palettes.readText())
    }

    @Test fun instancesMergeAgainstDiskAndDeleteOnlyTheChosenIdEvenWithDuplicateNames() {
        val other = DesktopGradientMapStore(root)
        val legacy = GradientMapSwatch("swatch_42", "Ink", stops)
        file.writeText(GradientMapSwatchCodec.encode(listOf(legacy)))
        assertEquals(listOf(legacy), other.read())
        val first = store.add(legacy.name, stops).last()
        val second = other.add("Blue", stops).last()
        assertNotEquals(legacy.id, first.id)
        assertEquals(listOf(legacy, first, second), store.read())
        assertEquals(listOf(first, second), store.delete(legacy.id))
        assertEquals(listOf(first, second), other.delete(legacy.id))
        assertEquals(listOf(first), other.delete(second.id))
        assertTrue(store.delete(first.id).isEmpty())
        assertEquals("[]", file.readText())
        assertTrue(DesktopGradientMapStore(root).read().isEmpty())
    }

    @Test fun busyLibraryOrInvalidAdditionCannotOverwriteEarlierSwatches() {
        val saved = store.add("Ink", stops)
        withLibraryLock(lock) {
            assertFailsWith<IOException> { store.add("Other", stops) }
            assertFailsWith<IOException> { store.delete(saved.single().id) }
        }
        assertFailsWith<IOException> { store.add(" ", stops) }
        assertFailsWith<IOException> { store.add("Missing", stops.take(1)) }
        assertFailsWith<IOException> { store.add("Reversed", stops.reversed()) }
        assertFailsWith<IOException> { store.add("X".repeat(1024 * 1024), stops) }
        assertEquals(saved, store.read())
    }

    @Test fun malformedTruncatedAndOversizedFilesAreNeverReplaced() {
        for (bytes in listOf(
            byteArrayOf(), "{}".encodeToByteArray(), "[{}]".encodeToByteArray(), "[{".encodeToByteArray(),
            byteArrayOf(91, -1, 93), ("[]" + " ".repeat(1024 * 1024)).encodeToByteArray(),
        )) {
            file.writeBytes(bytes)
            assertFailsWith<IOException> { store.read() }
            assertFailsWith<IOException> { store.add("Ink", stops) }
            assertFailsWith<IOException> { store.delete("old") }
            assertContentEquals(bytes, file.readBytes())
        }
    }

    @Test fun aDamagedRecordAllowsDisplayOfOtherSwatchesWithoutRewritingTheFile() {
        val saved = store.add("Ink", stops)
        val partial = file.readText().replaceFirst("[", "[null,")
        file.writeText(partial)
        assertEquals(saved, store.read())
        assertFailsWith<IOException> { store.add("Ink", stops) }
        assertFailsWith<IOException> { store.delete(saved.single().id) }
        assertEquals(partial, file.readText())
    }

    @Test fun symbolicLinksCannotRedirectDataOrLocks() {
        val target = root.resolve("other.json").apply { writeText("[]") }
        val windows = System.getProperty("os.name").startsWith("Windows")
        try {
            Files.createSymbolicLink(file.toPath(), target.toPath())
        } catch (error: IOException) {
            if (!windows) throw error // Windows may require developer mode.
        }
        // Wine can return success without creating a directory entry.
        if (windows) assumeTrue("Symbolic links unavailable", Files.isSymbolicLink(file.toPath()))
        assertFailsWith<IOException> { store.read() }
        assertFailsWith<IOException> { store.add("Ink", stops) }
        assertTrue(Files.isSymbolicLink(file.toPath()))
        Files.delete(file.toPath())
        Files.deleteIfExists(lock.toPath())
        Files.createSymbolicLink(lock.toPath(), target.toPath())
        assertFailsWith<IOException> { store.add("Ink", stops) }
        assertFalse(file.exists())
        assertEquals("[]", target.readText())
    }
}
