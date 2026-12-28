// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioTextPanelSceneTest {
    private class Editor {
        val state = StudioState().apply {
            document = StudioDocument(
                640, 480, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false,
            )
            tool = StudioTool.Text
        }
        val draft = state.typography
        val plans = mutableListOf<StudioTextPlan>()
        val custom = mutableListOf<StudioTextFont>()
        val previews = mutableSetOf<String>()
        var imported: StudioTextFont? = null
        var allowDelete = false
        private val fonts = StudioTextFonts(
            list = { custom.toList() },
            importFont = { imported?.also { custom.add(it) } },
            delete = { id -> allowDelete && custom.removeAll { it.id == id } },
            preview = { previews.add(it); null },
        )

        init {
            draft.onCommit = { plan, accept -> plans.add(plan); accept() }
            draft.down(Offset(80f, 70f), 1f, 100L)
            draft.up(cancel = false)
        }

        fun show() = Panel(880, 680) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                CompositionLocalProvider(LocalStudioTextFonts provides fonts) { StudioTextPanel(state) }
            }
        }
    }

    @Test
    fun openingFromCanvasGuardsTypingAndOnlyCommitsTheSelectedPresetOnAcceptance() {
        val editor = Editor()
        editor.show().use { panel ->
            panel.settleDialog()
            assertTrue(editor.state.editingText)
            panel.type("Studio")
            panel.click(Res.string.typography_font_lxgw_wenkai)
            panel.settleDialog()
            panel.text(runBlocking { getString(Res.string.typography_font_picker_title) })
            assertTrue("bundled:lxgw_wenkai" in editor.previews)
            panel.click(Res.string.typography_font_serif)
            assertEquals("system:serif", editor.draft.config.fontFamilyName)
            assertTrue(editor.plans.isEmpty())
            panel.click(Res.string.common_close)
            panel.settleDialog()
            panel.click(Res.string.confirm)
            panel.settleDialog()
            val item = editor.plans.single().items.single()
            assertEquals("Studio", item.text)
            assertEquals("system:serif", item.fontFamilyName)
            assertFalse(editor.draft.active)
            assertFalse(editor.state.editingText)
        }
    }

    @Test
    fun localFontImportAndDeletionChangeSelectionOnlyOnSuccess() {
        val editor = Editor()
        editor.show().use { panel ->
            panel.settleDialog()
            panel.click(Res.string.typography_font_lxgw_wenkai)
            panel.settleDialog()
            panel.click(Res.string.typography_font_import_btn)
            panel.settleDialog()
            assertEquals("bundled:lxgw_wenkai", editor.draft.config.fontFamilyName)
            val font = StudioTextFont("custom_ink", "Local Ink")
            editor.imported = font
            panel.click(Res.string.typography_font_import_btn)
            panel.settleBrushTab()
            panel.text(font.displayName)
            assertEquals(font.id, editor.draft.config.fontFamilyName)
            assertNull(editor.draft.config.fontPath)
            assertTrue(font.id in editor.previews)
            panel.click(Res.string.typography_font_delete)
            panel.settleDialog()
            assertEquals(font.id, editor.draft.config.fontFamilyName)
            editor.allowDelete = true
            panel.click(Res.string.typography_font_delete)
            panel.settleDialog()
            assertTrue(editor.custom.isEmpty())
            assertEquals("system:default", editor.draft.config.fontFamilyName)
            panel.click(Res.string.common_close)
            panel.settleDialog()
            panel.click(Res.string.cancel)
            panel.settleDialog()
            assertFalse(editor.state.editingText)
            assertTrue(editor.plans.isEmpty())
        }
    }

    @Test
    fun fontAndColorDialogsOwnEscapeAndCommitChordsWithoutTouchingTheDraft() {
        val editor = Editor()
        editor.show().use { panel ->
            panel.settleDialog()
            panel.type("Draft")
            for (button in listOf(Res.string.typography_font_lxgw_wenkai, Res.string.gradient_pick_color)) {
                panel.click(button)
                panel.settleDialog()
                assertTrue(editor.draft.pickerOpen)
                for (key in listOf(Key.Escape, Key.Enter, Key.S)) {
                    val event = KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = key != Key.Escape)
                    assertFalse(studioKey(editor.state, event, false, { error("cancel") }) { error("shortcut") })
                }
                panel.click(Res.string.common_close)
                panel.settleDialog()
                assertFalse(editor.draft.pickerOpen)
                assertTrue(editor.draft.active)
                assertEquals("Draft", editor.draft.config.text)
                assertTrue(editor.plans.isEmpty())
            }
        }
    }

    @Test
    fun directionAndNumberEntryKeepWindowShortcutsAwayFromTheEditor() {
        val editor = Editor()
        editor.show().use { panel ->
            panel.settleDialog()
            panel.type("Draft")
            panel.click(Res.string.typography_horizontal)
            panel.settleDialog()
            assertTrue(editor.draft.pickerOpen)
            panel.click(Res.string.typography_vertical_rtl)
            panel.settleDialog()
            assertFalse(editor.draft.pickerOpen)
            panel.click(Res.string.typography_props)
            panel.settleBrushTab()
            val size = panel.text("48px").boundsInRoot.center
            panel.click(size.x, size.y)
            panel.settleDialog()
            assertTrue(editor.draft.pickerOpen)
            assertTrue(editor.draft.config.isVertical)
            assertTrue(editor.plans.isEmpty())
        }
        assertFalse(editor.draft.pickerOpen)
    }

    @Test
    fun fullColorDialogKeepsTheBrushIsolatedUntilConfirmation() {
        val editor = Editor()
        editor.state.selectColor(Color.Red)
        editor.draft.change(editor.draft.config.copy(textColor = "#112233"))
        editor.show().use { panel ->
            panel.settleDialog()
            panel.click(Res.string.gradient_pick_color)
            panel.settleDialog()
            panel.text("#112233")
            panel.click(Res.string.common_close)
            panel.settleDialog()
            assertEquals(Color.Red, editor.state.color)
            panel.click(Res.string.gradient_pick_color)
            panel.settleDialog()
            panel.click(Res.string.common_confirm)
            panel.settleDialog()
            assertEquals("#112233", editor.state.color.paletteHex())
            assertEquals("#112233", editor.draft.config.textColor)
            assertTrue(editor.draft.active)
            assertTrue(editor.plans.isEmpty())
        }
    }
}
