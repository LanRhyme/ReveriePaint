// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.*
import kotlin.test.*

class StudioPanelSceneTest {
    private val defaults = PanelDefaults(5f, 0xff172636.toInt(), 12f, 12f, 0xfffedbee.toInt(), false, 6f)
    private val first = PanelMeta(
        insetForDefaultGaps(PanelBounds(0f, 0f, 300f, 400f), 40f, 40f),
        PanelStyle(), true, panelId = 10L, drawId = -5004L,
    )
    private val last = first.copy(quad = first.quad.movedBy(Point2D(300f, 0f)), panelId = 11L)
    private val group = StudioPanelGroup(50L, "Ink", listOf(first, last), true, maxPanels = 3)
    private val locked = group.copy(id = 55L, name = "Locked", editable = false)
    private var page by mutableStateOf(StudioPanelPage(600, 400, defaults, listOf(group, locked), group.id, 6))
    private val back = mutableListOf<() -> Unit>()
    private val edits = mutableListOf<StudioPanelEdit>()
    private val state = StudioState().also { it.color = Color.Magenta }
    private var dismissed = false

    private fun scene(width: Int = 960, height: Int = 660, dark: Boolean = false) = Panel(width, height) {
        CompositionLocalProvider(LocalPageDismiss provides back) {
            RevoTheme(RevoStyle(dark = dark, motion = RevoMotion.Off)) {
                StudioPanelDialog(state, page, { edits += it }, { dismissed = true })
            }
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun SemanticsConfiguration.has(value: String) =
        getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true ||
            getOrNull(SemanticsProperties.ContentDescription)?.contains(value) == true

    private fun Panel.action(id: StringResource, tab: Boolean? = null): SemanticsNode {
        val text = label(id)
        return control {
            it.has(text) && SemanticsActions.OnClick in it &&
                (tab == null || tab == (SemanticsProperties.Selected in it))
        }
    }

    private fun Panel.activate(node: SemanticsNode) {
        assertFalse(SemanticsProperties.Disabled in node.config)
        assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
        settleDialog()
    }

    private fun Panel.activate(id: StringResource, tab: Boolean? = null) = activate(action(id, tab))

    private fun Panel.count(id: StringResource, count: Int) {
        val axis = label(id)
        val row = control { it.has(axis) && SemanticsProperties.SelectableGroup in it }
        val choices = row.children.flatMap { it.children }
        activate(choices.first { it.config.has(count.toString()) })
    }

    private fun Panel.slide(id: StringResource, next: Float) {
        val value = label(id)
        val slider = control { it.has(value) && SemanticsActions.SetProgress in it }
        assertTrue(slider.config[SemanticsActions.SetProgress].action?.invoke(next) == true)
        settleDialog()
    }

    private fun Panel.point(x: Int, y: Int, frame: PanelBounds = PanelBounds(0f, 0f, 600f, 400f)): Offset {
        val label = label(Res.string.panel_tool_preview)
        val box = control { it.has(label) }.boundsInRoot
        val scale = assertNotNull(
            CanvasFit.scale(box.width.toInt(), box.height.toInt(), frame.width.toInt(), frame.height.toInt(), false),
        )
        return box.center + Offset((x - frame.center.x) * scale, (y - frame.center.y) * scale)
    }

    private fun Panel.drag(from: Offset, to: Offset) {
        pointer(PointerEventType.Press, from)
        pointer(PointerEventType.Move, to)
        pointer(PointerEventType.Release, to)
        settleDialog()
    }

    @Test fun theShortWindowShowsTheGridAndKeepsCreateOutsideTheScroller() {
        page = page.copy(activeGroupId = null)
        scene(650, 345).use { ui ->
            val create = ui.action(Res.string.common_create, tab = false)
            assertTrue(create.boundsInRoot.height >= 24f && create.boundsInRoot.bottom <= 345f)
            assertTrue(ui.text(label(Res.string.panel_tool_columns)).boundsInRoot.height > 0f)
            ui.count(Res.string.panel_tool_rows, 3)
            ui.count(Res.string.panel_tool_columns, 4)
            ui.text(label(Res.string.panel_tool_capacity, 12, 6))
            assertTrue(SemanticsProperties.Disabled in ui.action(Res.string.common_create, false).config)
            ui.count(Res.string.panel_tool_columns, 2)
            ui.slide(Res.string.panel_tool_h_gap, 20f)
            val scroll = ui.control { SemanticsProperties.VerticalScrollAxisRange in it }
            assertTrue(scroll.config[SemanticsActions.ScrollBy].action?.invoke(0f, 5000f) == true)
            repeat(4) { ui.settleDialog() }
            assertTrue(ui.action(Res.string.panel_tool_fill).boundsInRoot.height > 0f)
            ui.activate(Res.string.panel_tool_fill)
            ui.activate(Res.string.panel_tool_crop)
            ui.activate(Res.string.common_create, false)
            val result = assertIs<StudioPanelEdit.Create>(edits.single())
            assertEquals(6, result.quads.size)
            assertEquals(defaults.copy(hGap = 20f, cropEnabled = false, fillEnabled = true), result.defaults)
            assertFalse(dismissed)
        }
        assertEquals(0, state.inputDialogCount)
    }

    @Test fun theDarkThemePreviewUsesTheChosenFillAnInsetBorderAndRoundedCorners() {
        val style = defaults.copy(fillEnabled = true, borderWidth = 24f, cornerRadius = 42f)
        page = page.copy(groups = emptyList(), activeGroupId = null, defaults = style)
        scene(dark = true).use { ui ->
            ui.settleDialog()
            val sample = ui.pixels()
            fun argb(x: Int, y: Int): Int {
                val at = ui.point(x, y)
                return sample[at.x.toInt(), at.y.toInt()].toArgb()
            }
            assertEquals(style.fillColor, argb(300, 200))
            assertEquals(style.borderColor, argb(24, 200))
            assertNotEquals(style.borderColor, argb(14, 14))
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun dragAndCornerEditsAreLocalUntilTheGroupRedrawIsConfirmed() {
        scene().use { ui ->
            ui.drag(ui.point(120, 160), ui.point(140, 170))
            ui.activate(Res.string.undo)
            assertTrue(SemanticsProperties.Disabled in ui.action(Res.string.common_apply).config)
            ui.activate(Res.string.redo)
            val inside = ui.point(480, 180)
            ui.click(inside.x, inside.y)
            ui.settleDialog()
            ui.text(label(Res.string.panel_tool_selected, 2, 2))
            ui.drag(ui.point(340, 40), ui.point(352, 70))
            ui.slide(Res.string.panel_tool_radius, 18f)
            ui.activate(Res.string.panel_tool_group_crop)
            ui.activate(Res.string.common_apply)
            ui.text(label(Res.string.panel_tool_rebuild))
            assertTrue(edits.isEmpty())
            ui.activate(Res.string.common_apply)
            val result = assertIs<StudioPanelEdit.Update>(edits.single())
            assertEquals(group.id, result.groupId)
            assertEquals(listOf(10L, 11L), result.panels.map { it.panelId })
            val (a, b) = result.panels
            assertEquals(60f, a.quad.bounds().left, 0.05f)
            assertEquals(50f, a.quad.bounds().top, 0.05f)
            assertEquals(first.style, a.style)
            assertEquals(352f, b.quad.corners.first().x, 0.05f)
            assertEquals(70f, b.quad.corners.first().y, 0.05f)
            assertEquals(last.quad.corners.drop(1), b.quad.corners.drop(1))
            assertEquals(18f, b.style.cornerRadius)
            assertTrue(result.panels.none { it.cropEnabled })
        }
    }

    @Test fun cuttingByLineKeepsExistingPanelsAndShowsTheGroupLimitOnANarrowScreen() {
        page = page.copy(capacity = 0)
        scene(390, 545).use { ui ->
            ui.activate(Res.string.panel_tool_split)
            ui.drag(ui.point(111, 5), ui.point(111, 395))
            ui.text(label(Res.string.panel_tool_full))
            val apply = ui.action(Res.string.common_apply)
            assertTrue(apply.boundsInRoot.bottom <= 545f && apply.boundsInRoot.height > 28f)
            ui.activate(apply)
            ui.activate(Res.string.common_apply)
            val result = assertIs<StudioPanelEdit.Update>(edits.single())
            assertEquals(listOf(10L, 11L, 0L), result.panels.map { it.panelId })
            assertEquals(group.panels.last(), result.panels[1])
            assertEquals(-5004L, result.panels.last().drawId)
            assertEquals(105f, result.panels.last().quad.bounds().right, 0.05f)
        }
    }

    @Test fun lockedGroupsAreInspectableButHaveNoApplyOrSplit() {
        page = page.copy(activeGroupId = locked.id)
        scene(370, 515).use { ui ->
            ui.text(label(Res.string.panel_tool_locked))
            val apply = label(Res.string.common_apply)
            val split = label(Res.string.panel_tool_split)
            assertNull(ui.findControl { it.has(apply) || it.has(split) })
            ui.drag(ui.point(460, 200), ui.point(480, 230))
            ui.text(label(Res.string.panel_tool_selected, 2, 2))
            ui.activate(Res.string.common_close)
            assertTrue(dismissed)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun changingTargetsRequiresDiscardAndBackDismissesTheInnermostDialog() {
        scene().use { ui ->
            ui.activate(Res.string.panel_tool_border_color)
            assertEquals(2, state.inputDialogCount)
            ui.slide(Res.string.opacity, .25f)
            back.last().invoke()
            ui.settleDialog()
            assertEquals(Color.Magenta, state.color)
            assertEquals(1, state.inputDialogCount)
            assertTrue(SemanticsProperties.Disabled in ui.action(Res.string.common_apply).config)
            ui.activate(Res.string.panel_tool_fill)
            ui.activate(Res.string.common_create, tab = true)
            ui.text(label(Res.string.panel_tool_discard))
            back.last().invoke()
            ui.settleDialog()
            assertFalse(dismissed)
            ui.text(label(Res.string.panel_tool_fill_color))
            ui.activate(Res.string.common_create, tab = true)
            ui.activate(Res.string.common_discard)
            ui.text(label(Res.string.panel_tool_new_hint))
            back.last().invoke()
            ui.settleDialog()
            assertTrue(dismissed)
            assertTrue(edits.isEmpty())
        }
        assertTrue(back.isEmpty())
        assertEquals(0, state.inputDialogCount)
    }

    @Test fun aCroppedPanelCanStillBeAdjustedByItsOffPageHandle() {
        val old = first.copy(quad = first.quad.movedBy(Point2D(-100f, 0f)))
        page = page.copy(groups = listOf(group.copy(panels = listOf(old))))
        val frame = PanelBounds(-60f, 0f, 600f, 400f)
        scene().use { ui ->
            ui.drag(ui.point(-60, 40, frame), ui.point(-32, 60, frame))
            ui.activate(Res.string.common_apply)
            ui.activate(Res.string.common_apply)
            val quad = assertIs<StudioPanelEdit.Update>(edits.single()).panels.single().quad
            assertEquals(-32f, quad.corners[0].x, .05f)
            assertEquals(60f, quad.corners[0].y, .05f)
            assertEquals(old.quad.corners.drop(1), quad.corners.drop(1))
        }
    }

    @Test fun theColorPickerChangesOnlyTheSelectedBorderAndKeepsTheBrushColor() {
        scene().use { ui ->
            ui.activate(Res.string.panel_tool_border_color)
            ui.slide(Res.string.opacity, .25f)
            ui.activate(Res.string.common_confirm)
            ui.activate(Res.string.common_apply)
            ui.activate(Res.string.common_apply)
            val result = assertIs<StudioPanelEdit.Update>(edits.single())
            val argb = assertNotNull(result.panels.first().style.borderColor)
            assertEquals(64, argb ushr 24)
            assertEquals(defaults.borderColor and 0xffffff, argb and 0xffffff)
            assertEquals(last, result.panels.last())
            assertEquals(Color.Magenta, state.color)
        }
    }

    @Test fun switchingGroupsUsesTheSelectedIdentityAndRequiresDiscardingAnEditedDraft() {
        page = page.copy(groups = listOf(group, locked.copy(name = group.name)))
        scene().use { ui ->
            ui.activate(Res.string.panel_tool_fill)
            ui.activate(ui.text(label(Res.string.panel_tool_group, 1, group.name)))
            val second = ui.text(label(Res.string.panel_tool_group, 2, group.name))
            ui.activate(generateSequence(second) { it.parent }.first { SemanticsActions.OnClick in it.config })
            ui.text(label(Res.string.panel_tool_discard))
            ui.activate(Res.string.common_discard)
            ui.text(label(Res.string.panel_tool_locked))
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun aNewPageWhileConfirmingCannotRetargetOldEdits() {
        scene().use { ui ->
            ui.activate(Res.string.panel_tool_split)
            ui.activate(Res.string.panel_tool_horizontal)
            ui.activate(Res.string.common_apply)
            page = page.copy(activeGroupId = locked.id)
            ui.settleDialog()
            ui.text(label(Res.string.panel_tool_locked))
            assertTrue(edits.isEmpty())
        }
    }
}
