// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class ExternalDropSceneTest {
    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    @Test fun hoverCoversFullSurfaceAndExitsWithoutLeavingATintOrHint() {
        val hint = label(Res.string.gallery_drop_hint)
        for (motion in listOf(RevoMotion.Off, RevoMotion.Fast, RevoMotion.Smooth)) {
            var hovering by mutableStateOf(false)
            Panel(840, 560) {
                RevoTheme(RevoStyle(motion = motion)) {
                    Box(Modifier.fillMaxSize().background(Color.White)) {
                        ExternalDropOverlay(hovering, hint)
                    }
                }
            }.use { panel ->
                assertEquals(Color.White, panel.pixels()[6, 6])
                hovering = true
                panel.settleBrushTab()
                val pixels = panel.pixels()
                assertEquals(.72f, pixels[6, 6].red, .01f)
                assertEquals(.72f, pixels[833, 553].red, .01f)
                assertEquals(280f, panel.text(hint).boundsInRoot.center.y, 2f)
                hovering = false
                panel.settleDialog()
                assertEquals(Color.White, panel.pixels()[6, 6])
                assertNull(panel.findControl {
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == hint } == true
                })
            }
        }
    }

    private fun Panel.activate(value: String) {
        // In Chinese and Japanese, the default group and the import button share a label.
        // Look for the last matching control in this dialog, below the group chips.
        fun lastMatch(node: SemanticsNode): SemanticsNode? =
            node.children.asReversed().firstNotNullOfOrNull(::lastMatch) ?: node.takeIf {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == value } == true
            }
        val root = generateSequence(text(value)) { it.parent }.last()
        val button = generateSequence(lastMatch(root)) { it.parent }.first { SemanticsActions.OnClick in it.config }
        assertTrue(button.config[SemanticsActions.OnClick].action?.invoke() == true)
        settleDialog()
    }

    @Test fun brushPromptListsFilesAndAllowsAnExistingOrCustomTargetBeforeImport() {
        val targets = mutableListOf<String>()
        var cancelled = false
        Panel(840, 750) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                RevoDialogSurface({ cancelled = true }, maxWidth = 360.dp) {
                    ExternalBrushImportContent(
                        listOf("Ink.kpp", "Chalk.revquill"),
                        listOf(BrushGroupIds.IMPORTED, "Paper"),
                        BrushGroupIds.IMPORTED,
                        onDismiss = { cancelled = true },
                    ) { targets.add(it) }
                }
            }
        }.use { panel ->
            panel.settleDialog()
            panel.text(label(Res.string.brush_import_dialog_title_multiple, 2))
            panel.text("Ink.kpp")
            panel.text("Chalk.revquill")
            assertTrue(targets.isEmpty())
            panel.activate("Paper")
            panel.activate(label(Res.string.brush_import_dialog_btn_import))
            panel.activate(label(Res.string.brush_import_dialog_new_group))
            panel.type("  Graphite  ")
            panel.activate(label(Res.string.brush_import_dialog_btn_import))
            assertEquals(listOf("Paper", "Graphite"), targets)
            assertFalse(cancelled)
            panel.activate(label(Res.string.common_cancel))
            assertTrue(cancelled)
            assertEquals(2, targets.size)
        }
    }
}
