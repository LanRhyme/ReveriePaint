// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import com.reverie.paint.model.CanvasTemplate
import com.reverie.paint.model.TemplateCatalog
import com.reverie.paint.studio.create.CanvasCreationPage
import com.reverie.paint.studio.create.CanvasPresetItem
import com.reverie.paint.studio.create.TemplateBrowser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioCreateSceneTest {
    private data class Created(
        val area: CanvasArea, val transparent: Boolean, val dpi: Int,
        val animation: Boolean = false, val pigment: Boolean = false,
    )

    private class Editor(
        width: Int = 1320, height: Int = 900, dark: Boolean = false, density: Density = Density(1.5f),
        presets: List<CanvasPresetItem> = emptyList(), maxLayers: (Int, Int) -> Int = { _, _ -> 20 },
        motion: RevoMotion = RevoMotion.Smooth,
    ) : AutoCloseable {
        var created: Created? = null
        var cancelled = false
        var backAction: (() -> Unit)? = null
        private var time = 0L
        private var visible by mutableStateOf(true)
        private val state = StudioState()
        var importPigment: Boolean? = null
        var opened: String? = null
        var importCategory: String? = null
        private val paper = CanvasTemplate("paper", "Paper 12", "Boards", "template.ora")
        private var catalog by mutableStateOf(TemplateCatalog().adding(paper))
        private val scene = ImageComposeScene(width, height, density) {
            RevoTheme(RevoStyle(dark = dark, motion = motion)) {
                if (visible) CanvasCreationPage(
                    state, 1600, 1100, presets, {}, 8, maxLayers,
                    back = { cancelled = true; visible = false },
                    importImage = { importPigment = it },
                    registerBack = { backAction = it },
                    templates = { modifier, wide ->
                        TemplateBrowser(
                            catalog, modifier, wide,
                            thumbnail = { null }, onImport = { importCategory = it },
                            onOpen = { opened = it.id }, onExport = {},
                            onEdit = { catalog = catalog.edited(it) },
                        )
                    },
                ) { area, flags, dpi ->
                    created = Created(area, flags.transparent, dpi, flags.animation, flags.pigmentMixing)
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

        private fun findOrNull(unmerged: Boolean, matches: (SemanticsConfiguration) -> Boolean): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull {
                visit(if (unmerged) it.unmergedRootSemanticsNode else it.rootSemanticsNode)
            }
        }

        private fun find(unmerged: Boolean = false, matches: (SemanticsConfiguration) -> Boolean) =
            assertNotNull(findOrNull(unmerged, matches))

        fun shows(id: StringResource): Boolean {
            val label = runBlocking { getString(id) }
            return findOrNull(unmerged = true) {
                it.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == label
            } != null
        }

        fun layout(id: StringResource, vararg args: Any): TextLayoutResult {
            val label = runBlocking { getString(id, *args) }
            val text = find(unmerged = true) {
                it.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == label
            }
            val results = mutableListOf<TextLayoutResult>()
            assertTrue(text.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) == true)
            return results.single()
        }

        private fun named(label: String) = find {
            SemanticsActions.OnClick in it && (
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
                )
        }

        fun named(id: StringResource) = named(runBlocking { getString(id) })

        private fun activate(node: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in node.config)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun click(id: StringResource) = activate(named(id))
        fun click(label: String) = activate(named(label))
        fun selected(label: String) = named(label).config[SemanticsProperties.Selected]
        fun hasSelection(label: String) = SemanticsProperties.Selected in named(label).config

        fun canActivate(id: StringResource): Boolean {
            val label = runBlocking { getString(id) }
            return findOrNull(unmerged = false) {
                SemanticsActions.OnClick in it && SemanticsProperties.Disabled !in it &&
                    (it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                        it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true)
            } != null
        }

        fun escape() {
            assertNotNull(backAction).invoke()
            render()
        }

        fun focusInput() {
            val input = find { SemanticsActions.SetText in it }
            assertTrue(input.config[SemanticsActions.RequestFocus].action?.invoke() == true)
            render()
            assertTrue(inputFocused())
        }

        fun inputFocused() = find { SemanticsActions.SetText in it }.config[SemanticsProperties.Focused]

        override fun close() = scene.close()
    }

    @Test fun onlyValidLowLayerCountsShowTheBudgetHintAndInvalidDimensionsCanBeCorrected() {
        Editor(height = 1350, maxLayers = { w, _ ->
            when (w) {
                2048 -> 9
                4096 -> 1
                8192 -> 0
                else -> 10
            }
        }).use { ui ->
            assertFalse(ui.shows(Res.string.create_layer_budget_hint))
            ui.click(Res.string.create_preset_square_2k)
            assertTrue(ui.shows(Res.string.create_layer_budget_hint))
            ui.click(Res.string.create_preset_square_4k)
            assertTrue(ui.shows(Res.string.create_layer_budget_hint))
            assertFalse(ui.shows(Res.string.create_layer_warning_low))
            ui.click("mm")
            ui.click("600")
            assertTrue(ui.shows(Res.string.create_pixel_error))
            assertFalse(ui.shows(Res.string.create_layer_budget_hint))
            assertTrue(SemanticsProperties.Disabled in ui.named(Res.string.create_title).config)
            ui.click("PX")
            ui.click(Res.string.create_preset_square_4k)
            ui.click("72")
            ui.click("mm")
            ui.click("600")
            assertTrue(ui.shows(Res.string.create_size_error))
            assertFalse(ui.shows(Res.string.create_pixel_error))
            assertFalse(ui.shows(Res.string.create_layer_budget_hint))
            ui.click("72")
            ui.click(Res.string.create_title)
            assertEquals(Created(CanvasArea(0, 0, 4096, 4096), false, 72), ui.created)
        }
    }

    @Test fun aSavedPresetKeepsItsSizeAcrossBudgetsAndShowsTheSingleLayerEstimateInMebibytes() {
        val wide = CanvasPresetItem(name = "Panorama", width = 8192, height = 2048, isCustom = true)
        Editor(660, 1350, presets = listOf(wide), maxLayers = { w, _ -> if (w == wide.width) 0 else 20 }).use { ui ->
            ui.click(Res.string.create_tab_my_presets)
            ui.click(wide.name)
            assertTrue(ui.shows(Res.string.create_over_budget))
            assertTrue(ui.shows(Res.string.create_pixel_error))
            assertTrue(SemanticsProperties.Disabled in ui.named(Res.string.create_title).config)
            ui.click(Res.string.create_adjust)
            assertTrue(ui.shows(Res.string.create_pixel_error))
            assertNull(ui.created)
        }
        Editor(height = 1350, presets = listOf(wide)).use { ui ->
            ui.click(Res.string.create_tab_my_presets)
            ui.click(wide.name)
            ui.render(24)
            assertContains(ui.layout(Res.string.create_large_canvas_warning_desc, 64).layoutInput.text.text, "64 MiB")
            ui.click(Res.string.create_title)
            ui.render(24)
            val dialog = ui.layout(Res.string.create_large_canvas_dialog_desc, 8192, 2048, 64)
            assertContains(dialog.layoutInput.text.text, "64 MiB")
            assertNull(ui.created)
        }
    }

    @Test fun templateLibraryKeepsSelectionSeparateFromCreationOnNarrowAndWideScreens() {
        for (width in listOf(660, 1660)) {
            Editor(width, 1200, dark = width == 660).use { ui ->
                ui.click(Res.string.create_mode_templates)
                ui.click(Res.string.template_import)
                assertEquals(com.reverie.paint.model.TemplateCategories.UNCATEGORIZED, ui.importCategory)
                ui.click(Res.string.template_batch_mode)
                assertTrue(ui.canActivate(Res.string.template_batch_select_all))
                assertFalse(ui.selected("Paper 12"))
                ui.click("Paper 12")
                assertTrue(ui.selected("Paper 12"))
                assertNull(ui.opened)
                ui.click(Res.string.template_batch_done)
                assertFalse(ui.hasSelection("Paper 12"))
                assertFalse(ui.canActivate(Res.string.template_batch_select_all))
                assertFalse(ui.canActivate(Res.string.template_batch_deselect_all))
                ui.render(32)
                assertFalse(ui.shows(Res.string.template_batch_select_all))
                ui.click("Paper 12")
                assertEquals("paper", ui.opened)
                assertNull(ui.created)
            }
        }
    }

    @Test fun escapeClosesSizeInputAndSaveDialogBeforeReturningToTheListThenLeaving() {
        Editor(660, 1200).use { ui ->
            ui.click(Res.string.create_preset_square_2k)
            ui.click(Res.string.create_adjust)
            ui.click("2048")
            ui.escape()
            ui.click(Res.string.create_save_preset_btn)
            ui.focusInput()
            ui.escape()
            ui.named(Res.string.create_save_preset_btn)
            ui.escape()
            assertFalse(ui.cancelled)
            ui.named(Res.string.create_adjust)
            ui.escape()
            assertTrue(ui.cancelled)
            assertNull(ui.backAction)
            assertNull(ui.created)
        }
    }

    @Test fun escapeReleasesTemplateSearchBeforeEndingBatchModeAndLeaving() {
        Editor(660, 1200).use { ui ->
            ui.click(Res.string.create_mode_templates)
            ui.click(Res.string.template_batch_mode)
            ui.focusInput()
            ui.escape()
            assertFalse(ui.inputFocused())
            ui.named(Res.string.template_batch_done)
            ui.escape()
            ui.named(Res.string.template_batch_mode)
            assertFalse(ui.cancelled)
            ui.escape()
            assertTrue(ui.cancelled)
            assertNull(ui.backAction)
            assertNull(ui.opened)
        }
    }

    @Test fun currentScreenDimensionsAreTheInitialPreset() {
        Editor().use { ui ->
            ui.click(Res.string.create_title)
            assertEquals(Created(CanvasArea(0, 0, 1600, 1100), false, 300), ui.created)
        }
    }

    @Test fun presetLineSpacingDoesNotAccumulateFontFallbackOffsets() {
        val scales = listOf(Density(1f), Density(1f, 0.85f), Density(1f, 1.3f), Density(1.5f), Density(2f, 1.3f))
        for (scale in scales) with(scale) {
            Editor(950.dp.roundToPx(), 620.dp.roundToPx(), density = scale).use { ui ->
                // Two Material body lines with a 3dp gap, or the thumbnail at small font sizes.
                val textHeight = 2 * 24.sp.roundToPx() + 3.dp.roundToPx()
                val height = 2 * 11.dp.roundToPx() + maxOf(44.dp.roundToPx(), textHeight)
                val stride = height + 8.dp.roundToPx()
                fun verify() {
                    val first = ui.named(Res.string.create_preset_current_screen)
                    val second = ui.named(Res.string.create_preset_square_2k)
                    val third = ui.named(Res.string.create_preset_square_4k)
                    assertEquals(height, first.size.height, scale.toString())
                    assertEquals(height, second.size.height, scale.toString())
                    assertEquals(first.positionInRoot.y + stride, second.positionInRoot.y, scale.toString())
                    assertEquals(first.positionInRoot.y + 2 * stride, third.positionInRoot.y, scale.toString())
                }
                verify()
                ui.click(Res.string.create_preset_square_2k)
                verify()
                ui.click("72")
                verify()
                ui.click(Res.string.create_title)
                assertEquals(Created(CanvasArea(0, 0, 2048, 2048), false, 72), ui.created)
            }
        }
    }

    @Test fun dimensionHintLabelsTheOtherUnitAndFollowsTheSelectedResolution() {
        Editor(1320, 1200).use { ui ->
            ui.layout(Res.string.create_print_size_format, "135.5 × 93.1 mm")
            ui.click("72")
            ui.layout(Res.string.create_print_size_format, "564.4 × 388.1 mm")
            ui.click("mm")
            ui.layout(Res.string.create_pixel_size_format, 1600, 1100)
        }
    }

    @Test fun optionHintsKeepTheirLineHeightAfterChangingAnimationAndEditingDpi() {
        val scales = listOf(Density(1f), Density(1f, 0.85f), Density(1f, 1.3f), Density(1.5f), Density(2f, 1.3f))
        for (scale in scales) with(scale) {
            Editor(810.dp.roundToPx(), 850.dp.roundToPx(), density = scale).use { ui ->
                fun verify(animationHint: StringResource) {
                    for (hint in listOf(Res.string.create_pigment_mixing_hint, animationHint)) {
                        val layout = ui.layout(hint)
                        assertFalse(layout.didOverflowHeight)
                        for (index in 0 until layout.lineCount) {
                            assertFalse(layout.isLineEllipsized(index))
                            assertTrue(layout.getLineRight(index) <= layout.size.width + 1f)
                        }
                        assertEquals(layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1))
                        assertEquals(layout.lineCount * 15.sp.roundToPx(), layout.size.height, scale.toString())
                    }
                    val pigment = ui.named(Res.string.pigment_mixing)
                    val animation = ui.named(Res.string.home_quick_preset_animation)
                    assertEquals(pigment.size.height, animation.size.height)
                    assertEquals(
                        pigment.positionInRoot.y + pigment.size.height + 12.dp.roundToPx(),
                        ui.named(Res.string.transparent).positionInRoot.y,
                    )
                }
                verify(Res.string.create_anim_single_frame)
                ui.click("300")
                ui.escape()
                ui.click("72")
                ui.click(Res.string.transparent)
                ui.click(Res.string.pigment_mixing)
                ui.click(Res.string.home_quick_preset_animation)
                verify(Res.string.create_anim_timeline_active)
                ui.click(Res.string.create_title)
                assertEquals(Created(CanvasArea(0, 0, 1600, 1100), true, 72, true, true), ui.created)
            }
        }
    }

    @Test fun aSharedSystemPresetChangesTheCreatedRaster() {
        Editor(dark = true).use { ui ->
            ui.click(Res.string.create_preset_square_2k)
            ui.click(Res.string.create_title)
            assertEquals(Created(CanvasArea(0, 0, 2048, 2048), false, 300), ui.created)
        }
    }

    @Test fun sharedPigmentAndAnimationSwitchesSurvivePresetChangesAndResizing() {
        for (width in listOf(660, 1600)) {
            Editor(width, 1200).use { ui ->
                ui.click(Res.string.pigment_mixing)
                ui.click(Res.string.home_quick_preset_animation)
                ui.click(Res.string.create_preset_square_2k)
                ui.click(Res.string.create_title)
                assertEquals(Created(CanvasArea(0, 0, 2048, 2048), false, 300, true, true), ui.created)
            }
        }
    }

    @Test fun openingOrLeavingThePageDoesNotCreateADocument() {
        Editor().use { ui ->
            ui.click(Res.string.create_from_image)
            assertEquals(false, ui.importPigment)
            ui.click(Res.string.pigment_mixing)
            ui.click(Res.string.home_quick_preset_animation)
            ui.click(Res.string.create_from_image)
            assertEquals(true, ui.importPigment)
            ui.click(Res.string.common_back)
            assertTrue(ui.cancelled)
            assertNull(ui.created)
        }
    }

    @Test fun sameSizePresetsKeepTheLastChosenCardAfterVisitingTheInspector() {
        val first = CanvasPresetItem("a", "First", 850, 550, isCustom = true)
        val second = first.copy(id = "b", name = "Second")
        for (motion in RevoMotion.entries) {
            Editor(660, 1100, presets = listOf(first, second), motion = motion).use { ui ->
                ui.click(Res.string.create_tab_my_presets)
                ui.click(second.name)
                assertFalse(ui.selected(first.name))
                assertTrue(ui.selected(second.name))
                ui.click(Res.string.create_adjust)
                ui.click(Res.string.common_back)
                ui.render(40)
                assertFalse(ui.selected(first.name))
                assertTrue(ui.selected(second.name))
                ui.click(first.name)
                assertTrue(ui.selected(first.name))
                assertFalse(ui.selected(second.name))
                assertNull(ui.created)
            }
        }
    }

    @Test fun narrowWindowsSwitchBetweenTheListAndTheInspectorWithoutLosingDimensions() {
        Editor(660, 960).use { ui ->
            ui.click(Res.string.create_preset_square_2k)
            ui.click(Res.string.create_adjust)
            ui.click(Res.string.create_title)
            assertEquals(Created(CanvasArea(0, 0, 2048, 2048), false, 300), ui.created)
        }
    }

    @Test fun theCompactTransparencySwitchRemainsSelectedWhenCustomizingSize() {
        Editor(660, 960).use { ui ->
            ui.click(Res.string.transparent)
            ui.click(Res.string.create_adjust)
            ui.click(Res.string.common_back)
            assertFalse(ui.cancelled)
            ui.click(Res.string.create_title)
            assertEquals(Created(CanvasArea(0, 0, 1600, 1100), true, 300), ui.created)
        }
    }

    @Test fun shortAndNarrowWindowsKeepTheCreateActionVisible() {
        for (width in listOf(480, 1230)) {
            Editor(width, 555).use { ui ->
                val create = ui.named(Res.string.create_title).boundsInRoot
                assertTrue(create.height > 0 && create.bottom <= 555)
                ui.click(Res.string.create_title)
                assertEquals(Created(CanvasArea(0, 0, 1600, 1100), false, 300), ui.created)
            }
        }
    }
}
