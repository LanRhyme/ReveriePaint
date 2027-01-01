// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioCanvasTransformSceneTest {
    @Test fun clipboardProjectionIsVisibleBeforeAnyMovementAndAfterUndo() {
        Editor(clipboard = true).use {
            it.publish()
            it.draft.nudge(10f, 0f)
            it.render()
            it.draft.undo()
            assertEquals(StudioTransform(), it.draft.value)
            it.publish()
        }
    }

    private class Editor(
        allowAdvanced: Boolean = true, clipboard: Boolean = false, private val size: IntSize = IntSize(1000, 700),
    ) : AutoCloseable {
        val state = StudioState().apply {
            val layer = StudioLayer(3L, "Test", true, false, 255)
            document = StudioDocument(400, 300, listOf(layer), 0, false, false, false)
            viewport.resize(size.width, size.height, document.width, document.height)
        }
        private val input = object : CanvasInput {
            override fun down(
                x: Float, y: Float, pressure: Float, tool: StudioTool, time: Long,
                density: Float, isStylus: Boolean, tilt: PenTilt,
            ) {
                fail("Transform press reached the painting tool")
            }
            override fun move(
                x: Float, y: Float, pressure: Float, time: Long,
                isStylus: Boolean, tilt: PenTilt,
            ) {
                fail("Transform drag reached the painting tool")
            }
            override fun up() = Unit
            override fun cancel() = Unit
        }
        var focused by mutableStateOf(true)
        private val window = object : WindowInfo {
            override val isWindowFocused get() = focused
        }
        private var visible by mutableStateOf(true)
        private var image by mutableStateOf<ImageBitmap?>(null)
        val requests = mutableListOf<StudioTransform>()
        val commits = mutableListOf<StudioTransform>()
        var solved by mutableStateOf<StudioPuppetPreview?>(null)
        var cancelled = false
        val editor = StudioCanvasTransform(
            CanvasArea(74, 62, 160, 110), { image }, { requests += it },
            { commits += it; visible = false }, { cancelled = true; visible = false },
            allowAdvanced = allowAdvanced, puppetPreview = { solved }, clipboard = clipboard,
        )
        val draft get() = editor.draft
        val frame get() = CanvasTransformFrame(state.viewport, editor.source, draft.value, size, 1f)
        private var time = 0L
        private val scene = ImageComposeScene(size.width, size.height, Density(1f)) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(dark = false)) {
                    Box(Modifier.fillMaxSize()) {
                        StudioCanvas(state, input, {}, edit = editor.takeIf { visible })
                        if (visible) CanvasTransformOverlay(state, editor)
                    }
                }
            }
        }

        init { render(10) }

        fun render(frames: Int = 4) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        fun pointer(event: PointerEventType, point: Offset, scroll: Float = 0f, middle: Boolean = false) {
            val down = event == Press || event == Move
            val button = if (middle) PointerButton.Tertiary else PointerButton.Primary
            scene.sendPointerEvent(
                event, point, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = down && !middle, isTertiaryPressed = down && middle),
                button = if (event == Press || event == Release) button else null,
                scrollDelta = Offset(0f, scroll),
            )
            render()
        }

        fun publish() {
            val bitmap = ImageBitmap(40, 30)
            Canvas(bitmap).drawRect(0f, 0f, 40f, 30f, Paint().apply { color = Color.Blue })
            image = bitmap
            render()
            val point = state.viewport.docToScreen(Offset(340f, 210f))
            time += 16
            scene.render(time * 1_000_000).use {
                assertEquals(Color.Blue, it.toComposeImageBitmap().toPixelMap()[point.x.toInt(), point.y.toInt()])
            }
        }

        private fun named(id: StringResource) = assertNotNull(find(id), "Missing control: $id")

        fun find(id: StringResource): SemanticsNode? {
            val text = runBlocking { getString(id) }
            fun visit(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true ||
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
                ) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }

        val done get() = named(Res.string.common_done).boundsInRoot
        val standard get() = named(Res.string.transform_mode_standard).boundsInRoot

        fun click(id: StringResource) {
            val control = named(id)
            assertFalse(SemanticsProperties.Disabled in control.config)
            assertTrue(control.config[SemanticsActions.OnClick].action?.invoke() == true)
            render(10)
        }

        fun chooseModeItem(button: StringResource, item: StringResource) {
            click(button)
            click(item)
            render(18) // Let the focusable popup unmount before the next pointer event.
        }

        fun dragCorner(xFactor: Float, yFactor: Float) {
            val start = frame.corners.first()
            val anchor = frame.corners[2]
            val delta = start - anchor
            val end = anchor + Offset(delta.x * xFactor, delta.y * yFactor)
            pointer(Press, start)
            pointer(Move, (start + end) / 2f)
            pointer(Release, end)
        }

        @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
        fun key(key: Key, down: Boolean = true) {
            val type = if (down) KeyEventType.KeyDown else KeyEventType.KeyUp
            assertTrue(editor.key(state, KeyEvent(key, type)))
            render()
        }

        @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
        fun undoGesture() {
            assertTrue(editor.key(state, KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true)))
            render()
        }

        fun editX(value: String) {
            val input = named(Res.string.transform_x)
            assertTrue(input.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(value)) == true)
            render()
        }

        override fun close() = scene.close()
    }

    @Test fun dragStaysLiveAsTheEnginePublishesAndOnlyDoneAppliesIt() = Editor().use { ui ->
        val center = ui.frame.center + Offset(26f, 0f)
        val scale = ui.state.viewport.scale
        ui.pointer(Press, center)
        ui.pointer(Move, center + Offset(12f, 8f) * scale)
        assertEquals(12f, ui.requests.last().tx, .001f)
        val count = ui.requests.size
        ui.publish()
        assertEquals(count, ui.requests.size)
        ui.pointer(Move, center + Offset(24f, 16f) * scale)
        ui.pointer(Release, center + Offset(32f, -4f) * scale)
        val plan = ui.draft.value
        assertEquals(32f, plan.tx, .001f)
        assertEquals(-4f, plan.ty, .001f)
        assertEquals(plan, ui.requests.last())
        assertTrue(ui.commits.isEmpty())
        ui.click(Res.string.common_done)
        assertEquals(listOf(plan), ui.commits)
        assertFalse(ui.cancelled)
    }

    @Test fun draggingDoneUncoversARotatedCornerWithoutCommittingOrScalingIt() = Editor().use { ui ->
        // Place the rotated corner under Done, independent of font metrics and viewport fitting.
        val start = ui.done.center
        val standard = ui.standard.center
        ui.draft.update(StudioTransform(rotation = 30f))
        val delta = (start - ui.frame.corners[2]) / ui.state.viewport.scale
        ui.draft.nudge(delta.x, delta.y)
        ui.render()
        val original = ui.draft.value
        val requests = ui.requests.size
        val corner = ui.frame.corners[2]
        assertTrue((corner - start).getDistance() < .01f)

        ui.pointer(Press, start)
        ui.pointer(Move, start - Offset(0f, 40f))
        ui.pointer(Move, start - Offset(110f, 120f))
        assertEquals(original, ui.draft.value)
        ui.pointer(Release, start - Offset(110f, 120f))
        ui.render(18)
        val displacement = ui.done.center - start
        assertTrue(displacement.x < -80f && displacement.y < -80f)
        assertTrue((ui.standard.center - standard - displacement).getDistance() < 1f)
        assertEquals(original, ui.draft.value)
        assertEquals(requests, ui.requests.size)
        assertTrue(ui.commits.isEmpty())
        assertFalse(ui.cancelled)

        val anchor = ui.frame.corners.first()
        val scaled = anchor + (corner - anchor) * .75f
        ui.pointer(Press, corner)
        ui.pointer(Move, scaled)
        ui.pointer(Release, scaled)
        val plan = ui.draft.value
        assertEquals(.75f, plan.scaleX, .001f)
        assertEquals(.75f, plan.scaleY, .001f)
        assertEquals(original.rotation, plan.rotation)
        assertTrue((ui.frame.corners.first() - anchor).getDistance() < .01f)
        val button = ui.done.center
        ui.pointer(Press, button)
        ui.pointer(Release, button)
        assertEquals(listOf(plan), ui.commits)
    }

    @Test fun panelDraggedPastTheLeftEdgeCanBePulledBackByTheVisibleEnd() = Editor().use { ui ->
        val start = Offset(ui.done.right - 6f, ui.done.center.y)
        val end = Offset(2f, start.y - 45f)
        ui.pointer(Press, start)
        ui.pointer(Move, start - Offset(0f, 45f))
        ui.pointer(Move, end)
        ui.pointer(Release, end)
        ui.render(18)
        // The recoverable 48 dp include 12 dp of outer padding and 12 dp inside the capsule.
        assertEquals(48f, ui.done.right + 24f, 1f)
        val grab = Offset(ui.done.right / 2f, ui.done.center.y)
        val back = grab + Offset(510f, -70f)
        ui.pointer(Press, grab)
        ui.pointer(Move, grab - Offset(0f, 40f))
        ui.pointer(Move, back)
        ui.pointer(Release, back)
        ui.render(18)
        assertTrue(ui.standard.left > 0f && ui.done.right > 500f)
        assertTrue(ui.commits.isEmpty())
        assertFalse(ui.cancelled)
        assertEquals(StudioTransform(), ui.draft.value)
        assertFalse(ui.draft.canUndo)
    }

    @Test fun changingCornerModePreservesThePreviewAndOnlyDragsAddUndoSteps() = Editor().use { ui ->
        val standard = Res.string.transform_mode_standard
        val free = Res.string.transform_mode_free
        assertEquals(TransformMode.STANDARD, ui.draft.mode)
        ui.chooseModeItem(standard, free)
        assertEquals(TransformMode.FREE, ui.draft.mode)
        assertFalse(ui.draft.canUndo)
        ui.dragCorner(.5f, .75f)
        val stretched = ui.draft.value
        assertEquals(.5f, stretched.scaleX, .001f)
        assertEquals(.75f, stretched.scaleY, .001f)
        assertEquals(stretched, ui.requests.last())

        ui.chooseModeItem(free, standard)
        assertEquals(TransformMode.STANDARD, ui.draft.mode)
        assertEquals(stretched, ui.draft.value)
        ui.dragCorner(1.5f, .9f)
        assertEquals(.75f, ui.draft.value.scaleX, .001f)
        assertEquals(1.125f, ui.draft.value.scaleY, .001f)
        ui.undoGesture()
        assertEquals(stretched, ui.draft.value)
        assertEquals(TransformMode.STANDARD, ui.draft.mode)
        ui.undoGesture()
        assertEquals(StudioTransform(), ui.draft.value)
        assertFalse(ui.draft.canUndo)
        assertTrue(ui.commits.isEmpty())
    }

    @Test fun perspectiveDragKeepsTheOtherThreeCornersFixedAcrossPreviewUpdates() = Editor().use { ui ->
        ui.chooseModeItem(Res.string.transform_mode_standard, Res.string.transform_mode_perspective)
        assertEquals(TransformMode.PERSPECTIVE, ui.draft.mode)
        val start = ui.state.viewport.docToScreen(Offset(74f, 62f))
        val end = ui.state.viewport.docToScreen(Offset(119f, 85f))
        ui.pointer(Press, start)
        ui.pointer(Move, (start + end) / 2f)
        ui.publish()
        ui.pointer(Move, end)
        ui.pointer(Release, end)
        val quad = assertNotNull(ui.draft.value.quad)
        assertEquals(119f, quad.topLeft.x, .001f)
        assertEquals(85f, quad.topLeft.y, .001f)
        assertEquals(Offset(234f, 62f), quad.topRight)
        assertEquals(Offset(234f, 172f), quad.bottomRight)
        assertEquals(Offset(74f, 172f), quad.bottomLeft)
        assertEquals(quad, ui.requests.last().quad)
        assertTrue(ui.commits.isEmpty())
        ui.click(Res.string.common_done)
        assertEquals(quad, ui.commits.single().quad)
    }

    @Test fun meshDragKeepsOtherPointsFixedAcrossPreviewAndLocalUndo() = Editor().use { ui ->
        ui.chooseModeItem(Res.string.transform_mode_standard, Res.string.transform_mode_distort)
        assertEquals(TransformMode.DISTORT, ui.draft.mode)
        val original = assertNotNull(ui.draft.value.mesh)
        val start = ui.state.viewport.docToScreen(original[5])
        val target = original[5] + Offset(23f, -13f)
        val end = ui.state.viewport.docToScreen(target)
        fun drag() {
            ui.pointer(Press, start)
            ui.pointer(Move, (start + end) / 2f)
            ui.publish()
            ui.pointer(Move, end)
            ui.pointer(Release, end)
        }
        drag()
        val changed = assertNotNull(ui.draft.value.mesh)
        assertEquals(target.x, changed[5].x, .001f)
        assertEquals(target.y, changed[5].y, .001f)
        for (i in 0..15) if (i != 5) assertEquals(original[i], changed[i])
        assertEquals(changed, ui.requests.last().mesh)
        ui.undoGesture()
        assertEquals(original, ui.draft.value.mesh)
        assertTrue(ui.commits.isEmpty())
        drag()
        ui.click(Res.string.common_done)
        assertEquals(changed, ui.commits.single().mesh)
    }

    @Test fun puppetPinsRequireTheirOwnMeshAndStayEditableAcrossPreviewUpdates() = Editor().use { ui ->
        ui.chooseModeItem(Res.string.transform_mode_standard, Res.string.transform_mode_puppet)
        val initial = assertNotNull(ui.draft.value.puppet)
        assertFalse(ui.editor.canApply(ui.state))
        val rest = floatArrayOf(74f, 62f, 234f, 62f, 234f, 172f, 74f, 172f)
        val packed = floatArrayOf(4f, 2f) + rest + floatArrayOf(0f, 1f, 2f, 0f, 2f, 3f) + rest + floatArrayOf(0f, 1f)
        ui.solved = assertNotNull(StudioPuppetPreview.unpack(initial, packed))
        ui.render()
        assertTrue(ui.editor.canApply(ui.state))
        ui.click(Res.string.transform_puppet_show_mesh)
        assertFalse(ui.draft.showPuppetMesh)
        val start = ui.state.viewport.docToScreen(Offset(130f, 110f))
        val end = ui.state.viewport.docToScreen(Offset(159f, 124f))
        ui.pointer(Press, start)
        ui.pointer(Move, (start + end) / 2f)
        ui.publish()
        ui.pointer(Move, end)
        ui.pointer(Release, end)
        val changed = assertNotNull(ui.draft.value.puppet)
        val pin = changed.pins.single()
        assertEquals(130f, pin.restX, .001f)
        assertEquals(159f, pin.curX, .001f)
        assertEquals(124f, pin.curY, .001f)
        assertFalse(ui.editor.canApply(ui.state))
        ui.click(Res.string.transform_puppet_pin_forward)
        assertEquals(1, ui.draft.value.puppet?.pins?.single()?.depth)
        ui.click(Res.string.transform_puppet_pin_delete)
        assertTrue(ui.draft.value.puppet!!.pins.isEmpty())
        ui.undoGesture()
        ui.undoGesture()
        assertEquals(changed, ui.draft.value.puppet)
        ui.solved = ui.solved!!.copy(plan = changed)
        ui.render()
        ui.click(Res.string.common_done)
        assertEquals(changed, ui.commits.single().puppet)
    }

    @Test fun invalidPuppetGeometryIsRejectedBeforeHitTesting() {
        val valid = floatArrayOf(3f, 1f, 1f, 1f, 2f, 1f, 1f, 2f, 0f, 1f, 2f, 1f, 1f, 2f, 1f, 1f, 2f, 0f)
        val plan = StudioPuppet()
        assertNotNull(StudioPuppetPreview.unpack(plan, valid))
        for (index in valid.indices) {
            assertNull(StudioPuppetPreview.unpack(plan, valid.copyOf().apply { this[index] = Float.NaN }))
        }
        assertNull(StudioPuppetPreview.unpack(plan, valid.copyOf().apply { this[1] = Float.MAX_VALUE }))
        assertNull(StudioPuppetPreview.unpack(plan, valid.copyOf(valid.size - 1)))
        assertNull(StudioPuppetPreview.unpack(plan, valid + 0f))
        assertFalse(assertNotNull(StudioPuppetPreview.unpack(plan, floatArrayOf(0f, 0f))).hasMesh)
    }

    @Test fun copyingInPlaceOffersOnlyTheAffineModes() = Editor(allowAdvanced = false).use { ui ->
        ui.click(Res.string.transform_mode_standard)
        assertNotNull(ui.find(Res.string.transform_mode_free))
        assertNull(ui.find(Res.string.transform_mode_perspective))
        assertNull(ui.find(Res.string.transform_mode_distort))
        assertNull(ui.find(Res.string.transform_mode_puppet))
    }

    @Test fun stretchingAnEdgeInStandardModeKeepsTheNextCornerProportional() = Editor().use { ui ->
        val right = (ui.frame.corners[1] + ui.frame.corners[2]) / 2f
        val left = (ui.frame.corners[0] + ui.frame.corners[3]) / 2f
        val end = left + (right - left) * .75f + Offset(0f, 16f)
        ui.pointer(Press, right)
        ui.pointer(Move, end)
        ui.pointer(Release, end)
        assertEquals(.75f, ui.draft.value.scaleX, .001f)
        assertEquals(1f, ui.draft.value.scaleY, .001f)
        assertEquals(TransformMode.STANDARD, ui.draft.mode)
        ui.dragCorner(.875f, .5f)
        val plan = ui.draft.value
        assertEquals(.375f, plan.scaleX, .001f)
        assertEquals(.5f, plan.scaleY, .001f)
        ui.click(Res.string.common_done)
        assertEquals(listOf(plan), ui.commits)
    }

    @Test fun resetExitsFreeModeAndClearsGestureHistory() = Editor().use { ui ->
        ui.chooseModeItem(Res.string.transform_mode_standard, Res.string.transform_mode_free)
        ui.dragCorner(.5f, .75f)
        assertTrue(ui.draft.canUndo)
        ui.click(Res.string.settings_shortcut_reset)
        assertEquals(TransformMode.STANDARD, ui.draft.mode)
        assertEquals(StudioTransform(), ui.draft.value)
        assertFalse(ui.draft.canUndo)
        ui.dragCorner(.5f, .75f)
        assertEquals(.5f, ui.draft.value.scaleX, .001f)
        assertEquals(.5f, ui.draft.value.scaleY, .001f)
        assertTrue(ui.commits.isEmpty())
    }

    @Test fun focusLossRestoresThePreviousScaleWithoutLosingItsUndoStep() = Editor().use { ui ->
        val frame = ui.frame
        val corner = frame.corners.first()
        ui.pointer(Press, corner)
        ui.pointer(Release, frame.center)
        val scaled = ui.draft.value
        assertEquals(.5f, scaled.scaleX, .001f)
        assertEquals(.5f, scaled.scaleY, .001f)
        val start = ui.frame.center + Offset(22f, 0f)
        ui.pointer(Press, start)
        ui.pointer(Move, start + Offset(35f, 15f))
        assertNotEquals(scaled, ui.draft.value)
        ui.focused = false
        ui.render()
        ui.pointer(Release, start + Offset(40f, 20f))
        assertEquals(scaled, ui.draft.value)
        assertTrue(ui.draft.canUndo)
        ui.draft.undo()
        assertEquals(StudioTransform(), ui.draft.value)
        assertFalse(ui.draft.canUndo)
        assertTrue(ui.commits.isEmpty())
    }

    @Test fun modifierChangesAtRestRedrawTheSameDragAndCreateOneHistoryEntry() = Editor().use { ui ->
        val original = ui.frame.corners
        val to = original.first() + Offset(31f, 9f)
        ui.pointer(Press, original.first())
        ui.pointer(Move, to)
        val proportional = ui.draft.value
        assertEquals(proportional.scaleX, proportional.scaleY)
        ui.key(Key.ShiftLeft)
        assertNotEquals(ui.draft.value.scaleX, ui.draft.value.scaleY)
        ui.key(Key.CtrlRight)
        assertEquals(TransformOperation.DISTORT, ui.editor.input.operation)
        val distorted = ui.draft.value
        for (i in 1..3) assertTrue((ui.frame.corners[i] - original[i]).getDistance() < .001f)
        ui.key(Key.AltLeft)
        assertEquals(TransformOperation.PERSPECTIVE, ui.editor.input.operation)
        assertNotEquals(distorted, ui.requests.last())
        ui.publish()
        ui.key(Key.AltLeft, false)
        assertEquals(distorted, ui.requests.last())
        ui.key(Key.CtrlLeft)
        ui.key(Key.CtrlRight, false)
        assertEquals(distorted, ui.draft.value)
        ui.key(Key.ShiftLeft, false)
        ui.key(Key.CtrlLeft, false)
        assertEquals(proportional, ui.draft.value)
        ui.key(Key.CtrlRight)
        ui.pointer(Release, to)
        ui.key(Key.CtrlRight, false)
        assertEquals(distorted, ui.draft.value)
        assertNull(ui.editor.input.operation)
        ui.undoGesture()
        assertEquals(StudioTransform(), ui.draft.value)
        assertFalse(ui.draft.canUndo)
    }

    @Test fun referenceRemainsInPlaceWhenAltScalesAndValuesCanRecenterOrCancel() = Editor().use { ui ->
        val center = ui.frame.center
        val reference = center + Offset(33f, -27f)
        val before = ui.frame.corners
        val renders = ui.requests.size
        ui.pointer(Press, center)
        ui.pointer(Release, reference)
        assertEquals(before, ui.frame.corners)
        assertEquals(renders, ui.requests.size)
        ui.key(Key.AltRight)
        ui.dragCorner(.91f, .95f)
        ui.key(Key.AltRight, false)
        val scaled = ui.draft.value
        assertNotEquals(1f, scaled.scaleX)
        assertTrue((assertNotNull(ui.frame.controls.reference) - reference).getDistance() < .01f)
        ui.click(Res.string.transform_values)
        ui.click(Res.string.transform_recenter)
        ui.click(Res.string.common_cancel)
        assertEquals(scaled, ui.draft.value)
        ui.click(Res.string.transform_values)
        ui.click(Res.string.transform_recenter)
        ui.click(Res.string.common_apply)
        assertNull(ui.draft.value.shape.pivot)
        assertEquals(ui.frame.center, ui.frame.controls.reference)
        ui.undoGesture()
        assertEquals(scaled, ui.draft.value)
        assertTrue(ui.commits.isEmpty())
    }

    @Test fun copyRestrictsCtrlCornersButKeepsTheSourceOfAnAffineSkew() = Editor(false).use { ui ->
        val original = ui.frame.corners
        ui.key(Key.CtrlLeft)
        ui.pointer(Press, original.first())
        ui.pointer(Move, original.first() + Offset(28f, 4f))
        assertEquals(TransformOperation.COPY_RESTRICTED, ui.editor.input.operation)
        ui.pointer(Release, original.first() + Offset(28f, 4f))
        assertEquals(StudioTransform(), ui.draft.value)
        val edge = (original[0] + original[1]) / 2f
        ui.pointer(Press, edge)
        ui.pointer(Release, edge + Offset(18f, 0f))
        ui.key(Key.CtrlLeft, false)
        assertTrue(ui.draft.value.sheared)
        assertNotNull(ui.draft.value.destination(ui.editor.source))
        ui.click(Res.string.common_done)
        assertEquals(ui.requests.last(), ui.commits.single())
    }

    @Test fun narrowWindowsKeepBothExitsReachableWithoutScrollingPastTheOptions() {
        val size = IntSize(318, 400)
        for (apply in listOf(true, false)) Editor(size = size).use { ui ->
            val cancel = assertNotNull(ui.find(Res.string.common_cancel)).boundsInRoot
            val done = ui.done
            assertTrue(cancel.left >= 0f && cancel.right <= done.left && done.right <= size.width)
            assertTrue(done.width > 16f && cancel.width > 16f && done.bottom <= size.height)
            ui.key(Key.DirectionRight)
            ui.pointer(Press, if (apply) done.center else cancel.center)
            ui.pointer(Release, if (apply) done.center else cancel.center)
            assertEquals(!apply, ui.cancelled)
            if (apply) assertEquals(StudioTransform(tx = 1f), ui.commits.single()) else assertTrue(ui.commits.isEmpty())
        }
    }

    @Test fun wheelZoomAnchorsTheHandleAndNudgeStillMovesOneDocumentPixel() = Editor().use { ui ->
        val pivot = ui.frame.corners.first()
        val zoom = ui.state.viewport.scale
        ui.pointer(PointerEventType.Scroll, pivot, scroll = -1f)
        assertTrue(ui.state.viewport.scale > zoom)
        assertTrue((ui.frame.corners.first() - pivot).getDistance() < .01f)
        val end = pivot + Offset(43f, -12f)
        ui.pointer(Press, pivot, middle = true)
        ui.pointer(Move, end, middle = true)
        ui.pointer(Release, end, middle = true)
        assertTrue((ui.frame.corners.first() - end).getDistance() < .01f)
        assertEquals(StudioTransform(), ui.draft.value)
        assertFalse(ui.draft.canUndo)
        ui.click(Res.string.transform_nudge)
        ui.click(Res.string.transform_move_left)
        assertEquals(StudioTransform(tx = -1f), ui.draft.value)
        ui.click(Res.string.common_cancel)
        assertTrue(ui.cancelled)
        assertTrue(ui.commits.isEmpty())
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun numericEditorCanDiscardItsEditsOrCommitTheWholeCanvasDraft() = Editor().use { ui ->
        ui.click(Res.string.transform_flip)
        ui.click(Res.string.transform_flip_h)
        val flipped = StudioTransform(scaleX = -1f)
        assertEquals(flipped, ui.draft.value)
        ui.chooseModeItem(Res.string.transform_mode_standard, Res.string.transform_numeric)
        assertTrue(ui.editor.details)
        for (key in listOf(Key.DirectionLeft, Key.Enter, Key.Escape)) {
            assertFalse(ui.editor.key(ui.state, KeyEvent(key, KeyEventType.KeyDown)))
        }
        ui.editX("17.5")
        ui.click(Res.string.cancel)
        assertFalse(ui.editor.details)
        assertEquals(flipped, ui.draft.value)
        assertFalse(ui.cancelled)
        assertTrue(ui.commits.isEmpty())
        ui.chooseModeItem(Res.string.transform_mode_standard, Res.string.transform_numeric)
        ui.editX("-12.25")
        ui.click(Res.string.transform_apply)
        assertEquals(listOf(flipped.copy(tx = -12.25f)), ui.commits)
    }
}
