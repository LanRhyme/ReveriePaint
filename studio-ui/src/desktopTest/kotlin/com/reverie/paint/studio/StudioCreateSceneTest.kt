// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioCreateSceneTest {
    private data class Created(val area: CanvasArea, val transparent: Boolean, val dpi: Int)

    private class Editor(width: Int = 1320, height: Int = 900, dark: Boolean = false) : AutoCloseable {
        var created: Created? = null
        var cancelled = false
        private var time = 0L
        private var visible by mutableStateOf(true)
        private var presets = emptyList<String>()
        private val scene = ImageComposeScene(width, height, Density(1.5f)) {
            RevoTheme(RevoStyle(dark = dark)) {
                presets = CreatePreset.entries.map { it.label() }
                if (visible) StudioCreateDialog({ cancelled = true; visible = false }) { area, transparent, dpi ->
                    created = Created(area, transparent, dpi)
                    visible = false
                }
            }
        }

        init { render(24) }

        fun render(frames: Int = 4) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        private fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return assertNotNull(
                scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) },
            )
        }

        private fun named(label: String) = find {
            it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
        }

        fun named(id: StringResource) = named(runBlocking { getString(id) })

        val enabled get() = SemanticsProperties.Disabled !in named(Res.string.create).config

        private fun activate(node: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in node.config)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun click(id: StringResource) = activate(named(id))

        fun edit(id: StringResource, text: String) {
            assertTrue(named(id).config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) == true)
            render()
        }

        fun content(id: StringResource) = named(id).config[SemanticsProperties.EditableText].text

        fun choose(preset: CreatePreset) {
            activate(find { it.getOrNull(SemanticsProperties.Role) == Role.DropdownList })
            activate(named(presets[preset.ordinal]))
            render(16)
        }

        fun scroll() {
            val column = find { SemanticsProperties.VerticalScrollAxisRange in it }
            assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, 5000f) == true)
            render(56)
        }

        fun previewColors(): Set<Color> {
            val point = named(Res.string.create_preview).boundsInRoot.center
            time += 16
            return scene.render(time * 1_000_000).use {
                val pixels = it.toComposeImageBitmap().toPixelMap()
                (0..35).map { x -> pixels[point.x.toInt() + x, point.y.toInt()] }.toSet()
            }
        }

        override fun close() = scene.close()
    }

    @Test fun editUnitsAndDensityThenConfirmTheOriginalRasterWithoutDrift() {
        Editor().use { ui ->
            assertEquals("1600", ui.content(Res.string.width))
            assertEquals("1100", ui.content(Res.string.height))
            assertEquals("300", ui.content(Res.string.create_dpi))
            assertEquals(setOf(Color.White), ui.previewColors())
            ui.click(Res.string.transparent)
            assertTrue(ui.previewColors().size > 1)
            ui.click(Res.string.create_mm)
            assertEquals("135.46667", ui.content(Res.string.width))
            ui.click(Res.string.create_cm)
            ui.click(Res.string.create_in)
            ui.click(Res.string.create_px)
            ui.edit(Res.string.create_dpi, "1200")
            ui.click(Res.string.create)
            assertEquals(Created(CanvasArea(0, 0, 1600, 1100), true, 1200), ui.created)
            assertFalse(ui.cancelled)
        }
    }

    @Test fun a4PresetCanBeRotatedAndCannotExceedThePixelBudget() {
        Editor(dark = true).use { ui ->
            ui.choose(CreatePreset.A4)
            assertEquals("210", ui.content(Res.string.width))
            assertEquals("297", ui.content(Res.string.height))
            ui.click(Res.string.swap_dimensions)
            ui.edit(Res.string.create_dpi, "600")
            assertFalse(ui.enabled)
            ui.named(Res.string.create_pixel_error)
            ui.edit(Res.string.create_dpi, "300")
            assertTrue(ui.enabled)
            ui.click(Res.string.create)
            assertEquals(Created(CanvasArea(0, 0, 3508, 2480), false, 300), ui.created)
        }
    }

    @Test fun pastedTextStaysVisibleWithoutCoercionAndCancelNeverCreates() {
        Editor().use { ui ->
            for (entry in listOf("10240", "5", "19abc20")) {
                ui.edit(Res.string.width, entry)
                assertEquals(entry, ui.content(Res.string.width))
                assertFalse(ui.enabled)
                ui.named(Res.string.create_size_error)
            }
            ui.edit(Res.string.width, "1024")
            ui.edit(Res.string.create_dpi, "3000")
            assertEquals("3000", ui.content(Res.string.create_dpi))
            assertFalse(ui.enabled)
            ui.named(Res.string.create_dpi_error)
            ui.click(Res.string.cancel)
            assertTrue(ui.cancelled)
            assertNull(ui.created)
        }
    }

    @Test fun printSizesAcceptDecimalCommasAndUseTheSelectedDpi() {
        Editor(dark = true).use { ui ->
            ui.choose(CreatePreset.Letter)
            ui.edit(Res.string.width, "7,5")
            ui.edit(Res.string.height, "5.25")
            ui.edit(Res.string.create_dpi, "240")
            ui.click(Res.string.create)
            assertEquals(Created(CanvasArea(0, 0, 1800, 1260), false, 240), ui.created)
        }
    }

    @Test fun shortAndNarrowWindowsKeepTheActionsOutsideTheScrollableFields() {
        for (width in listOf(480, 1230)) {
            Editor(width, 405).use { ui ->
                val create = ui.named(Res.string.create).boundsInRoot
                assertTrue(create.height > 0)
                ui.scroll()
                assertEquals(create, ui.named(Res.string.create).boundsInRoot)
                assertTrue(ui.named(Res.string.create_preview).boundsInRoot.height > 0)
                ui.click(Res.string.create)
                assertEquals(Created(CanvasArea(0, 0, 1600, 1100), false, 300), ui.created)
            }
        }
    }
}
