// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioFilterGestureSceneTest {
    private class Preview(content: @Composable () -> Unit) : AutoCloseable {
        private val scene = ImageComposeScene(824, 600, coroutineContext = Dispatchers.Unconfined) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) { content() }
        }
        private var time = 0L

        init { render() }

        fun render() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        fun find(id: StringResource) = find(runBlocking { getString(id) })

        fun find(label: String): SemanticsNode {
            fun visit(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }, label)
        }

        fun dismissInput() {
            val before = scene.semanticsOwners.size
            click(Res.string.cancel)
            // The text field leaves composition before the closing dialog releases keyboard focus.
            repeat(30) {
                if (scene.semanticsOwners.size < before) return
                render()
            }
            fail("Numeric input still owns a dialog")
        }

        fun click(id: StringResource) = click(find(id))

        fun click(node: SemanticsNode) {
            val action = generateSequence(node) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(action)())
            render()
        }

        @OptIn(InternalComposeUiApi::class)
        fun key(key: Key, ctrl: Boolean = false, release: Boolean = false) {
            val type = if (release) KeyEventType.KeyUp else KeyEventType.KeyDown
            scene.sendKeyEvent(KeyEvent(key, type, isCtrlPressed = ctrl))
            render()
        }

        fun pointer(type: PointerEventType, x: Int, secondary: Boolean = false) {
            scene.sendPointerEvent(
                type, Offset(x.toFloat(), 300f), type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(
                    isPrimaryPressed = !secondary && type != Release,
                    isSecondaryPressed = secondary && type != Release,
                ),
                button = if (type == Move) null else if (secondary) PointerButton.Secondary else PointerButton.Primary,
            )
            render()
        }

        fun waitForCompare(active: () -> Boolean) {
            val start = System.nanoTime()
            while (!active() && System.nanoTime() - start < 3_000_000_000L) {
                Thread.sleep(15)
                render()
            }
            assertTrue(active())
        }

        override fun close() = scene.close()
    }

    @Test fun blurCategoryShortcutOpensTheGroupAndBackReturnsToTheLibrary() {
        val state = StudioState()
        val requests = mutableListOf<PixelFilterPreview>()
        var dismissed = 0
        Preview {
            StudioPixelFilterDialog(
                state, null, requests::add, { fail("Unexpected commit") }, { dismissed++ },
                entry = Command.FilterCategoryBlur,
            )
        }.use { ui ->
            ui.find(Res.string.filter_cat_blur_smooth)
            ui.find(Res.string.filter_name_gaussian_blur)
            ui.click(Res.string.common_back)
            ui.find(Res.string.filter_library_title)
            assertEquals(0, dismissed)
            ui.click(Res.string.filter_cat_blur_smooth)
            assertTrue(requests.isEmpty())
            ui.click(Res.string.filter_name_gaussian_blur)
            assertEquals(PixelFilterPreview(PixelFilterPlan(LayerAdjustment.Gaussian.encode())), requests.last())
            ui.click(Res.string.common_discard)
            assertEquals(1, dismissed)
        }
    }

    @Test fun invertShortcutPreviewsImmediatelyAndOnlyApplyPublishesTheEditedPlan() {
        val state = StudioState()
        val requests = mutableListOf<PixelFilterPreview>()
        val commits = mutableListOf<PixelFilterPlan>()
        var dismissed = 0
        for (apply in listOf(false, true)) {
            requests.clear()
            Preview {
                StudioPixelFilterDialog(
                    state, null, requests::add, commits::add, { dismissed++ }, entry = Command.Invert,
                )
            }.use { ui ->
                assertEquals(PixelFilterPreview(PixelFilterPlan(LayerAdjustment.Invert.encode())), requests.last())
                ui.pointer(Press, 400)
                ui.pointer(Move, 320)
                ui.pointer(Release, 320)
                val edited = PixelFilterPlan(LayerAdjustment.Invert.encode(listOf(90)))
                assertEquals(PixelFilterPreview(edited), requests.last())
                assertTrue(commits.isEmpty())
                ui.click(if (apply) Res.string.common_apply else Res.string.common_discard)
                assertEquals(if (apply) listOf(edited) else emptyList(), commits)
                assertEquals(1, dismissed)
            }
        }
    }

    private fun filterKeyState() = StudioState().apply {
        shortcuts = StudioShortcuts.decode("filter_compare\tCtrl+F9\nfilter_reset\tF5")
    }

    @Test fun compareTracksThePhysicalKeyAndResetRestoresTheGradientDraft() {
        val state = filterKeyState()
        val filter = LayerAdjustment.GradientMap
        val gradient = assertIs<LayerMapping.Gradient>(LayerMapping.defaultFor(filter))
        val draft = PixelFilterPlan(filter.encode(), gradient.copy(reverse = true))
        val requests = mutableListOf<PixelFilterPreview>()
        Preview {
            StudioFilterEditor(state, draft, null, requests::add, { fail("Unexpected commit") }, {})
        }.use { ui ->
            ui.key(Key.F9)
            ui.key(Key.F9, release = true)
            assertEquals(listOf(PixelFilterPreview(draft)), requests)
            ui.key(Key.F9, ctrl = true)
            ui.key(Key.F9, ctrl = true)
            ui.key(Key.CtrlLeft, release = true)
            ui.find(Res.string.filter_compare_original)
            assertEquals(PixelFilterPreview(draft, original = true), requests.last())
            ui.key(Key.F9, release = true)
            ui.find(Res.string.filter_compare_diff)
            assertEquals(PixelFilterPreview(draft), requests.last())
            ui.key(Key.F5)
            ui.key(Key.F5, release = true)
            assertEquals(PixelFilterPreview(draft.copy(mapping = gradient)), requests.last())
        }
    }

    @Test fun numericInputKeepsCompareAndResetOutOfTheFilterUntilDismissed() {
        val state = filterKeyState()
        val filter = LayerAdjustment.Invert
        val draft = PixelFilterPlan(filter.encode(listOf(73)))
        val requests = mutableListOf<PixelFilterPreview>()
        Preview {
            StudioFilterEditor(state, draft, null, requests::add, { fail("Unexpected commit") }, {})
        }.use { ui ->
            ui.click(ui.find("73%"))
            assertTrue(state.editingText)
            ui.key(Key.F9, ctrl = true)
            ui.key(Key.F9, release = true)
            ui.key(Key.F5)
            ui.key(Key.F5, release = true)
            assertEquals(listOf(PixelFilterPreview(draft)), requests)
            ui.dismissInput()
            assertFalse(state.editingText)
            ui.key(Key.F5)
            ui.key(Key.F5, release = true)
            assertEquals(PixelFilterPreview(PixelFilterPlan(filter.encode())), requests.last())
        }
    }

    @Test fun holdingThenDraggingTheLayerPreviewRestoresTheEffectAndAdjustsOnlyTheDraft() {
        val filter = LayerAdjustment.Temperature
        val original = filter.encode(listOf(80, -10))
        val node = LayerNode(LayerKind.Adjustment, argument = original)
        val state = StudioState().apply {
            document = StudioDocument(
                64, 64, listOf(
                    StudioLayer(1, "Ink", true, false, 255),
                    StudioLayer(2, "Light", true, false, 255, node = node),
                ), 1, false, false, false,
            )
        }
        val requests = mutableListOf<LayerFilterPreview>()
        Preview {
            StudioLayerFilterDialog(state, 1, null, requests::add, { fail("Unexpected commit") }, {})
        }.use { ui ->
            ui.pointer(Press, 200)
            ui.pointer(Move, 208)
            ui.pointer(Release, 208)
            assertFalse(requests.last().original)
            assertEquals(original, requests.last().node.value)
            ui.pointer(Press, 200)
            assertFalse(requests.last().original)
            ui.waitForCompare { requests.last().original }
            ui.pointer(Move, 360)
            assertFalse(requests.last().original)
            assertEquals(listOf(100, -10), filter.values(requests.last().node.value))
            // The preview is 800 px wide. Reverse 40 px after overshooting the endpoint by 80 px.
            ui.pointer(Move, 320)
            assertEquals(listOf(90, -10), filter.values(requests.last().node.value))
            ui.pointer(Release, 320)
            assertEquals(node, state.document.layers[1].node)
        }
    }

    @Test fun effectsWithoutASliderStillCompareAndLeaveTheirMappingUntouched() {
        for (filter in listOf(LayerAdjustment.Curves, LayerAdjustment.GradientMap, LayerAdjustment.Luminosity)) {
            val plan = PixelFilterPlan(filter.encode(), LayerMapping.defaultFor(filter))
            val requests = mutableListOf<PixelFilterPreview>()
            val state = StudioState()
            Preview {
                StudioFilterEditor(state, plan, null, requests::add, { fail("Unexpected commit") }, {})
            }.use { ui ->
                ui.pointer(Press, 400)
                ui.waitForCompare { requests.last().original }
                ui.pointer(Release, 400)
                assertFalse(requests.last().original)
                ui.pointer(Press, 400)
                ui.pointer(Move, 620)
                ui.pointer(Release, 620)
                assertTrue(requests.all { it.filter == plan })
            }
        }
    }

    @Test fun secondaryButtonIsIgnoredAndFocusLossEndsAnActiveComparison() {
        // Own the focus flag here because Dialog supplies its own WindowInfo.
        val focused = mutableStateOf(true)
        val comparisons = mutableListOf<Boolean>()
        val plan = PixelFilterPlan(LayerAdjustment.Noise.encode())
        Preview {
            Box(
                Modifier.fillMaxSize().filterPreviewGesture(
                    plan, 0, focused.value, 1..100, { 20 }, comparisons::add, { fail("Unexpected parameter change") },
                ),
            )
        }.use { ui ->
            ui.pointer(Press, 400, secondary = true)
            ui.pointer(Move, 460, secondary = true)
            ui.pointer(Release, 460, secondary = true)
            assertTrue(comparisons.isEmpty())
            ui.pointer(Press, 400)
            ui.waitForCompare { comparisons.lastOrNull() == true }
            focused.value = false
            ui.render()
            ui.pointer(Release, 400)
            assertEquals(listOf(true, false), comparisons)
        }
    }
}
