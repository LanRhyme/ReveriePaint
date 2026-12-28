// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioGradientSwatchSceneTest {
    private fun swatch(id: Int, name: String) = GradientMapSwatch("id-$id", name, gradientMapPresets[id].stops)

    @Test fun twoColumnsKeepAnOddLastItemOnTheLeftAndDeleteDoesNotApply() {
        val first = swatch(0, "Dawn")
        val second = swatch(1, "Dusk")
        val third = swatch(2, "Sea")
        var items by mutableStateOf(listOf(first, second, third))
        val applied = mutableListOf<GradientMapSwatch>()
        val deleted = mutableListOf<GradientMapSwatch>()
        Panel(420, 380) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                PaintingGradientSwatches(
                    items, { fail() }, { fail() }, { fail() }, applied::add,
                    onDelete = { item ->
                        deleted += item
                        items = items - item
                    },
                )
            }
        }.use { panel ->
            val left = panel.text(first.name).boundsInRoot
            val right = panel.text(second.name).boundsInRoot
            val last = panel.text(third.name).boundsInRoot
            assertEquals(left.top, right.top)
            assertTrue(right.left > left.right)
            assertEquals(left.left, last.left)
            assertEquals(left.width, last.width)
            assertTrue(last.top > left.bottom)
            panel.click(right.center.x, right.center.y)
            assertEquals(listOf(second), applied)
            panel.click(Res.string.gradient_map_swatch_delete)
            assertEquals(listOf(first), deleted)
            assertEquals(listOf(second), applied)
            assertEquals(left.left, panel.text(second.name).boundsInRoot.left)
            assertEquals(right.left, panel.text(third.name).boundsInRoot.left)
        }
    }

    // The toolbar and the dialog have the same Save caption. Scope the lookup to the input's container.
    private fun Panel.confirmName() {
        val save = runBlocking { getString(Res.string.gradient_map_swatch_save) }
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == save } == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        val field = control { SemanticsActions.SetText in it }
        val target = generateSequence(field) { it.parent }.firstNotNullOfOrNull(::find)
        val point = assertNotNull(target).boundsInRoot.center
        click(point.x, point.y)
        settleDialog()
        assertNull(findControl { SemanticsActions.SetText in it })
    }

    @Test fun emptyLibraryAllowsFileActionsAndNamesAreTrimmedOrNumberedOnlyOnSave() {
        var items by mutableStateOf(emptyList<GradientMapSwatch>())
        var imports = 0
        var exports = 0
        Panel(500, 480) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                PaintingGradientSwatches(
                    swatches = items, onSave = { items = items + swatch(items.size, it) },
                    onImport = { imports++ }, onExport = { exports++ },
                    onApply = { fail() }, onDelete = { fail() },
                )
            }
        }.use { panel ->
            panel.text(runBlocking { getString(Res.string.gradient_map_swatch_empty) })
            panel.click(Res.string.gradient_map_swatch_import)
            assertEquals(1, imports)
            assertEquals(0, exports)
            panel.click(Res.string.gradient_map_swatch_export)
            assertEquals(1, exports)
            panel.click(Res.string.gradient_map_swatch_save)
            panel.settleDialog()
            panel.text(runBlocking { getString(Res.string.gradient_map_swatch_name_title) })
            panel.type("  Sunset  ")
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            assertTrue(items.isEmpty())
            panel.click(Res.string.gradient_map_swatch_save)
            panel.settleDialog()
            panel.confirmName()
            assertEquals(listOf("Sunset"), items.map { it.name })
            panel.text("Sunset")
            panel.click(Res.string.gradient_map_swatch_save)
            panel.settleDialog()
            panel.type("   ")
            panel.confirmName()
            val defaultName = runBlocking { getString(Res.string.gradient_map_swatch_default_name, 2) }
            assertEquals(listOf("Sunset", defaultName), items.map { it.name })
            panel.text(defaultName)
        }
    }
}
