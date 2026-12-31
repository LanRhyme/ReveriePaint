// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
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

class StudioBrushPackPickerSceneTest {
    private val imports = mutableListOf<Set<Int>>()
    private var dismissals = 0
    private val brushes = List(300) { index ->
        if (index == 284) StudioBrushPackChoice("Clouds", "Skies", 1, 512, StudioBrushPackKind.Sampled)
        else StudioBrushPackChoice("Brush $index", "Basic", index + 1, 12, StudioBrushPackKind.Round)
    }

    @Composable
    private fun Picker(choices: List<StudioBrushPackChoice>, capacity: Int = 2) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioBrushPackPicker(choices, capacity, { imports += it }, { dismissals++ })
        }
    }

    private fun bundle(choices: List<StudioBrushPackChoice>, capacity: Int) = Panel(320, 480) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioBrushPackPicker(
                choices, capacity, { imports += it }, { dismissals++ }, title = Res.string.stamp_picker_title,
            )
        }
    }

    private fun label(id: StringResource, vararg args: Any) = runBlocking { getString(id, *args) }

    private fun Panel.tap(value: String) {
        val point = text(value).boundsInRoot.center
        click(point.x, point.y)
        settleDialog()
    }

    private fun Panel.enabled(value: String) =
        generateSequence(text(value)) { it.parent }.none { SemanticsProperties.Disabled in it.config }

    @Test fun aSmallPackOffersAllOrAnExplicitSubsetBeforeAnyImport() {
        val choices = brushes.take(3)
        bundle(choices, 20).use { panel ->
            panel.settleDialog()
            assertFalse(panel.enabled(label(Res.string.common_import)))
            panel.click(Res.string.brush_batch_select_all)
            panel.text(label(Res.string.abr_picker_status, 3, 17, 3))
            panel.tap("Brush 1")
            panel.click(Res.string.common_import)
        }
        assertEquals(listOf(0, 2), imports.single().toList())
    }

    @Test fun lazyResultsKeepHiddenSelectionsAndAllowDeselectingAtCapacity() {
        Panel(620, 620) { Picker(brushes) }.use { panel ->
            panel.settleDialog()
            panel.text(label(Res.string.abr_picker_title))
            panel.text(label(Res.string.abr_picker_status, 0, 2, 300))
            panel.text(label(Res.string.abr_picker_first, 2))
            assertFalse(panel.enabled(label(Res.string.common_import)))
            assertNull(panel.findControl {
                it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == "Clouds" } == true
            })
            panel.type("sKiEs")
            panel.text(label(Res.string.abr_picker_ordinal, 1))
            panel.text(label(Res.string.abr_picker_tip, 512, label(Res.string.abr_picker_sampled)))
            panel.tap("Clouds")
            panel.type("Brush")
            panel.tap("Brush 0")
            panel.text(label(Res.string.abr_picker_status, 2, 0, 300))
            assertFalse(panel.enabled("Brush 1"))
            assertTrue(panel.enabled("Brush 0"))
            panel.tap("Brush 0")
            assertTrue(panel.enabled("Brush 1"))
            panel.type("missing")
            panel.text(label(Res.string.abr_picker_empty))
            panel.type("Brush 1")
            panel.tap(label(Res.string.abr_picker_more, 1))
            panel.click(Res.string.common_import)
            assertEquals(listOf(1, 284), imports.single().toList())
            assertEquals(0, dismissals)
        }
    }

    @Test fun narrowBundlePickerKeepsSourceOrderAndOnlyShowsKnownDiameters() {
        val choices = listOf(
            StudioBrushPackChoice("Ink", "Sun.revquill", 1, null, StudioBrushPackKind.Tip),
            StudioBrushPackChoice("Mist", "Sun.revquill", 2, 73, StudioBrushPackKind.Preset),
            StudioBrushPackChoice("Ink", "Moon.revquill", 1, null, StudioBrushPackKind.Preset),
        )
        bundle(choices, 2).use { panel ->
            panel.settleDialog()
            panel.text(label(Res.string.stamp_picker_title))
            assertFalse(panel.enabled(label(Res.string.common_import)))
            panel.type("MOON")
            val preset = label(Res.string.stamp_bundle_preset)
            panel.text(preset)
            panel.tap("Ink")
            panel.type("sun")
            panel.text(label(Res.string.abr_picker_tip, 73, preset))
            val plain = label(Res.string.stamp_bundle_plain)
            val bounds = panel.text(plain).boundsInRoot
            assertTrue(bounds.width > 4 && bounds.right <= 320, bounds.toString())
            panel.tap(plain)
            panel.text(label(Res.string.abr_picker_status, 2, 0, 3))
            assertFalse(panel.enabled("Mist"))
            panel.click(Res.string.common_import)
            assertEquals(listOf(0, 2), imports.single().toList())
            assertEquals(0, dismissals)
        }
    }

    @Test fun emptyBundleAndFullLibraryBothKeepCancelAvailable() {
        val tip = StudioBrushPackChoice("Ink", "Brushes.revquill", 1, null, StudioBrushPackKind.Tip)
        val empty = emptyList<StudioBrushPackChoice>() to StudioStamps.MAX_STAMPS
        for ((choices, capacity) in listOf(empty, listOf(tip) to 0)) {
            bundle(choices, capacity).use { panel ->
                panel.settleDialog()
                if (choices.isEmpty()) panel.text(label(Res.string.abr_picker_empty))
                else assertFalse(panel.enabled(tip.name))
                assertFalse(panel.enabled(label(Res.string.abr_picker_matches)))
                assertFalse(panel.enabled(label(Res.string.common_import)))
                panel.click(Res.string.common_cancel)
            }
        }
        assertTrue(imports.isEmpty())
        assertEquals(2, dismissals)
    }

    @Test fun narrowWindowKeepsLongNamesAndActionsSeparateAndClearDoesNotCancel() {
        val name = "Long brush name ".repeat(16)
        val pack = "Collection ".repeat(20)
        val choices = listOf(
            StudioBrushPackChoice(name, pack, 121, 73, StudioBrushPackKind.Round),
            StudioBrushPackChoice("Fine", pack, 122, 10, StudioBrushPackKind.Sampled),
            brushes.first(),
        )
        Panel(320, 460) { Picker(choices) }.use { panel ->
            panel.settleDialog()
            val ordinal = label(Res.string.abr_picker_ordinal, 121)
            val tip = label(Res.string.abr_picker_tip, 73, label(Res.string.abr_picker_round))
            for (text in listOf(name, pack, ordinal, tip, label(Res.string.common_import))) {
                val bounds = panel.text(text).boundsInRoot
                assertTrue(bounds.width > 4 && bounds.height > 4, bounds.toString())
                assertTrue(bounds.left >= 0 && bounds.right <= 320 && bounds.bottom <= 460, bounds.toString())
            }
            panel.type("Collection")
            panel.click(Res.string.abr_picker_matches)
            panel.text(label(Res.string.abr_picker_status, 2, 0, 3))
            panel.click(Res.string.abr_picker_clear)
            assertFalse(panel.enabled(label(Res.string.common_import)))
            panel.click(Res.string.settings_search_clear)
            panel.tap(name)
            panel.click(Res.string.common_cancel)
            assertEquals(1, dismissals)
            assertTrue(imports.isEmpty())
        }
    }

    @Test fun replacingTheImportSourceResetsQueryAndSelection() {
        val choices = mutableStateOf(brushes)
        Panel(520, 510) { Picker(choices.value) }.use { panel ->
            panel.settleDialog()
            panel.type("Skies")
            panel.tap("Clouds")
            assertTrue(panel.enabled(label(Res.string.common_import)))
            choices.value = brushes.take(3)
            panel.settleDialog()
            panel.text("Brush 0")
            panel.text(label(Res.string.abr_picker_status, 0, 2, 3))
            assertFalse(panel.enabled(label(Res.string.common_import)))
        }
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun keyboardCanSelectAndConfirmButCannotImportAnEmptySelection() {
        val scene = ImageComposeScene(560, 520) { Picker(brushes) }
        var time = 0L
        fun render() {
            repeat(6) {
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
        fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }
        fun searchFocused() = find { SemanticsActions.SetText in it }?.config?.getOrNull(SemanticsProperties.Focused)
        fun assertButtonFocused(value: String) {
            val node = assertNotNull(find {
                it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == value } == true
            }, value)
            assertTrue(generateSequence(node) { it.parent }.any {
                it.config.getOrNull(SemanticsProperties.Focused) == true
            }, "Expected keyboard focus on $value")
        }
        try {
            render()
            assertEquals(true, searchFocused(), "Opening the picker should focus search")
            press(Key.Enter, ctrl = true)
            assertTrue(imports.isEmpty())
            press(Key.Tab)
            assertButtonFocused(label(Res.string.abr_picker_first, 2))
            press(Key.Enter)
            assertEquals(true, searchFocused(), "Selecting the remaining brushes should return focus to search")
            press(Key.Tab)
            assertButtonFocused(label(Res.string.abr_picker_clear))
            press(Key.F, ctrl = true)
            assertEquals(true, searchFocused(), "Ctrl+F should return to search")
            press(Key.Enter, ctrl = true)
            assertEquals(listOf(setOf(0, 1)), imports)
            press(Key.Escape)
            assertEquals(1, dismissals)
        } finally {
            scene.close()
        }
    }
}
