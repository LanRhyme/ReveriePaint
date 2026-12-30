// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.*
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.Point2D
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
    private class Preview(width: Int = 800, content: @Composable () -> Unit) : AutoCloseable {
        private val scene = ImageComposeScene(width, 600, coroutineContext = Dispatchers.Unconfined) {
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

        fun track() = assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { owner ->
            fun visit(node: SemanticsNode): SemanticsNode? {
                if (SemanticsActions.SetProgress in node.config) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            visit(owner.rootSemanticsNode)
        }).boundsInRoot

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
            clickWithoutFrame(node)
            render()
        }

        fun clickWithoutFrame(node: SemanticsNode) {
            val action = generateSequence(node) { it.parent }
                .firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(assertNotNull(action)())
        }

        @OptIn(InternalComposeUiApi::class)
        fun key(key: Key, ctrl: Boolean = false, release: Boolean = false) {
            val type = if (release) KeyEventType.KeyUp else KeyEventType.KeyDown
            scene.sendKeyEvent(KeyEvent(key, type, isCtrlPressed = ctrl))
            render()
        }

        fun pointer(type: PointerEventType, x: Int, secondary: Boolean = false) =
            pointer(type, Offset(x.toFloat(), 300f), secondary)

        fun pointer(type: PointerEventType, position: Offset, secondary: Boolean = false) {
            scene.sendPointerEvent(
                type, position, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(
                    isPrimaryPressed = !secondary && type != Release,
                    isSecondaryPressed = secondary && type != Release,
                ),
                button = if (type == Move) null else if (secondary) PointerButton.Secondary else PointerButton.Primary,
            )
            render()
        }

        fun wheel(x: Int, held: Boolean = false) {
            scene.sendPointerEvent(
                PointerEventType.Scroll, Offset(x.toFloat(), 300f), type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = held), scrollDelta = Offset(0f, -1f),
            )
            render()
        }

        fun middle(shift: Boolean = false) {
            fun event(type: PointerEventType, x: Float) {
                scene.sendPointerEvent(
                    type, Offset(x, 300f), type = PointerType.Mouse, timeMillis = time,
                    buttons = PointerButtons(isTertiaryPressed = type != Release),
                    keyboardModifiers = PointerKeyboardModifiers(isShiftPressed = shift),
                    button = if (type == Move) null else PointerButton.Tertiary,
                )
                render()
            }
            event(Press, 400f)
            event(Move, 430f)
            event(Move, 450f)
            event(Release, 450f)
        }

        @OptIn(InternalComposeUiApi::class)
        fun touch(type: PointerEventType, first: Offset, second: Offset? = null) {
            val fingers = buildList {
                add(ComposeScenePointer(PointerId(1), first, type != Release || second != null, PointerType.Touch))
                if (second != null) add(ComposeScenePointer(PointerId(2), second, type != Release, PointerType.Touch))
            }
            scene.sendPointerEvent(type, fingers, timeMillis = time)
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
            CanvasFilterOverlay(state, remember {
                StudioCanvasFilter(
                    state.document, state.filterTargets(), { null },
                    requests::add, { fail("Unexpected commit") }, { dismissed++ },
                    entry = Command.FilterCategoryBlur,
                )
            })
        }.use { ui ->
            ui.find(Res.string.filter_cat_blur_smooth)
            ui.click(Res.string.common_search)
            ui.key(Key.Escape)
            ui.key(Key.Escape, release = true)
            assertEquals(0, dismissed)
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

    @Test fun dockKeepsParameterWidthAndSeparatesDiscardWhileStillWrappingInNarrowWindows() {
        for (width in listOf(800, 224)) {
            var applied = 0
            var discarded = 0
            Preview(width) {
                PaintingFilterDock(
                    33, "P", {}, { discarded++ }, { applied++ }, controls = {},
                )
            }.use { ui ->
                fun button(node: SemanticsNode) = generateSequence(node) { it.parent }.first {
                    it.config.contains(SemanticsActions.OnClick)
                }.boundsInRoot
                val parameter = button(ui.find("P"))
                val discard = button(ui.find(Res.string.common_discard))
                assertEquals(84f, parameter.width)
                if (width == 800) assertEquals(20f, discard.left - parameter.right)
                else assertTrue(discard.top >= parameter.bottom)
                ui.click(ui.find("P"))
                assertTrue(button(ui.find(Res.string.collapse)).width >= 68f)
                for (id in listOf(Res.string.common_discard, Res.string.common_apply)) {
                    val bounds = button(ui.find(id))
                    assertTrue(bounds.left >= 0f && bounds.right <= width && !bounds.isEmpty)
                    ui.click(id)
                }
                assertEquals(1, discarded)
                assertEquals(1, applied)
            }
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
                CanvasFilterOverlay(state, remember {
                    StudioCanvasFilter(
                        state.document, state.filterTargets(), { null },
                        requests::add, commits::add, { dismissed++ }, entry = Command.Invert,
                    )
                })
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

    @Test fun applyInTheResetFrameReadsTheLatestScalarAndMappingControls() {
        val gradient = assertIs<LayerMapping.Gradient>(LayerMapping.defaultFor(LayerAdjustment.GradientMap))
        val inverted = listOf(Point2D(0f, 255f), Point2D(255f, 0f))
        val curves = LayerMapping.Curves(listOf(inverted) + LayerMapping.Curves().channels.drop(1))
        val drafts = listOf(
            PixelFilterPlan(LayerAdjustment.Invert.encode(listOf(25))),
            PixelFilterPlan(LayerAdjustment.Curves.encode(), curves),
            PixelFilterPlan(LayerAdjustment.GradientMap.encode(), gradient.copy(reverse = true)),
        )
        for (draft in drafts) {
            val filter = assertNotNull(LayerAdjustment.decode(draft.value))
            val expected = PixelFilterPlan(filter.encode(), LayerMapping.defaultFor(filter))
            val state = StudioState()
            val requests = mutableListOf<PixelFilterPreview>()
            val commits = mutableListOf<PixelFilterPlan>()
            Preview {
                StudioFilterEditor(state, draft, requests::add, commits::add, { fail("Unexpected dismissal") })
            }.use { ui ->
                assertEquals(PixelFilterPreview(draft), requests.last())
                val reset = ui.find(Res.string.reset)
                val apply = ui.find(Res.string.common_apply)
                // Both actions use the same composition, before the reset preview can render.
                ui.clickWithoutFrame(reset)
                ui.clickWithoutFrame(apply)
                assertEquals(expected, commits.single(), filter.name)
            }
        }
    }

    @Test fun compareTracksThePhysicalKeyAndResetRestoresTheGradientDraft() {
        val state = filterKeyState()
        val filter = LayerAdjustment.GradientMap
        val gradient = assertIs<LayerMapping.Gradient>(LayerMapping.defaultFor(filter))
        val draft = PixelFilterPlan(filter.encode(), gradient.copy(reverse = true))
        val requests = mutableListOf<PixelFilterPreview>()
        Preview {
            StudioFilterEditor(state, draft, requests::add, { fail("Unexpected commit") }, {})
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

    @Test fun twirlTrackCommitsTapsOnReleaseAndStopsDraggingWhenTheActiveParameterChanges() {
        val state = filterKeyState()
        val filter = LayerAdjustment.Twirl
        val draft = PixelFilterPlan(filter.encode())
        val requests = mutableListOf<PixelFilterPreview>()
        val commits = mutableListOf<PixelFilterPlan>()
        Preview {
            StudioFilterEditor(state, draft, requests::add, commits::add, {})
        }.use { ui ->
            val angle = runBlocking { getString(Res.string.filter_param_twirl_angle) }
            ui.click(ui.find("$angle · 90°"))
            val center = ui.track().center
            ui.pointer(Press, center)
            assertEquals(listOf(PixelFilterPreview(draft)), requests)
            ui.pointer(Release, center)
            ui.find("0°")
            assertEquals(listOf(0, 150), filter.values(requests.last().filter.value))

            val track = ui.track()
            ui.pointer(Press, track.center)
            ui.pointer(Move, track.center - Offset(track.width / 4, 0f))
            assertEquals(listOf(-180, 150), filter.values(requests.last().filter.value))
            ui.pointer(Move, track.centerRight + Offset(12f, 0f))
            val expected = PixelFilterPlan(filter.encode(listOf(360, 150)))
            assertEquals(PixelFilterPreview(expected), requests.last())
            ui.click(Res.string.filter_param_twirl_radius)
            val left = ui.track().centerLeft
            ui.pointer(Move, left)
            ui.pointer(Release, left)
            assertEquals(PixelFilterPreview(expected), requests.last())
            assertTrue(commits.isEmpty())
            ui.click(Res.string.common_apply)
            assertEquals(listOf(expected), commits)
        }
    }

    @Test fun resetWhileHoldingTheEyeKeepsTheOriginalVisibleUntilRelease() {
        val state = filterKeyState()
        val filter = LayerAdjustment.Invert
        val draft = PixelFilterPlan(filter.encode(listOf(73)))
        val reset = PixelFilterPlan(filter.encode())
        val requests = mutableListOf<PixelFilterPreview>()
        Preview {
            StudioFilterEditor(state, draft, requests::add, { fail("Unexpected commit") }, {})
        }.use { ui ->
            val eye = ui.find(Res.string.filter_hold_compare_tip).boundsInRoot.center
            ui.pointer(Press, eye)
            assertEquals(PixelFilterPreview(draft, original = true), requests.last())
            ui.key(Key.F5)
            ui.key(Key.F5, release = true)
            ui.find(Res.string.filter_compare_original)
            assertEquals(PixelFilterPreview(reset, original = true), requests.last())
            ui.pointer(Release, eye)
            ui.find(Res.string.filter_compare_diff)
            assertEquals(PixelFilterPreview(reset), requests.last())
        }
    }

    @Test fun numericInputKeepsCompareAndResetOutOfTheFilterUntilDismissed() {
        val state = filterKeyState()
        val filter = LayerAdjustment.Invert
        val draft = PixelFilterPlan(filter.encode(listOf(73)))
        val requests = mutableListOf<PixelFilterPreview>()
        Preview {
            StudioFilterEditor(state, draft, requests::add, { fail("Unexpected commit") }, {})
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
        val state = filterKeyState().apply {
            document = StudioDocument(
                64, 64, listOf(
                    StudioLayer(1, "Ink", true, false, 255),
                    StudioLayer(2, "Light", true, false, 255, node = node),
                ), 1, false, false, false,
            )
        }
        val requests = mutableListOf<LayerFilterPreview>()
        Preview {
            CanvasFilterOverlay(state, remember {
                StudioCanvasFilter.layer(
                    state.document, 1, { null }, requests::add, { fail("Unexpected commit") }, {}
                )
            })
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
            // Both edges of comparison are reported by the preview's LaunchedEffect.
            ui.waitForCompare { !requests.last().original }
            assertEquals(listOf(100, -10), filter.values(requests.last().node.value))
            // The preview is 800 px wide. Reverse 40 px after overshooting the endpoint by 80 px.
            ui.pointer(Move, 320)
            assertEquals(listOf(90, -10), filter.values(requests.last().node.value))
            ui.pointer(Release, 320)
            assertEquals(node, state.document.layers[1].node)

            ui.pointer(Press, 200)
            ui.waitForCompare { requests.last().original }
            ui.key(Key.F5)
            ui.key(Key.F5, release = true)
            assertTrue(requests.last().original)
            assertEquals(filter.defaults, filter.values(requests.last().node.value))
            // Continue the same gesture from the reset value. 80 px across 800 px adds 20.
            ui.pointer(Move, 280)
            ui.waitForCompare { !requests.last().original }
            assertEquals(listOf(20, 0), filter.values(requests.last().node.value))
            ui.pointer(Release, 280)
            assertEquals(node, state.document.layers[1].node)
        }
    }

    @Test fun effectsWithoutASliderStillCompareAndLeaveTheirMappingUntouched() {
        for (filter in listOf(LayerAdjustment.Curves, LayerAdjustment.GradientMap, LayerAdjustment.Luminosity)) {
            val plan = PixelFilterPlan(filter.encode(), LayerMapping.defaultFor(filter))
            val requests = mutableListOf<PixelFilterPreview>()
            val state = StudioState()
            Preview {
                StudioFilterEditor(state, plan, requests::add, { fail("Unexpected commit") }, {})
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

    @Test fun returningWithinEightDpPausesTheSlideWithoutResettingTheLastAcceptedPoint() {
        val updates = mutableListOf<Int>()
        val comparisons = mutableListOf<Boolean>()
        Preview {
            Box(
                Modifier.fillMaxSize().filterPreviewGesture(
                    PixelFilterPlan(LayerAdjustment.Noise.encode()), 0, true, 0..200,
                    value = { updates.lastOrNull() ?: 100 }, compare = comparisons::add, update = updates::add,
                ),
            )
        }.use { ui ->
            ui.pointer(Press, 200)
            ui.waitForCompare { comparisons.lastOrNull() == true }
            ui.pointer(Move, 208)
            assertEquals(listOf(true), comparisons)
            ui.pointer(Move, 240)
            assertEquals(listOf(true, false), comparisons)
            assertEquals(listOf(110), updates)
            for (x in listOf(208, 200, 192)) ui.pointer(Move, x)
            assertEquals(listOf(110), updates)
            ui.pointer(Move, 184)
            assertEquals(listOf(110, 96), updates)
            ui.pointer(Move, 200)
            ui.pointer(Release, 200)
            assertEquals(listOf(110, 96), updates)
            assertEquals(listOf(true, false), comparisons)
        }
    }

    @Test fun narrowTouchPreviewUsesRadialSlopAndKeepsTheMinimumSlideWidth() {
        val updates = mutableListOf<Int>()
        Preview(width = 160) {
            Box(
                Modifier.fillMaxSize().filterPreviewGesture(
                    PixelFilterPlan(LayerAdjustment.Noise.encode()), 0, true, 0..100,
                    value = { updates.lastOrNull() ?: 50 }, compare = {}, update = updates::add,
                ),
            )
        }.use { ui ->
            val start = Offset(80f, 240f)
            ui.touch(Press, start)
            ui.touch(Move, start + Offset(4f, 6f))
            assertTrue(updates.isEmpty())
            ui.touch(Move, start + Offset(6f, 6f))
            ui.touch(Move, start)
            ui.touch(Release, start)
            assertEquals(listOf(53), updates)
        }
        assertFalse(FilterCanvasGesture.outsideTapRadius(16f, 0f, 2f))
        assertTrue(FilterCanvasGesture.outsideTapRadius(16f, 1f, 2f))
    }

    private fun navigating(
        viewport: StudioViewport, comparisons: MutableList<Boolean>,
        options: CanvasGestureOptions = CanvasGestureOptions(),
    ) = Preview {
        Box(
            Modifier.fillMaxSize().filterPreviewGesture(
                PixelFilterPlan(LayerAdjustment.Noise.encode()), 0, true, 1..100, viewport, options,
                value = { 20 }, compare = comparisons::add, update = { fail("Navigation edited the draft") },
            ),
        )
    }

    @Test fun wheelUsesTheCursorAnchorAndEndsComparisonUntilPrimaryIsReleased() {
        val view = StudioViewport().apply { resize(800, 600, 800, 600, true) }
        val comparisons = mutableListOf<Boolean>()
        navigating(view, comparisons, CanvasGestureOptions(wheelPercent = 200)).use { ui ->
            ui.wheel(250)
            assertEquals(1.44f, view.view.zoom, .001f)
            assertEquals(250f, view.docToScreen(Offset(250f, 300f)).x, .001f)
            ui.pointer(Press, 250)
            ui.waitForCompare { comparisons.lastOrNull() == true }
            ui.wheel(250, held = true)
            assertEquals(listOf(true, false), comparisons)
            assertEquals(1.44f * 1.44f, view.view.zoom, .001f)
            ui.pointer(Move, 350)
            ui.pointer(Release, 350)
            assertEquals(250f, view.docToScreen(Offset(250f, 300f)).x, .001f)
        }
    }

    @Test fun middleButtonNavigatesWithShiftRotationAndRespectsViewLock() {
        val view = StudioViewport().apply { resize(800, 600, 800, 600, true) }
        val comparisons = mutableListOf<Boolean>()
        navigating(view, comparisons).use { ui ->
            ui.middle()
            assertEquals(50f, view.view.panX)
            ui.middle(shift = true)
            assertEquals(25f, view.view.rotation)
            val before = view.view
            view.locked = true
            ui.wheel(400)
            ui.middle()
            ui.middle(shift = true)
            assertEquals(before, view.view)
            assertTrue(comparisons.isEmpty())
        }
    }

    @Test fun secondFingerTakesOverComparisonAndTransformsAboutTheMovingCentroid() {
        val view = StudioViewport().apply { resize(800, 600, 800, 600, true) }
        val comparisons = mutableListOf<Boolean>()
        navigating(view, comparisons).use { ui ->
            val first = Offset(200f, 240f)
            ui.touch(Press, first)
            ui.waitForCompare { comparisons.lastOrNull() == true }
            ui.touch(Press, first, Offset(400f, 240f))
            assertEquals(listOf(true, false), comparisons)
            val left = Offset(200f, 230f)
            val right = Offset(440f, 270f)
            ui.touch(Move, left, right)
            assertEquals(1.21655f, view.view.zoom, .001f)
            assertEquals(9.462f, view.view.rotation, .001f)
            val anchor = view.docToScreen(Offset(300f, 240f))
            assertEquals(320f, anchor.x, .001f)
            assertEquals(250f, anchor.y, .001f)
            ui.touch(Release, left, right)
            ui.touch(Move, first)
            ui.touch(Release, first)
            assertEquals(listOf(true, false), comparisons)
        }
    }

    @Test fun lockedPinchOnlyPansAndDisablingRotationStillAllowsZoom() {
        for (locked in listOf(false, true)) {
            val view = StudioViewport().apply { resize(800, 600, 800, 600, true) }
            view.locked = locked
            val comparisons = mutableListOf<Boolean>()
            navigating(view, comparisons, CanvasGestureOptions(rotation = false)).use { ui ->
                val first = Offset(300f, 300f)
                ui.touch(Press, first)
                ui.touch(Press, first, Offset(500f, 300f))
                val left = Offset(200f, 250f)
                val right = Offset(680f, 350f)
                ui.touch(Move, left, right)
                assertEquals(if (locked) 1f else 1.4f, view.view.zoom, .001f)
                assertEquals(40f, view.view.panX, .001f)
                assertEquals(0f, view.view.rotation)
                ui.touch(Release, left, right)
                ui.touch(Release, left)
                assertTrue(comparisons.isEmpty())
            }
        }
    }

    @Test fun secondaryButtonIsIgnoredAndFocusLossEndsAnActiveComparison() {
        // Supply a changing focus flag to interrupt the in-progress gesture.
        val focused = mutableStateOf(true)
        val comparisons = mutableListOf<Boolean>()
        val plan = PixelFilterPlan(LayerAdjustment.Noise.encode())
        Preview {
            Box(
                Modifier.fillMaxSize().filterPreviewGesture(
                    plan, 0, focused.value, 1..100, value = { 20 }, compare = comparisons::add,
                    update = { fail("Unexpected parameter change") },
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
