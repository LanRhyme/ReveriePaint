// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioTypographyPanelSceneTest {
    private class Editor {
        var config by mutableStateOf(TypographyConfig())
        var visible by mutableStateOf(true)
        var trigger by mutableStateOf(0)
        var focused = false
        var requests = 0
        var anchor: Rect? = null
        var confirmed: TypographyConfig? = null
        var cancelled = false

        fun open(width: Int = 760) = Panel(width, 540) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                if (visible) {
                    PaintingToolFloatPanel {
                        StudioTypographyPanel(
                            config = config,
                            fontName = "WenKai (Built-in)",
                            focusTrigger = trigger,
                            onChange = { config = it },
                            onFont = { requests++ },
                            onColor = { anchor = it },
                            onConfirm = { confirmed = config },
                            onCancel = { cancelled = true },
                            onInputFocus = { focused = it },
                        )
                    }
                }
            }
        }
    }

    private fun Panel.clickText(value: String) {
        val point = text(value).boundsInRoot.center
        click(point.x, point.y)
    }

    private fun Panel.choose(trigger: StringResource, option: StringResource) {
        click(trigger)
        settleDialog()
        click(option)
        settleDialog()
    }

    @Test
    fun narrowInputTracksFocusClearsAndReleasesKeyboardOwnershipOnDismissal() {
        val editor = Editor()
        editor.open(324).use { panel ->
            panel.text(runBlocking { getString(Res.string.typography_empty_placeholder) })
            assertFalse(editor.focused)
            editor.trigger++
            panel.settleDialog()
            assertTrue(editor.focused)
            panel.type("第一行\nWenKai 🌙")
            assertEquals("第一行\nWenKai 🌙", editor.config.text)
            panel.click(Res.string.clear)
            assertEquals("", editor.config.text)
            assertTrue(editor.focused)
            editor.visible = false
            panel.settleDialog()
            assertFalse(editor.focused)
        }
    }

    @Test
    fun fontAndColorUseHostCallbacksAndCancelDoesNotConfirmTheDraft() {
        val editor = Editor()
        editor.open().use { panel ->
            panel.clickText("WenKa")
            assertEquals(1, editor.requests)
            panel.click(Res.string.gradient_pick_color)
            val rect = assertNotNull(editor.anchor)
            assertEquals(28f, rect.width)
            assertEquals(28f, rect.height)
            panel.click(Res.string.cancel)
            assertTrue(editor.cancelled)
            assertNull(editor.confirmed)
        }
    }

    @Test
    fun directionMenusKeepReadingOrderAcrossHorizontalLayoutAndSupportAllAlignments() {
        val editor = Editor()
        editor.open().use { panel ->
            panel.choose(Res.string.typography_horizontal, Res.string.typography_vertical_ltr)
            assertTrue(editor.config.isVertical)
            assertFalse(editor.config.verticalRtl)
            panel.choose(Res.string.typography_vertical, Res.string.typography_horizontal)
            assertFalse(editor.config.isVertical)
            assertFalse(editor.config.verticalRtl)
            panel.choose(Res.string.typography_horizontal, Res.string.typography_vertical_rtl)
            assertTrue(editor.config.isVertical && editor.config.verticalRtl)
            panel.choose(Res.string.typography_align_left, Res.string.typography_align_center)
            assertEquals(1, editor.config.alignment)
            panel.choose(Res.string.typography_align_center, Res.string.typography_align_right)
            assertEquals(2, editor.config.alignment)
            panel.choose(Res.string.typography_align_right, Res.string.typography_align_left)
            assertEquals(0, editor.config.alignment)
        }
    }

    @Test
    fun styleAndSnapChangesRemainInDraftAcrossDrawerTogglesUntilConfirmed() {
        val editor = Editor()
        editor.open().use { panel ->
            panel.type("Test")
            panel.click(Res.string.typography_props)
            panel.settleBrushTab()
            panel.text("48px")
            panel.text("0px")
            panel.text("1.2x")
            for (label in listOf("B", "I", "U")) panel.clickText(label)
            panel.click(Res.string.typography_snap)
            assertTrue(editor.config.isBold && editor.config.isItalic && editor.config.isUnderline)
            assertFalse(editor.config.snapEnabled)
            panel.click(Res.string.typography_collapse)
            panel.settleBrushTab()
            assertNull(editor.confirmed)
            panel.click(Res.string.confirm)
            assertEquals(editor.config, editor.confirmed)
            assertEquals("Test", editor.confirmed?.text)
            assertFalse(editor.cancelled)
        }
    }
}
