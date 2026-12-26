// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.workspace.*
import com.reverie.paint.model.workspace.DockItem.*
import com.reverie.paint.studio.StudioLayoutPreset
import java.io.IOException
import java.nio.file.Files
import kotlin.test.*

class DesktopLayoutsTest {
    private val folder = Files.createTempDirectory("reverie-layout-").toFile()
    private val file = folder.resolve("工作区 1.json")

    @AfterTest fun cleanUp() {
        folder.deleteRecursively()
    }

    @Test fun presetsAndCustomizedLayoutsRoundTripWithoutAnExtraEnvelope() {
        val layouts = StudioLayoutPreset.entries.map { it.create(1250f, 730f) }
        val customized = Workspace.default().hide(COLOR).hide(TOOLS).focus(COLOR).copy(locked = true)
        for (layout in layouts + customized) {
            DesktopLayouts.write(file, layout)
            assertEquals(layout, WorkspaceCodec.decode(file.readText()))
            assertEquals(layout, DesktopLayouts.read(file))
            assertEquals(listOf(file), folder.listFiles()!!.toList())
        }
    }

    @Test fun androidLayoutWithUtf8BomFiltersUnsupportedPanesAndRetainsLockAndRestoreSlots() {
        val original = Workspace.default().hide(BRUSH).focus(PLUGINS).focus(TIMELINE).copy(locked = true)
        file.writeText("\uFEFF" + WorkspaceCodec.encode(original) + "\r\n")
        val expected = Workspace.default().hide(BRUSH).focus(TIMELINE).copy(locked = true)
        assertEquals(expected, DesktopLayouts.read(file))
    }

    @Test fun rejectsInvalidFilesTruncatedJsonTrailingDataAndNonUtf8() {
        assertFailsWith<IOException> { DesktopLayouts.read(file) }
        assertFailsWith<IOException> { DesktopLayouts.read(folder) }
        val valid = WorkspaceCodec.encode(Workspace(CANVAS.single()))
        for (bad in listOf(
            "", "{}", valid.dropLast(1), valid + valid, valid + "\u0000",
            valid.replace("CANVAS", "UNKNOWN"), valid.replace("\"version\":1", "\"version\":2"),
            valid.replace("[\"CANVAS\"]", "[\"CANVAS\",\"CANVAS\"]"),
        )) {
            file.writeText(bad)
            assertFailsWith<IOException> { DesktopLayouts.read(file) }
        }
        file.writeBytes(valid.encodeToByteArray() + byteArrayOf(0xC0.toByte(), 0xAF.toByte()))
        assertFailsWith<IOException> { DesktopLayouts.read(file) }
    }

    @Test fun enforcesTheByteLimitInclusively() {
        val valid = WorkspaceCodec.encode(Workspace.default())
        val full = valid.padEnd(WorkspaceCodec.LIMIT)
        file.writeText(full)
        assertEquals(Workspace.default(), DesktopLayouts.read(file))
        file.appendText(" ")
        assertFailsWith<IOException> { DesktopLayouts.read(file) }
    }

    @Test fun invalidBoundsAndUnwritableDestinationLeavePreviousSettingsUntouched() {
        DesktopLayouts.write(file, Workspace.default())
        val before = file.readBytes()
        val huge = DockWindow(COLOR.single(), DockRect(50000f, 0f, 280f, 420f))
        assertFailsWith<IOException> {
            DesktopLayouts.write(file, Workspace(CANVAS.single(), listOf(huge)))
        }
        assertFailsWith<IOException> { DesktopLayouts.write(folder, Workspace.default()) }
        assertContentEquals(before, file.readBytes())
    }
}
