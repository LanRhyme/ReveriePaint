// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioPaletteSceneTest {
    private class Panel(width: Int, height: Int, content: @Composable () -> Unit) : AutoCloseable {
        private var time = 0L
        private val scene = ImageComposeScene(width, height, Density(1.5f)) { content() }

        init { render() }

        fun render(frames: Int = 4) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000L
                scene.render(time).close()
            }
        }

        private fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }

        fun control(label: String) = assertNotNull(find { config ->
            val titles = config.getOrNull(SemanticsProperties.ContentDescription)
            val text = config.getOrNull(SemanticsProperties.Text)
            SemanticsActions.OnClick in config &&
                (titles?.any { it.substringBefore("  (") == label } == true || text?.any { it.text == label } == true)
        }, "Missing control $label")

        fun control(label: StringResource) = control(runBlocking { getString(label) })

        fun click(node: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in node.config)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun click(label: StringResource) = click(control(label))

        fun longPress(hex: String) {
            val node = control(hex)
            assertTrue(node.config[SemanticsActions.OnLongClick].action?.invoke() == true)
            render()
        }

        fun setName(value: String) {
            val input = assertNotNull(find { SemanticsActions.SetText in it })
            assertTrue(input.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
            render()
            click(Res.string.confirm)
        }

        fun scrollToEnd() {
            val column = assertNotNull(find { SemanticsProperties.VerticalScrollAxisRange in it })
            assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, 5000f) == true)
            render(60)
        }

        override fun close() = scene.close()
    }

    @Test fun originalGridRemainsVisibleAtHighDpiInPrimaryAndHorizontalQuickPanels() {
        for ((width, height, quick) in listOf(
            Triple(390, 495, false), Triple(312, 390, false), Triple(510, 294, true), Triple(420, 546, true),
        )) {
            val state = StudioState().apply {
                colorTab = StudioColorTab.Palette
                quickColorTab = 2
                // Avoid matching the black and white swatches from the recent row instead of the palette.
                palettes.clearRecent()
            }
            Panel(width, height) {
                if (quick) StudioQuickColor(state) else StudioColorPanel(state)
            }.use { panel ->
                if (quick && height == 294) panel.scrollToEnd()
                for (color in palette) {
                    val hex = color.paletteHex()
                    val bounds = panel.control(hex).boundsInRoot
                    assertTrue(bounds.width > 0 && bounds.height >= 23f, "$width x $height $hex: $bounds")
                }
                panel.click(panel.control("#F3BDDB"))
                assertEquals(Color(0xFFF3BDDB), state.color)
                panel.click(Res.string.palettes_title)
                assertTrue(state.palettes.managing)
            }
        }
    }

    @Test fun wheelAndSquareExposeRecentColorsAndTheSelectedEditablePalette() {
        for (tab in listOf(StudioColorTab.Wheel, StudioColorTab.Square)) {
            val state = StudioState().apply {
                colorTab = tab
                palettes.create("Ink", listOf("#123456"))
                palettes.addRecent(Color.Red)
            }
            Panel(480, 720) { StudioColorPanel(state) }.use { panel ->
                val recent = panel.control("#FF0000")
                assertTrue(recent.boundsInRoot.height >= 20f)
                panel.click(recent)
                assertEquals(Color.Red, state.color)
                panel.click(Res.string.style_clear)
                assertTrue(state.palettes.recent.isEmpty())
                panel.click(panel.control("Ink"))
                panel.click(Res.string.style_add_color)
                assertEquals(listOf("#123456", "#FF0000"), state.palettes.colors)
                panel.click(panel.control("#123456"))
                assertEquals(Color(0xFF123456), state.color)
            }
        }
    }

    @Test fun creatingEditingAndDeletingACollectionLeavesTheOriginalIntact() {
        val state = StudioState()
        val library = state.palettes
        library.managing = true
        val original = library.colors
        Panel(880, 1050) { StudioPaletteDialog(state, {}, { _, _ -> }, {}) }.use { panel ->
            panel.click(Res.string.palettes_new)
            assertTrue(state.editingText)
            panel.setName("Azul")
            assertFalse(state.editingText)
            assertEquals("Azul", library.current?.name)
            assertEquals(listOf(state.color.paletteHex()), library.colors)
            panel.click(Res.string.palettes_remove)
            assertTrue(library.colors.isEmpty())
            assertTrue(SemanticsProperties.Disabled in panel.control(Res.string.palettes_export).config)
            state.selectColor(Color.Blue)
            panel.render()
            panel.click(Res.string.palettes_add)
            assertEquals(listOf("#0000FF"), library.colors)
            panel.click(Res.string.palettes_rename)
            panel.setName("Night")
            assertEquals("Night", library.current?.name)
            panel.click(Res.string.palettes_choose)
            panel.click(Res.string.palettes_default)
            assertNull(library.current)
            panel.click(Res.string.palettes_copy)
            assertEquals(original, library.colors)
            panel.click(panel.control("#152031"))
            panel.click(Res.string.palettes_remove)
            assertEquals(original.drop(1), library.colors)
            panel.click(Res.string.palettes_delete)
            panel.click(Res.string.cancel)
            assertEquals(2, library.users.size)
            panel.click(Res.string.palettes_delete)
            panel.click(Res.string.palettes_delete)
            assertEquals("Night", library.users.single().name)
            assertEquals(original, library.colors)
        }
    }

    @Test fun recentColorsAreReachableInANarrowPanelAndClearingRequiresConfirmation() {
        val state = StudioState().apply { quickColorTab = 2 }
        val library = state.palettes
        library.addRecent(Color(0xFF12543F))
        Panel(198, 290) { StudioQuickColor(state) }.use { panel ->
            val recent = panel.control("#12543F")
            assertTrue(recent.boundsInRoot.height >= 23f)
            panel.click(recent)
            assertEquals(Color(0xFF12543F), state.color)
            panel.scrollToEnd()
            panel.click(Res.string.palettes_title)
        }
        assertTrue(library.managing)
        Panel(850, 960) { StudioPaletteDialog(state, {}, { _, _ -> }, {}) }.use { panel ->
            panel.click(Res.string.palettes_clear)
            panel.click(Res.string.cancel)
            assertEquals(listOf("#12543F"), library.recent)
            panel.click(Res.string.palettes_clear)
            panel.click(Res.string.palettes_clear)
            assertTrue(library.recent.isEmpty())
        }
    }

    @Test fun quickPaletteClearsRecentAddsCurrentInkAndRemovesThePressedPosition() {
        val state = StudioState().apply {
            quickColorTab = 2
            palettes.create("Ink", listOf("#123456", "#FF0000"))
            palettes.addRecent(Color(0xFF12543F))
        }
        val library = state.palettes
        Panel(420, 540) { StudioQuickColor(state) }.use { panel ->
            val recent = panel.control("#12543F")
            assertTrue(recent.boundsInRoot.bottom < panel.control("#123456").boundsInRoot.top)
            panel.click(recent)
            assertEquals(Color(0xFF12543F), state.color)
            panel.click(Res.string.clear)
            assertTrue(library.quickRecent.isEmpty())
            panel.click(Res.string.quick_color_add_palette)
            assertEquals(listOf("#123456", "#FF0000", "#12543F"), library.colors)
            assertEquals(Res.string.color_pal_saved_cur_color, state.actions.message)
            panel.click(panel.control("#123456"))
            assertEquals(Color(0xFF12543F), state.previousColor)
            panel.click(Res.string.palettes_add)
            assertEquals(listOf("#123456", "#FF0000", "#12543F", "#123456"), library.colors)
            panel.longPress("#123456")
            assertEquals(listOf("#FF0000", "#12543F", "#123456"), library.colors)
            assertEquals(Res.string.color_pal_removed_color, state.actions.message)
            assertEquals(Color(0xFF123456), state.color)
            assertEquals(2, state.quickColorTab)
        }
    }

    @Test fun quickPaletteCopiesReadOnlySwatchesAndKeepsTheChooserReachable() {
        val state = StudioState().apply { quickColorTab = 2 }
        val library = state.palettes
        val original = library.colors
        state.selectColor(Color(0xFF123456))
        Panel(420, 540) { StudioQuickColor(state) }.use { panel ->
            panel.click(Res.string.quick_color_add_palette)
            assertEquals(original + "#123456", library.current?.colors)
            panel.longPress("#152031")
            assertEquals(original.drop(1) + "#123456", library.colors)
            panel.click(Res.string.palettes_choose)
            panel.click(Res.string.palettes_default)
            assertNull(library.current)
            assertEquals(original, library.colors)
            assertEquals(1, library.users.size)
            state.busy = true
            panel.render()
            assertTrue(SemanticsProperties.Disabled in panel.control(Res.string.quick_color_add_palette).config)
            assertTrue(SemanticsProperties.Disabled in panel.control("#152031").config)
        }
    }

    @Test fun shortWindowCanScrollToFileActionsAndClosesBeforeCallingTheHost() {
        val state = StudioState()
        val library = state.palettes
        library.create("Azure", listOf("#0077DD"))
        val events = mutableListOf<String>()
        fun record(event: String) {
            assertFalse(library.managing)
            events += event
        }
        for (label in listOf(Res.string.palettes_import, Res.string.palettes_export, Res.string.palettes_extract)) {
            library.managing = true
            Panel(480, 405) {
                if (library.managing) StudioPaletteDialog(
                    state, { record("import") },
                    { name, colors -> record(name + colors.single()) }, { record("image") },
                )
            }.use { panel ->
                panel.scrollToEnd()
                val button = panel.control(label)
                assertTrue(button.boundsInRoot.height > 0f)
                panel.click(button)
            }
        }
        assertEquals(listOf("import", "Azure#0077DD", "image"), events)
    }

    @Test fun theSharedPaletteTabCanAddTheCurrentColorToAnotherCardAndCopyCodes() {
        val state = StudioState().apply {
            colorTab = StudioColorTab.Palette
            palettes.create("Basic", listOf("#123456"))
            palettes.create("Other", listOf("#8899AA"), select = false)
        }
        var codes = ""
        val host = PaletteHost({ fail() }, { codes = it })
        Panel(525, 810) {
            androidx.compose.runtime.CompositionLocalProvider(LocalPaletteHost provides host) {
                StudioColorPanel(state)
            }
        }.use { panel ->
            panel.click(panel.control("#123456"))
            panel.click(Res.string.color_palette_add_color)
            panel.click(panel.control("Other"))
            assertEquals(listOf("#8899AA", "#123456"), state.palettes.users.last().colors)
            assertEquals("Basic", state.palettes.current?.name)
            panel.click(Res.string.common_more)
            panel.click(Res.string.color_pal_export_code)
            assertEquals("#123456", codes)
        }
    }
}
