// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioStampBundleSceneTest {
    private val plain = StudioStamp("a", "Ink", ImageBitmap(4, 4), 24, 12, spacing = .4f, angle = 15f)
    private val preset = plain.copy(
        id = "b", name = "Charcoal", scatter = .15f,
        preset = StampPreset(
            80f, .7f, .85f, .12f, .06f, 1f,
            surface = RasterSurface(texture = true, pattern = "Paper.png", masking = true, maskTip = "Bristles.png"),
        ),
    )
    private val duplicate = plain.copy(id = "c", width = 45, height = 36, scatter = .25f)
    private val entries = listOf(plain, preset, duplicate)
    private val state = StudioState().apply {
        stamps.restore(entries, preset.id)
        stamps.managing = true
        rasterSurface = RasterSurface(texture = true, pattern = "Shared.png")
        diameter = 173f
    }
    private var imports = 0
    private var tips = 0
    private var brushes = 0
    private val exports = mutableListOf<List<StudioStamp>>()
    private val removals = mutableListOf<List<StudioStamp>>()

    @Composable
    private fun Library(read: Boolean = true, write: Boolean = true, remove: Boolean = false) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioStampDialog(
                state, { state.stamps.managing = false }, { tips++ }, { fail("Unexpected GBR export") },
                importPresets = { brushes++ },
                importBundle = if (read) ({ imports++ }) else null,
                exportBundle = if (write) ({ exports += it }) else null,
                removeStamps = if (remove) ({ removals += it }) else null,
            )
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.find(value: String) = findControl {
        it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true ||
            it.getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true
    }

    private fun Panel.button(id: StringResource): SemanticsNode {
        val name = label(id)
        return generateSequence(assertNotNull(find(name), name)) { it.parent }.first {
            SemanticsActions.OnClick in it.config
        }
    }

    private fun Panel.menu() {
        click(Res.string.stamp_bundle_menu)
        settleDialog()
    }

    private fun Panel.openExport() {
        menu()
        click(Res.string.stamp_bundle_export)
        settleDialog()
    }

    private fun Panel.tap(value: String) {
        val point = text(value).boundsInRoot.center
        click(point.x, point.y)
        settleDialog()
    }

    @Test fun currentAndPartialExportsPassTheOriginalTipsInLibraryOrderWithoutTouchingGlobalValues() {
        Panel(610, 750) { Library() }.use { panel ->
            panel.settleDialog()
            panel.openExport()
            panel.text(label(Res.string.stamp_bundle_selection, 1, 3))
            panel.text(label(Res.string.stamp_bundle_hint))
            panel.click(Res.string.common_export)
            panel.settleDialog()
            assertSame(preset, exports.single().single())
            assertTrue(state.stamps.managing)
            assertTrue(state.editingText)

            panel.openExport()
            fun toggleEntry(stamp: StudioStamp) {
                val size = label(Res.string.create_pixels, stamp.width, stamp.height)
                panel.tap(label(Res.string.stamp_bundle_plain) + " · " + size)
            }
            toggleEntry(duplicate)
            toggleEntry(plain)
            panel.tap(preset.name)
            panel.text(label(Res.string.stamp_bundle_selection, 2, 3))
            panel.click(Res.string.common_export)
            panel.settleDialog()
            val partial = exports.last()
            assertEquals(listOf(plain, duplicate), partial)
            assertTrue(partial.all { it.preset == null })
            assertEquals(173f, state.diameter)
            assertEquals("Shared.png", state.rasterSurface.pattern)
            assertSame(preset, state.stamps.current)
        }
    }

    @Test fun explicitSolidAndInheritedSurfacesRemainDistinctWithoutCopyingTheSharedTexture() {
        val settings = assertNotNull(preset.preset)
        val solid = preset.copy(id = "solid", preset = settings.copy(surface = RasterSurface()))
        val inherited = preset.copy(id = "inherited", preset = settings.copy(surface = null))
        state.stamps.restore(listOf(solid, inherited), inherited.id)
        Panel(540, 490) { Library(read = false) }.use { panel ->
            panel.settleDialog()
            panel.openExport()
            panel.click(Res.string.brush_batch_select_all)
            panel.click(Res.string.common_export)
            val selected = exports.single()
            assertEquals(RasterSurface(), assertNotNull(selected.first().preset).surface)
            assertNull(assertNotNull(selected.last().preset).surface)
            assertEquals("Shared.png", state.rasterSurface.pattern)
        }
    }

    @Test fun selectAllAndCurrentAreDraftsAndCancelRestoresTheLibrary() {
        Panel(540, 590) { Library() }.use { panel ->
            panel.settleDialog()
            panel.openExport()
            panel.click(Res.string.brush_batch_select_all)
            panel.text(label(Res.string.stamp_bundle_selection, 3, 3))
            panel.click(Res.string.brush_batch_deselect_all)
            assertTrue(SemanticsProperties.Disabled in panel.button(Res.string.common_export).config)
            panel.click(Res.string.stamp_bundle_current)
            panel.text(label(Res.string.stamp_bundle_selection, 1, 3))
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            assertTrue(exports.isEmpty())
            assertSame(preset, state.stamps.current)
            assertTrue(state.stamps.managing)
            panel.click(Res.string.stamps_import)
            panel.click(Res.string.abr_import_brushes)
            assertEquals(1, tips)
            assertEquals(1, brushes)
            assertEquals(0, imports)
        }
    }

    @Test fun narrowWindowSupportsImportingIntoAnEmptyLibraryAndExportingEveryTipAtCapacity() {
        state.stamps.restore(emptyList(), null)
        Panel(320, 280) { Library() }.use { panel ->
            panel.settleDialog()
            panel.menu()
            assertTrue(SemanticsProperties.Disabled in panel.button(Res.string.stamp_bundle_export).config)
            panel.click(Res.string.stamp_bundle_import)
            panel.settleDialog()
            assertEquals(1, imports)
            assertEquals(0, tips)
            assertEquals(0, brushes)

            val full = List(StudioStamps.MAX_STAMPS) { plain.copy(id = "stamp$it", name = "Brush".repeat(15)) }
            state.stamps.restore(full, null)
            panel.settleDialog()
            panel.menu()
            assertTrue(SemanticsProperties.Disabled in panel.button(Res.string.stamp_bundle_import).config)
            panel.click(Res.string.stamp_bundle_export)
            panel.settleDialog()
            panel.text(label(Res.string.stamp_bundle_selection, 0, full.size))
            assertNull(panel.find(label(Res.string.stamp_bundle_current)))
            panel.click(Res.string.brush_batch_select_all)
            val confirm = panel.button(Res.string.common_export).boundsInRoot
            assertTrue(confirm.height > 8 && confirm.bottom <= 280, confirm.toString())
            panel.click(Res.string.common_export)
            panel.settleDialog()
            assertEquals(full, exports.single())
            assertNull(state.stamps.current)
            state.busy = true
            panel.settleDialog()
            assertTrue(SemanticsProperties.Disabled in panel.button(Res.string.stamp_bundle_menu).config)
        }
    }

    @Test fun removingNamesakesStartsEmptyAndConfirmationCanReturnToTheSameDraft() {
        Panel(590, 620) { Library(remove = true) }.use { panel ->
            panel.settleDialog()
            panel.menu()
            panel.click(Res.string.stamp_remove_menu)
            panel.settleDialog()
            panel.text(label(Res.string.stamp_remove_selection, 0, 3))
            panel.text(label(Res.string.stamp_remove_hint))
            assertTrue(SemanticsProperties.Disabled in panel.button(Res.string.common_delete).config)
            panel.click(Res.string.brush_batch_select_all)
            panel.tap(preset.name)
            panel.text(label(Res.string.stamp_remove_selection, 2, 3))
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            panel.text(label(Res.string.stamp_remove_question, 2))
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            panel.text(label(Res.string.stamp_remove_selection, 2, 3))
            assertTrue(removals.isEmpty())
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            assertEquals(listOf(plain, duplicate), removals.single())
            assertTrue(exports.isEmpty())
            // Only the host can publish a successfully committed removal.
            assertEquals(entries, state.stamps.items)
            assertSame(preset, state.stamps.current)
        }
    }

    @Test fun theConfirmationCannotDeleteAReplacementLibraryWithTheSameActiveTip() {
        Panel(460, 430) { Library(read = false, write = false, remove = true) }.use { panel ->
            panel.settleDialog()
            panel.menu()
            panel.click(Res.string.stamp_remove_menu)
            panel.settleDialog()
            panel.click(Res.string.stamp_bundle_current)
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            panel.text(label(Res.string.stamp_remove_question, 1))
            state.stamps.restore(listOf(preset, duplicate), preset.id)
            panel.settleDialog()
            assertNull(panel.find(label(Res.string.stamp_remove_question, 1)))
            panel.text(label(Res.string.stamp_remove_selection, 0, 2))
            assertTrue(SemanticsProperties.Disabled in panel.button(Res.string.common_delete).config)
            assertTrue(removals.isEmpty())
            assertSame(preset, state.stamps.current)
        }
    }

    @Test fun fullLibraryCanBeClearedInANarrowWindowWithNoCurrentTip() {
        val full = List(StudioStamps.MAX_STAMPS) { plain.copy(id = "stamp$it") }
        state.stamps.restore(full, null)
        Panel(320, 280) { Library(remove = true) }.use { panel ->
            panel.settleDialog()
            panel.menu()
            panel.click(Res.string.stamp_remove_menu)
            panel.settleDialog()
            panel.click(Res.string.brush_batch_select_all)
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            panel.text(label(Res.string.stamp_remove_question, full.size))
            val confirm = panel.button(Res.string.common_delete).boundsInRoot
            assertTrue(confirm.height > 8 && confirm.bottom <= 280, confirm.toString())
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            assertEquals(full, removals.single())
            assertTrue(exports.isEmpty())
        }
    }

    @Test fun unavailableHostActionsStayHidden() {
        Panel(560, 520) { Library(read = false, write = false) }.use { panel ->
            panel.settleDialog()
            assertNull(panel.find(label(Res.string.stamp_bundle_menu)))
        }
        Panel(560, 520) { Library(write = false) }.use { panel ->
            panel.settleDialog()
            panel.menu()
            assertNull(panel.find(label(Res.string.stamp_bundle_export)))
            panel.click(Res.string.stamp_bundle_import)
            assertEquals(1, imports)
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun keyboardCanOpenTheBundleMenuSelectAllAndExport() {
        val scene = ImageComposeScene(540, 520) { Library() }
        var time = 0L
        fun visible(text: String): Boolean {
            fun contains(node: SemanticsNode): Boolean =
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    node.children.any(::contains)
            return scene.semanticsOwners.any { contains(it.rootSemanticsNode) }
        }
        fun render() {
            repeat(22) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
        }
        fun press(key: Key, ctrl: Boolean = false) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
            render()
        }
        try {
            render()
            press(Key.Tab)
            press(Key.Enter)
            assertTrue(visible(label(Res.string.stamp_bundle_export)))
            press(Key.Tab)
            press(Key.Enter)
            assertEquals(0, imports)
            // A closing popup can share a frame with the new dialog on some Compose versions.
            assertTrue(visible(label(Res.string.stamp_bundle_selection, 1, 3)))
            press(Key.A, ctrl = true)
            assertTrue(visible(label(Res.string.stamp_bundle_selection, 3, 3)))
            press(Key.Enter, ctrl = true)
            assertEquals(listOf(entries), exports)
            assertSame(preset, state.stamps.current)
        } finally {
            scene.close()
        }
    }
}
