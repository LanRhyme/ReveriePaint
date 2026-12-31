// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.DesktopAbrFixture.Tip
import com.reverie.paint.desktop.DesktopAbrFixture.colorful
import com.reverie.paint.desktop.DesktopAbrFixture.material
import com.reverie.paint.desktop.DesktopAbrFixture.modern
import com.reverie.paint.desktop.DesktopAbrFixture.paper
import com.reverie.paint.desktop.DesktopAbrFixture.split
import com.reverie.paint.desktop.DesktopAbrFixture.woven
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.readImageTip
import com.reverie.paint.studio.*
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class DesktopAbrSurfaceTest {
    private val root = createTempDirectory("abr-paper-").toFile()
    private val assets = DesktopBrushAssets(root)
    private val store = DesktopStampStore(root)
    private val state = StudioState()

    @AfterTest fun close() {
        Core.closeDocument()
        root.deleteRecursively()
    }

    private fun file(data: ByteArray, name: String = "Fabric") =
        root.resolve("$name.abr").apply { writeBytes(data) }

    private fun install() {
        val source = file(woven())
        val batch = readAbrStamps(listOf(source), emptyList())
        val publish = batch.commit(assets, store, emptyList())
        assertTrue(state.stamps.items.isEmpty())
        assertTrue(state.presets.customMaskTips.isEmpty())
        publish(state)
        state.chooseStamp(state.stamps.selectedId)
        assertContentEquals(woven(), source.readBytes())
    }

    @Test fun sampledAndAutomaticMasksSharePaperButKeepTheirOwnControlsAfterRestart() {
        install()
        val tips = state.presets.customMaskTips
        val patterns = state.presets.customPatterns
        assertEquals(tips, assets.tips.restore())
        assertEquals(patterns, assets.patterns.restore())
        val (left, round, textured) = state.stamps.items
        val first = assertNotNull(state.strokeSurface())
        assertEquals(tips.keys.single(), first.maskTip)
        assertEquals(patterns.keys.single(), first.pattern)
        assertTrue(first.masking && first.texture && first.textureSoft)
        assertEquals(.5f, first.ratio)
        assertEquals(.05f, first.spacing)
        assertEquals(1f, first.strength)
        assertContentEquals(split.pixels, readImageTip(assets.tips.image(first.maskTip), "test").mask)
        val image = assets.patterns.image(first.pattern)
        assertEquals(127, image.getRGB(0, 1) and 255)
        assertEquals(-1, image.getRGB(0, 2))
        state.chooseStamp(round.id)
        assertEquals(first.copy(maskTip = ""), state.strokeSurface())
        state.chooseStamp(textured.id)
        val adjusted = first.copy(
            scale = 1.25f, invert = true, brightness = -.2f, contrast = .5f,
            strength = .08f, textureMinimum = .08f, textureMode = 1,
            flipX = true, angle = 315f, scatter = .38f, scatterBothAxes = false, spacing = .03f,
        )
        assertEquals(adjusted, state.strokeSurface())
        val changed = adjusted.copy(ratio = 2f, strength = .3f, flipY = true)
        state.activeRasterSurface = changed
        assertTrue(store.saveEdits(store.capture(state.stamps)))
        state.chooseStamp(left.id)
        assertEquals(first, state.strokeSurface())
        state.chooseStamp(null)
        assertNull(state.strokeSurface())
        val restored = StudioState()
        DesktopStampStore(root).restore(restored.stamps)
        restored.chooseStamp(textured.id)
        assertNull(restored.strokeSurface())
        val bytes = root.resolve("tips.dat").readBytes()
        assertTrue(store.saveEdits(store.capture(restored.stamps)))
        assertContentEquals(bytes, root.resolve("tips.dat").readBytes())
        restored.presets.customPatterns = assets.patterns.restore()
        assertEquals(changed.copy(masking = false, maskTip = ""), restored.strokeSurface())
        restored.presets.customMaskTips = assets.tips.restore()
        assertEquals(changed, restored.strokeSurface())
        restored.chooseStamp(left.id)
        assertEquals(first, restored.strokeSurface())
        assertEquals(5, root.resolve("tips.dat").readBytes()[3].toInt())
    }

    @Test fun duplicateIdsAreScopedToTheirSourceFileAndIdenticalImagesShareOneResource() {
        val light = paper.copy(pixels = ByteArray(64) { 100 })
        val right = split.copy(pixels = split.pixels.reversedArray())
        val files = listOf(
            file(woven()), file(modern(material(), tips = listOf(right), patterns = listOf(light)), "Other"),
            file(modern(material(), tips = listOf(split), patterns = listOf(paper)), "Duplicate"),
        )
        val batch = readAbrStamps(files, emptyList())
        assertFalse(root.resolve("brushes").exists())
        assertFalse(root.resolve("patterns").exists())
        batch.commit(assets, store, emptyList())(state)
        val surfaces = state.stamps.items.map { assertNotNull(it.preset?.surface) }
        assertEquals(surfaces.first(), surfaces.last())
        assertNotEquals(surfaces[0].pattern, surfaces[3].pattern)
        assertNotEquals(surfaces[0].maskTip, surfaces[3].maskTip)
        assertEquals(2, assets.patterns.restore().size)
        assertEquals(2, assets.tips.restore().size)
    }

    @Test fun unavailableResourcesNeverTurnIntoAnAutomaticMaskOrANamesake() {
        val anonymous = Tip("", 2, byteArrayOf(1, 2))
        val empty = Tip("weft", 1, byteArrayOf(0))
        val file = file(modern(
            material("tip_1"), material("absent"), material(), material(null),
            tips = listOf(anonymous, empty), patterns = listOf(paper, paper, paper.copy(id = "unrelated")),
        ))
        val batch = readAbrStamps(listOf(file), emptyList())
        batch.commit(assets, store, emptyList())(state)
        assertEquals(4, state.stamps.items.size)
        for (stamp in state.stamps.items.take(3)) {
            state.chooseStamp(stamp.id)
            assertNull(state.strokeSurface())
        }
        state.chooseStamp(state.stamps.items.last().id)
        assertEquals("", assertNotNull(state.strokeSurface()).maskTip)
        assertTrue(assets.tips.restore().isEmpty())
        assertTrue(assets.patterns.restore().isEmpty())
    }

    @Test fun corruptLaterFileOrLibraryConflictPublishesNoNewResources() {
        val first = file(woven())
        val broken = file(woven() + byteArrayOf(0), "Broken")
        assertEquals(FileError.DAMAGED, assertFailsWith<FileFailure> {
            readAbrStamps(listOf(first, broken), emptyList())
        }.issue)
        assertFalse(root.resolve("brushes").exists())
        assertFalse(root.resolve("patterns").exists())
        val batch = readAbrStamps(listOf(first), emptyList())
        withLibraryLock(root.resolve("tips.lock")) {
            assertFailsWith<IOException> { batch.commit(assets, store, emptyList()) }
        }
        assertTrue(assets.tips.restore().isEmpty())
        assertTrue(assets.patterns.restore().isEmpty())
        assertFalse(root.resolve("tips.dat").exists())
        // A failed import referencing a pre-existing mask must leave that file intact.
        val original = readAbrBrushes(file(modern(material(), tips = listOf(split)), "Old"), 1, assets)
        withLibraryLock(root.resolve("patterns.lock")) {
            assertFailsWith<IOException> { batch.commit(assets, store, emptyList()) }
        }
        assertEquals(original.tips, assets.tips.restore())
        assertEquals(1, original.tips.size)
        assertTrue(assets.patterns.restore().isEmpty())
    }

    @Test fun unsafeSurfaceFieldsWithAValidChecksumNeverReplaceTheLibrary() {
        install()
        val path = root.resolve("tips.dat")
        val bytes = path.readBytes()
        val ref = state.presets.customPatterns.keys.single()
        val position = String(bytes, Charsets.ISO_8859_1).indexOf(ref)
        assertTrue(position > 0)
        bytes[position] = '/'.code.toByte()
        val sum = CRC32().apply { update(bytes, 0, bytes.size - 4) }.value
        ByteBuffer.wrap(bytes).putInt(bytes.size - 4, sum.toInt())
        path.writeBytes(bytes)
        val fresh = DesktopStampStore(root)
        val library = StudioStamps().also(fresh::restore)
        assertTrue(library.items.isEmpty())
        assertTrue(fresh.install(library, readAbrStamps(listOf(file(woven())), emptyList()).batch))
        assertFailsWith<IOException> { fresh.save(library) }
        assertContentEquals(bytes, path.readBytes())
    }

    @Test fun colorDynamicsKeepTheControlTypeAfterAnImportAndRestartWithMixedPresetVersions() {
        install()
        val first = state.stamps.items.first()
        val files = listOf(file(modern(colorful(0), colorful(2), colorful(3), colorful(2, false)), "Color"))
        val batch = readAbrStamps(files, state.stamps.items.map { it.name })
        batch.commit(assets, store, state.stamps.items)(state)
        val library = StudioStamps()
        val fresh = DesktopStampStore(root)
        fresh.restore(library)
        assertEquals(6, root.resolve("tips.dat").readBytes()[3].toInt())
        val random = StampColor(.4f, .25f, .15f, .75f)
        val pressure = random.copy(pressureMix = true)
        assertEquals(first.preset, library.items.first().preset)
        assertEquals(
            listOf(random, pressure, random.copy(secondaryMix = 0f), StampColor.None),
            library.items.takeLast(4).map { it.preset?.variation?.color },
        )
        val brush = library.items[library.items.size - 3]
        val dynamic = assertNotNull(brush.preset).variation
        val dark = assertNotNull(dynamic.stampVariationPacket(0x22012345))
        val light = assertNotNull(dynamic.stampVariationPacket(0x30ffffff))
        assertEquals(17, light.size)
        assertEquals(0x012345, dark.last().toInt())
        assertEquals(0xffffff, light.last().toInt())
        assertEquals(dark.dropLast(1), light.dropLast(1))
        assertEquals(pressure, dynamic.color)
        assertContentEquals(store.mask(brush.id), fresh.mask(brush.id))
    }

    @Test fun switchingStampsWhileTheFilePickerIsOpenUpdatesOnlyTheImageLibrary() {
        install()
        val receive = assertNotNull(state.brushAssetReceiver(pattern = true) { fail("Changed the other stamp") })
        state.chooseStamp(state.stamps.items.last().id)
        val selected = state.activeRasterSurface
        receive(listOf(ImportedBrushAsset("canvas.png", "Canvas")))
        assertEquals("Canvas", state.presets.customPatterns["canvas.png"])
        assertEquals(selected, state.activeRasterSurface)
    }

    @Test fun aStrokeMatchesTheScratchpadAndRetainsBothMaterialsThroughUndoAndReload() {
        install()
        assertTrue(Core.newDocument(48, 48, 0))
        assertTrue(Core.setBrushFlow(1f))
        val stamp = assertNotNull(state.stamps.current)
        val mask = assertNotNull(store.mask(stamp.id))
        val renderer = DesktopRasterSurface(assets)
        val surface = assertNotNull(state.strokeSurface())
        val size = assertNotNull(stamp.preset).diameter
        fun render(): IntArray = IntArray(48 * 48).also { assertTrue(Core.render(it)) }
        fun dab(material: RasterSurface?): IntArray {
            val key = renderer.prepare(material)
            assertTrue(Core.beginStampStroke(
                24f, 24f, 1f, -1, size, stamp.width, stamp.height, mask, stamp.spacing, stamp.angle,
                false, floatArrayOf(), key, sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f,
            ))
            val preview = render()
            assertTrue(Core.endStroke())
            assertContentEquals(preview, render())
            assertTrue(Core.undo())
            assertTrue(render().all { it == 0 })
            return preview
        }
        val plain = dab(null)
        val cut = dab(surface.copy(texture = false))
        val woven = dab(surface)
        assertTrue(plain.count { it != 0 } > cut.count { it != 0 })
        assertTrue(cut.count { it != 0 } > woven.count { it != 0 })
        assertTrue(woven.any { it ushr 24 in 1..254 })
        assertTrue(woven.any { it == -1 })
        assertTrue(Core.redo())
        assertContentEquals(woven, render())

        val fresh = StudioState()
        DesktopStampStore(root).restore(fresh.stamps)
        fresh.presets.customPatterns = assets.patterns.restore()
        fresh.presets.customMaskTips = assets.tips.restore()
        fresh.chooseStamp(stamp.id)
        renderer.releaseDecodedAssets()
        val restored = DesktopRasterSurface(DesktopBrushAssets(root))
        val output = ByteArray(woven.size * 4)
        fun scratch(action: Int) = Core.processScratchpad(
            action, 48, 48, floatArrayOf(24f, 24f, 1f), if (action == Core.SCRATCH_BEGIN) 1 else 0,
            Core.SCRATCH_STAMP, -1, size, 1f, stamp.angle, stamp.spacing, 0, 1f, 1f, output,
            stampWidth = stamp.width, stampHeight = stamp.height, stampMask = mask,
            surface = restored.prepare(fresh.strokeSurface()), sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f,
        )
        assertEquals(2, scratch(Core.SCRATCH_BEGIN))
        assertEquals(1, scratch(Core.SCRATCH_END))
        assertContentEquals(woven.map { it ushr 24 }, woven.indices.map { output[it * 4 + 3].toInt() and 255 })
        assertEquals(0, scratch(Core.SCRATCH_UNDO))
        assertContentEquals(woven, render())
    }
}
