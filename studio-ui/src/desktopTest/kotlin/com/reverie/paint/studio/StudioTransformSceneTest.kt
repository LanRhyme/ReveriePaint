// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toIntSize
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioTransformSceneTest {
    private class Editor(
        width: Int = 1440,
        height: Int = 960,
        dark: Boolean = false,
        selection: CanvasArea? = CanvasArea(100, 50, 200, 150),
        val standalone: TransformDraft? = null,
    ) : AutoCloseable {
        val state = StudioState().apply {
            val layer = StudioLayer(3L, "Test", true, false, 255)
            document = StudioDocument(400, 300, listOf(layer), 0, false, false, false, selection)
        }
        var focused by mutableStateOf(true)
        private val window = object : WindowInfo {
            override val isWindowFocused get() = focused
        }
        private var visible by mutableStateOf(true)
        var image by mutableStateOf<ImageBitmap?>(null)
        val requests = mutableListOf<StudioTransform>()
        val last get() = requests.last()
        var applied: StudioTransform? = null
        var cancelled = false
        private var time = 0L
        private val scene = ImageComposeScene(width, height, Density(1.5f)) {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                RevoTheme(RevoStyle(dark = dark)) {
                    if (standalone != null) {
                        TransformPreview(state.document, standalone, image, null, Modifier.fillMaxSize())
                    } else if (visible) StudioTransformDialog(
                        state, image, { requests += it },
                        { applied = it; visible = false }, { cancelled = true; visible = false },
                    )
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

        private fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return assertNotNull(
                scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) },
            )
        }

        fun named(id: StringResource): SemanticsNode {
            val label = runBlocking { getString(id) }
            return find {
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
            }
        }

        val area get() = named(Res.string.transform_preview).boundsInRoot
        val frame get() = TransformFrame(
            400, 300, state.document.transformSource, standalone?.value ?: last, area.size.toIntSize(), 1.5f,
        )
        val canApply get() = SemanticsProperties.Disabled !in named(Res.string.transform_apply).config

        fun click(id: StringResource) {
            val node = named(id)
            assertFalse(SemanticsProperties.Disabled in node.config)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun edit(id: StringResource, text: String) {
            assertTrue(named(id).config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) == true)
            render()
        }

        fun scroll() {
            val column = find { SemanticsProperties.VerticalScrollAxisRange in it }
            assertTrue(column.config[SemanticsActions.ScrollBy].action?.invoke(0f, 5000f) == true)
            render(56)
        }

        fun pointer(event: PointerEventType, local: Offset, shift: Boolean = false) {
            scene.sendPointerEvent(
                event, area.topLeft + local, type = PointerType.Mouse, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = event != Release),
                keyboardModifiers = PointerKeyboardModifiers(isShiftPressed = shift),
                button = if (event == Move) null else PointerButton.Primary,
            )
            render()
        }

        fun publish(color: Color) {
            val bitmap = ImageBitmap(40, 30)
            Canvas(bitmap).drawRect(0f, 0f, 40f, 30f, Paint().apply { this.color = color })
            image = bitmap
            render()
            val point = area.center
            time += 16
            scene.render(time * 1_000_000).use {
                assertEquals(color, it.toComposeImageBitmap().toPixelMap()[point.x.toInt(), point.y.toInt()])
            }
        }

        fun edgeCoverage(background: Color): Float {
            publish(background)
            val corners = frame.corners
            val top = area.topLeft + corners[0] * .75f + corners[1] * .25f
            time += 16
            return scene.render(time * 1_000_000).use { image ->
                val pixels = image.toComposeImageBitmap().toPixelMap()
                var coverage = 0f
                for (dy in -5..5) {
                    val pixel = pixels[top.x.toInt(), top.y.toInt() + dy]
                    coverage += if (background == Color.Black) pixel.red else 1f - pixel.red
                }
                coverage
            }
        }

        override fun close() = scene.close()
    }

    @Test fun previewPublicationDuringADragNeverInterruptsItOrStartsARequestLoop() {
        Editor().use { ui ->
            assertTrue(ui.state.editingText)
            assertEquals(listOf(StudioTransform()), ui.requests)
            val frame = ui.frame
            ui.publish(Color.Red)
            assertEquals(1, ui.requests.size)
            ui.pointer(Press, frame.center)
            ui.pointer(Move, frame.center + Offset(10f, 4f) * frame.fit)
            assertEquals(10f, ui.last.tx, .001f)
            val count = ui.requests.size
            ui.publish(Color.Blue)
            assertEquals(count, ui.requests.size)
            ui.pointer(Move, frame.center + Offset(22f, 17f) * frame.fit)
            ui.pointer(Release, frame.center + Offset(31.5f, 6f) * frame.fit)
            assertEquals(31.5f, ui.last.tx, .001f)
            assertEquals(6f, ui.last.ty, .001f)
            ui.click(Res.string.transform_apply)
            assertEquals(ui.last, ui.applied)
            assertFalse(ui.state.editingText)
        }
    }

    @Test fun cornersAndRotationHandleWorkWithSignedScaleAndSnapping() {
        Editor(dark = true).use { ui ->
            ui.click(Res.string.transform_flip_x)
            val frame = ui.frame
            val corner = frame.corners[0]
            val end = (corner + frame.center) / 2f
            ui.pointer(Press, corner)
            ui.pointer(Move, end)
            ui.pointer(Release, end)
            assertEquals(-.5f, ui.last.scaleX, .001f)
            assertEquals(.5f, ui.last.scaleY, .001f)
            ui.click(Res.string.transform_snap)
            val turning = ui.frame
            ui.pointer(Press, turning.knob)
            ui.pointer(Release, turning.center + Offset(72f, -5f))
            assertEquals(90f, ui.last.rotation)
            ui.click(Res.string.transform_reset)
            assertEquals(StudioTransform(), ui.last)
            ui.click(Res.string.cancel)
            assertTrue(ui.cancelled)
            assertNull(ui.applied)
            assertFalse(ui.state.editingText)
        }
    }

    @Test fun decimalEditsUpdateTheLinkedAxisAndInvalidTextCannotBeApplied() {
        Editor(selection = null).use { ui ->
            ui.edit(Res.string.transform_x, "-12.25")
            ui.edit(Res.string.transform_scale_y, "-75.5")
            assertEquals(StudioTransform(-12.25f, 0f, .755f, -.755f), ui.last)
            ui.click(Res.string.keep_proportions)
            ui.edit(Res.string.transform_scale_x, "120")
            ui.edit(Res.string.transform_rotation, "-")
            assertFalse(ui.canApply)
            ui.named(Res.string.transform_invalid)
            assertEquals(0f, ui.last.rotation)
            ui.edit(Res.string.transform_rotation, "127,5")
            ui.click(Res.string.transform_cw)
            ui.click(Res.string.resize_nearest)
            assertTrue(ui.canApply)
            ui.click(Res.string.transform_apply)
            assertEquals(StudioTransform(-12.25f, 0f, 1.2f, -.755f, -142.5f, true), ui.applied)
        }
    }

    @Test fun movingOutsideDisablesApplyButKeepsTheAreaDraggable() {
        Editor().use { ui ->
            ui.edit(Res.string.transform_x, "-300")
            assertEquals(-300f, ui.last.tx)
            assertFalse(ui.canApply)
            ui.named(Res.string.transform_outside)
            val frame = ui.frame
            val center = frame.canvas.center
            ui.pointer(Press, center)
            ui.pointer(Release, center + Offset(95f, 0f) * frame.fit)
            assertEquals(-205f, ui.last.tx, .001f)
            assertTrue(ui.canApply)
            ui.named(Res.string.transform_clip)
            ui.state.busy = true
            ui.render()
            assertFalse(ui.canApply)
        }
    }

    @Test fun numericPreviewAdaptsItsOutlineToTheCurrentImageAtFractionalDensity() {
        Editor(720, 540, standalone = TransformDraft()).use { ui ->
            assertEquals(1.5f, ui.edgeCoverage(Color.Black), .55f)
            assertEquals(1.5f, ui.edgeCoverage(Color.White), .55f)
        }
    }

    @Test fun losingWindowFocusCancelsTheInProgressGesture() {
        // Dialog windows own their own WindowInfo. Host the same interactive content under a test window.
        val draft = TransformDraft()
        Editor(600, 450, standalone = draft).use { ui ->
            val frame = ui.frame
            ui.pointer(Press, frame.center)
            ui.pointer(Move, frame.center + Offset(40f, -27f))
            assertNotEquals(StudioTransform(), draft.value)
            ui.focused = false
            ui.render()
            ui.pointer(Release, frame.center + Offset(60f, 0f))
            assertEquals(StudioTransform(), draft.value)
            assertFalse(draft.canUndo)
        }
    }

    @Test fun compactWindowsKeepTheHeaderVisibleAndAllowScrollingThroughSamplingOptions() {
        for (width in listOf(480, 1260)) {
            Editor(width, 405, dark = true).use { ui ->
                val apply = ui.named(Res.string.transform_apply).boundsInRoot
                assertTrue(apply.height > 0)
                ui.scroll()
                assertEquals(apply, ui.named(Res.string.transform_apply).boundsInRoot)
                assertTrue(ui.named(Res.string.resize_nearest).boundsInRoot.height >= 24f * 1.5f)
                ui.click(Res.string.resize_nearest)
                ui.click(Res.string.transform_apply)
                assertTrue(ui.applied!!.nearest)
            }
        }
    }

    @Test fun edgeStretchAndShiftSnapAreIndependentPreviewUndoSteps() {
        Editor().use { ui ->
            val frame = ui.frame
            val right = (frame.corners[1] + frame.corners[2]) * .5f
            val end = frame.center + (right - frame.center) * .5f
            ui.pointer(Press, right)
            ui.pointer(Move, (right + end) * .5f)
            ui.pointer(Release, end)
            val stretched = ui.last
            assertEquals(.5f, stretched.scaleX, .001f)
            assertEquals(1f, stretched.scaleY)
            ui.pointer(Press, frame.center)
            ui.pointer(Release, frame.center + Offset(35f, 2f) * frame.fit, shift = true)
            assertEquals(35f, ui.last.tx, .001f)
            assertEquals(0f, ui.last.ty, .001f)
            ui.click(Res.string.undo)
            assertEquals(stretched, ui.last)
            ui.click(Res.string.undo)
            assertEquals(StudioTransform(), ui.last)
            ui.pointer(Press, frame.center)
            ui.pointer(Release, frame.center + Offset(35f, 2f) * frame.fit)
            assertEquals(2f, ui.last.ty, .001f)
            assertNull(ui.applied)
        }
    }

    @Test fun nudgeAndHalfTurnReachApplyWithoutCommittingIntermediateSteps() {
        Editor().use { ui ->
            ui.click(Res.string.transform_nudge)
            ui.click(Res.string.transform_move_left)
            ui.click(Res.string.transform_move_up)
            assertEquals(StudioTransform(-1f, -1f), ui.last)
            ui.click(Res.string.undo)
            assertEquals(StudioTransform(tx = -1f), ui.last)
            ui.click(Res.string.transform_nudge)
            ui.click(Res.string.transform_rotate_180)
            assertNull(ui.applied)
            ui.click(Res.string.transform_apply)
            assertEquals(StudioTransform(tx = -1f, rotation = 180f), ui.applied)
        }
    }
}
