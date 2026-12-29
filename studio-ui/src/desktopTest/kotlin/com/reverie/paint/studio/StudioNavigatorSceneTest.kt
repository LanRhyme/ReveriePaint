// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Move
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Press
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Release
import androidx.compose.ui.input.pointer.PointerEventType.Companion.Scroll
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import com.reverie.paint.model.ReferenceViewState
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioNavigatorSceneTest {
    private fun tile(left: Int, color: Color): DisplayTile {
        val bitmap = ImageBitmap(301, 400)
        Canvas(bitmap).drawRect(0f, 0f, 301f, 400f, Paint().apply { this.color = color })
        return DisplayTile(
            bitmap, IntOffset((left - 1).coerceAtLeast(0), 0),
            Rect(left.toFloat(), 0f, left + 300f, 400f),
        )
    }

    private val tiles = listOf(tile(0, Color.Red), tile(300, Color.Blue))

    private class Tablet : TabletPressureSource {
        var users = 0
        var reads = 0
        var packet: Float? = null
        override fun acquire() { users++ }
        override fun release() { users-- }
        override fun pressure(event: PointerEvent): Float? {
            reads++
            return packet
        }
    }

    private inner class Panel(
        width: Int = 300, height: Int = 232, density: Float = 1f, overview: Boolean = false,
        tablet: TabletPressureSource? = null,
    ) : AutoCloseable {
        val state = StudioState().apply {
            showNavigator = true
            document = document.copy(width = 600, height = 400)
            viewport.resize(300, 180, 600, 400)
            viewport.reset(actual = true)
        }
        val view = state.viewport
        var focused by mutableStateOf(true)
        private val window = object : WindowInfo {
            override val isWindowFocused get() = focused
        }
        private var time = 0L
        private var imageTab = ""
        private var canvasTab = ""
        private var settings = ""
        var opened = 0
        private var label = ""
        private var zoom = ""
        private val scene = ImageComposeScene(width, height, Density(density)) {
            imageTab = stringResource(Res.string.reference_tab_image)
            canvasTab = stringResource(Res.string.reference_tab_canvas)
            settings = stringResource(Res.string.common_settings)
            label = stringResource(Res.string.navigator_area)
            zoom = stringResource(Res.string.zoom_in)
            CompositionLocalProvider(LocalWindowInfo provides window, LocalTabletPressureSource provides tablet) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    val draw: TileRenderer = { drawDisplayTiles(tiles, it) }
                    if (overview) StudioOverview(state, draw) { opened++ }
                    else StudioNavigator(state, draw)
                }
            }
        }

        init { render() }

        fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        fun controlsVisible() = byLabel(zoom) != null

        fun compactImageTab() = assertNotNull(byLabel(imageTab)).boundsInRoot.center
        fun compactCanvasTab() = assertNotNull(byLabel(canvasTab)).boundsInRoot.center
        fun settingsButton() = assertNotNull(byLabel(settings)).boundsInRoot

        fun area() = assertNotNull(byLabel(label))

        private fun byLabel(label: String): SemanticsNode? {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            return scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        }

        fun point(x: Float, y: Float): Offset {
            val bounds = area().boundsInRoot
            val fit = minOf(bounds.width / 600f, bounds.height / 400f) * .95f
            return bounds.center + state.reference.navigatorPan + Offset(x - 300f, y - 200f) * fit
        }

        @OptIn(InternalComposeUiApi::class)
        fun touch(event: PointerEventType, first: Offset, second: Offset? = null) {
            val fingers = buildList {
                add(ComposeScenePointer(PointerId(1), first, event != Release || second != null, PointerType.Touch))
                if (second != null) add(ComposeScenePointer(PointerId(2), second, event != Release, PointerType.Touch))
            }
            scene.sendPointerEvent(event, fingers, timeMillis = time)
            render()
        }

        fun pointer(
            event: PointerEventType, point: Offset, scroll: Float = 0f, alt: Boolean = false,
            type: PointerType = PointerType.Mouse,
        ) {
            scene.sendPointerEvent(
                event, position = point, type = type, timeMillis = time,
                buttons = PointerButtons(isPrimaryPressed = event == Press || event == Move),
                button = if (event == Press || event == Release) PointerButton.Primary else null,
                scrollDelta = Offset(0f, scroll), keyboardModifiers = PointerKeyboardModifiers(isAltPressed = alt),
            )
            render()
        }

        fun awaitSample(expected: Color?) {
            val timeout = if (expected == null) state.sampling.longPressDelayMs + 120L else 3_000L
            val start = System.nanoTime()
            while (state.reference.picked == null && System.nanoTime() - start < timeout * 1_000_000L) {
                Thread.sleep(15)
                render()
            }
            assertEquals(expected, state.reference.picked)
        }

        fun advance(millis: Long) { time += millis }

        fun click(point: Offset) {
            pointer(Press, point)
            pointer(Release, point)
        }

        fun center(x: Float, y: Float) {
            val result = FloatArray(2)
            view.screenToDoc(150f, 90f, result)
            assertEquals(x, result[0], .002f)
            assertEquals(y, result[1], .002f)
        }

        fun pixels(): PixelMap {
            time += 16
            return scene.render(time * 1_000_000).use { it.toComposeImageBitmap().toPixelMap() }
        }

        override fun close() = scene.close()
    }

    @Test fun tilesStayUprightAndOnlyTheRegionOutsideTheMainViewIsDimmed() = Panel().use { panel ->
        val left = panel.point(200f, 200f)
        val right = panel.point(400f, 200f)
        val outside = panel.point(30f, 200f)
        val image = panel.pixels()
        assertEquals(Color.Red, image[left.x.toInt(), left.y.toInt()])
        assertEquals(Color.Blue, image[right.x.toInt(), right.y.toInt()])
        assertTrue(image[outside.x.toInt(), outside.y.toInt()].red < .85f)
        panel.view.mirror()
        panel.view.pan(200f, 0f)
        panel.render()
        val panned = panel.pixels()
        assertTrue(panned[left.x.toInt(), left.y.toInt()].red < .85f)
        assertEquals(Color.Blue, panned[right.x.toInt(), right.y.toInt()])
    }

    @Test fun anUnchangedFitStillReprojectsWhenOnlyTheCanvasWidthChanges() = Panel().use { panel ->
        val sample = panel.point(100f, 200f)
        val scale = panel.view.scale
        assertTrue(panel.pixels()[sample.x.toInt(), sample.y.toInt()].red < .85f)
        panel.view.resize(500, 180, 600, 400)
        panel.render()
        assertEquals(scale, panel.view.scale)
        assertEquals(Color.Red, panel.pixels()[sample.x.toInt(), sample.y.toInt()])
    }

    @Test fun frameDragPreservesGrabOffsetAfterRotationAndMirroring() = Panel(450, 348, 1.5f).use { panel ->
        panel.view.mirror()
        panel.view.rotate(true)
        panel.render()
        panel.pointer(Press, panel.point(320f, 210f))
        panel.center(300f, 200f)
        panel.pointer(Move, panel.point(270f, 240f))
        panel.center(250f, 230f)
        panel.pointer(Release, panel.point(250f, 260f))
        panel.center(230f, 250f)
        assertEquals(Offset.Zero, panel.state.reference.navigatorPan)
        assertTrue(panel.controlsVisible())
    }

    @Test fun outsideDragMovesTilesAndFrameTogetherThenHitTestingUsesTheNewOrigin() = Panel().use { panel ->
        val old = panel.point(350f, 200f)
        assertEquals(Color.Blue, panel.pixels()[old.x.toInt(), old.y.toInt()])
        val from = panel.point(50f, 200f)
        val delta = Offset(60f, 6f)
        panel.pointer(Press, from)
        panel.center(300f, 200f)
        panel.pointer(Move, from + delta)
        panel.pointer(Release, from + delta)
        panel.center(300f, 200f)
        assertEquals(delta, panel.state.reference.navigatorPan)
        val image = panel.pixels()
        assertEquals(Color.Red, image[old.x.toInt(), old.y.toInt()])
        val shifted = panel.point(350f, 200f)
        assertEquals(Color.Blue, image[shifted.x.toInt(), shifted.y.toInt()])
        panel.pointer(Press, shifted)
        panel.pointer(Release, panel.point(380f, 210f))
        panel.center(330f, 210f)
        assertEquals(delta, panel.state.reference.navigatorPan)
    }

    @Test fun tapTogglesBarsAndDoubleTapCentersOnlyThePreview() = Panel(overview = true).use { panel ->
        val bounds = panel.area().boundsInRoot
        val delta = Offset(22f, -9f)
        val from = panel.point(50f, 200f)
        panel.view.pan(20f, 10f)
        val main = panel.view.view
        panel.pointer(Press, from)
        panel.pointer(Release, from + delta)
        assertTrue(panel.controlsVisible())
        val at = panel.point(330f, 200f)
        panel.click(at)
        assertFalse(panel.controlsVisible())
        assertEquals(bounds, panel.area().boundsInRoot)
        assertEquals(delta, panel.state.reference.navigatorPan)
        panel.click(at)
        assertFalse(panel.controlsVisible())
        assertEquals(Offset.Zero, panel.state.reference.navigatorPan)
        panel.advance(350L)
        panel.click(panel.point(40f, 200f))
        assertTrue(panel.controlsVisible())
        assertEquals(main, panel.view.view)
    }

    @Test fun newDocumentResetsPreviewAndRebindsDragsEvenAtTheSameSize() = Panel().use { panel ->
        val old = panel.state.reference
        val point = panel.point(40f, 200f)
        val delta = Offset(25f, 12f)
        panel.pointer(Press, point)
        panel.pointer(Release, point + delta)
        panel.click(panel.point(300f, 200f))
        assertTrue(old.navigatorBarsCollapsed)
        assertEquals(delta, old.navigatorPan)

        panel.state.resetReferenceWindow()
        panel.render()
        assertTrue(panel.controlsVisible())
        assertEquals(Offset.Zero, panel.state.reference.navigatorPan)
        panel.pointer(Press, point)
        panel.pointer(Release, point - delta)
        assertEquals(-delta, panel.state.reference.navigatorPan)
        assertEquals(delta, old.navigatorPan)
    }

    @Test fun lockedViewStillAllowsPreviewPanAndCancellationRestoresIt() = Panel().use { panel ->
        panel.view.locked = true
        panel.render()
        val original = panel.view.view
        val frame = panel.point(300f, 200f)
        panel.pointer(Press, frame)
        panel.pointer(Release, frame + Offset(20f, 0f))
        panel.pointer(Scroll, frame, -1f)
        val from = panel.point(40f, 200f)
        val target = from + Offset(45f, 12f)
        panel.pointer(Press, from)
        panel.pointer(Move, target)
        assertEquals(Offset(45f, 12f), panel.state.reference.navigatorPan)
        panel.focused = false
        panel.render()
        panel.pointer(Release, target)
        assertEquals(Offset.Zero, panel.state.reference.navigatorPan)
        assertEquals(original, panel.view.view)
    }

    @Test fun navigatorUsesTheSameFractionalZoomPreferenceAsTheCanvas() = Panel().use { panel ->
        panel.state.appearance.gestures = CanvasGestureOptions(wheelPercent = 50)
        val pivot = panel.point(320f, 210f)
        panel.pointer(Scroll, pivot, -.5f)
        assertTrue(panel.view.scale in 1.04f..1.05f)
        repeat(3) { panel.pointer(Scroll, pivot, -.5f) }
        assertEquals(1.2f, panel.view.scale, .001f)
    }

    @Test fun scrollAnchorsTheHoveredPixelAndCanFindAnOffscreenTarget() = Panel().use { panel ->
        panel.pointer(Scroll, panel.point(320f, 210f), -1f)
        assertEquals(1.2f, panel.view.scale, .001f)
        val pixel = FloatArray(2)
        panel.view.screenToDoc(170f, 100f, pixel)
        assertEquals(320f, pixel[0], .001f)
        assertEquals(210f, pixel[1], .001f)
        panel.pointer(Scroll, panel.point(560f, 302f), 1f)
        assertEquals(1f, panel.view.scale, .001f)
        panel.center(560f, 302f)
    }

    @Test fun focusLossRollsBackAndDisabledOrBlankAreasDoNotMoveTheCanvas() = Panel(55, 39).use { panel ->
        val initial = panel.view.view
        panel.click(panel.area().boundsInRoot.topLeft + Offset(1f, 1f))
        assertEquals(initial, panel.view.view)
        panel.pointer(Press, panel.point(300f, 200f))
        panel.pointer(Move, panel.point(520f, 300f))
        assertNotEquals(initial, panel.view.view)
        panel.focused = false
        panel.render()
        panel.pointer(Release, panel.point(520f, 300f))
        panel.center(300f, 200f)
        panel.focused = true
        panel.state.busy = true
        panel.render()
        assertTrue(SemanticsProperties.Disabled in panel.area().config)
        panel.click(panel.point(500f, 300f))
        panel.center(300f, 200f)
        panel.state.busy = false
        panel.state.document = panel.state.document.copy(width = 0, height = 0)
        panel.render()
        assertTrue(SemanticsProperties.Disabled in panel.area().config)
    }

    @Test fun compactTabsAllowBothDirectionsAndKeepSettingsInView() = Panel(110, 160, overview = true).use { panel ->
        assertTrue(panel.settingsButton().right <= 110f)
        panel.click(panel.compactImageTab())
        assertFalse(panel.state.showNavigator)
        assertEquals(1, panel.opened)
        assertTrue(panel.settingsButton().right <= 110f)
        panel.click(panel.compactCanvasTab())
        assertTrue(panel.state.showNavigator)
        panel.state.reference.install("test", ImageBitmap(12, 10))
        panel.click(panel.compactImageTab())
        assertFalse(panel.state.showNavigator)
        assertEquals(1, panel.opened)
    }

    @Test fun independentTabTransformsRoundTripAndRespectRotationLock() {
        val state = StudioState()
        val image = ReferenceViewState(
            grayscale = true, flipped = true, collapsed = true, zoom = 1.4f, rotation = -30f, panX = 6f, panY = 7f,
            canvasZoom = 2f, canvasRotation = 90f, canvasPanX = 23f, canvasPanY = -13f, tab = 1,
            open = state.referenceViewState().open,
        )
        state.restoreReferenceView(image.copy(open = !image.open))
        assertEquals(image, state.referenceViewState())
        state.reference.centerNavigator()
        assertEquals(image.copy(canvasRotation = 0f, canvasPanX = 0f, canvasPanY = 0f), state.referenceViewState())
        state.referenceAllowRotation = false
        assertEquals(0f, state.referenceViewState().rotation)
        state.restoreReferenceView(image)
        assertEquals(image.copy(rotation = 0f, canvasRotation = 0f), state.referenceViewState())
    }

    @Test fun pinchReplacesFrameDragAndSuppressesRemainingFingerUntilLift() = Panel().use { panel ->
        val center = panel.point(300f, 200f)
        val start = Offset(32f, 0f)
        val end = Offset(48f, 36f)
        val shifted = center + Offset(12f, -8f)
        panel.touch(Press, center - start)
        panel.touch(Press, center - start, center + start)
        panel.touch(Move, shifted - end, shifted + end)
        panel.touch(Release, shifted - end, shifted + end)
        panel.touch(Move, center)
        panel.touch(Release, center)
        val view = panel.state.referenceViewState()
        assertEquals(60f / 32f, view.canvasZoom, .001f)
        assertEquals(25f, view.canvasRotation, .001f)
        assertEquals(12f, view.canvasPanX, .001f)
        assertEquals(-8f, view.canvasPanY, .001f)
        panel.center(300f, 200f)
        assertTrue(panel.controlsVisible())
        panel.click(center)
        panel.click(center)
        assertEquals(1f, panel.state.referenceViewState().canvasZoom)
        assertEquals(0f, panel.state.referenceViewState().canvasRotation)
    }

    @Test fun rotatedMirroredTilesUseSameProjectionForFrameDragAndEyedropper() = Panel().use { panel ->
        panel.state.restoreReferenceView(ReferenceViewState(tab = 1, flipped = true, canvasRotation = 90f))
        panel.render()
        val center = panel.point(300f, 200f)
        val target = center + Offset(0f, 24f)
        assertEquals(Color.Red, panel.pixels()[target.x.toInt(), target.y.toInt()])
        panel.pointer(Press, center)
        panel.pointer(Release, target)
        panel.center(300f - 24f / .475f, 200f)
        panel.state.reference.grayscale = true
        var sampled = -1
        panel.state.referenceCanvasColorAt = { x, _ -> sampled = x; Color.Red }
        panel.render()
        panel.pointer(Press, target, alt = true)
        panel.pointer(Release, target, alt = true)
        assertEquals(249, sampled)
        assertEquals(.213f, panel.state.color.red, .005f)
        assertEquals(panel.state.color.red, panel.state.color.blue)
        val gray = panel.pixels()[target.x.toInt(), target.y.toInt()]
        assertEquals(gray.red, gray.blue, .005f)
    }

    @Test fun longPressUsesTheReferenceOffsetAndCommitsOnlyOnRelease() = Panel().use { panel ->
        panel.state.tool = StudioTool.Eraser
        panel.state.sampling.sensitivity = 5
        panel.state.referenceCanvasColorAt = { _, y -> if (y < 100) Color.Blue else Color.Red }
        val center = panel.point(300f, 200f)
        panel.touch(Press, center)
        panel.awaitSample(Color.Blue)
        panel.touch(Release, center)
        assertEquals(Color.Blue, panel.state.color)
        assertEquals(StudioTool.Brush, panel.state.tool)
        assertNull(panel.state.reference.picked)
        assertTrue(panel.controlsVisible())
    }

    @Test fun navigatorRestrictsOnlyThePenHoldAndPreservesManualPickingAndPanning() = Panel().use { panel ->
        val state = panel.state
        state.sampling.sensitivity = 5
        state.penOnlyMode = true
        state.referenceCanvasColorAt = { _, _ -> Color.Red }
        state.tool = StudioTool.Eraser
        panel.render()
        val center = panel.point(300f, 200f)
        val pen = PointerType.Stylus
        panel.pointer(Press, center, type = pen)
        panel.awaitSample(null)
        panel.pointer(Release, center + Offset(19f, 0f), type = pen)
        panel.center(340f, 200f)
        assertEquals(StudioTool.Eraser, state.tool)
        panel.pointer(Press, center, alt = true, type = pen)
        assertEquals(Color.Red, state.reference.picked)
        panel.pointer(Release, center, alt = true, type = pen)
        assertEquals(Color.Red, state.color)
        assertEquals(StudioTool.Eraser, state.tool)

        state.penModeStylusEyedropperEnabled = true
        panel.render()
        panel.pointer(Press, center, type = pen)
        panel.awaitSample(Color.Red)
        panel.pointer(Release, center, type = pen)
        assertEquals(StudioTool.Brush, state.tool)
    }

    @Test fun referenceDistinguishesLateTabletPacketsFromMouseHoldsAndReleasesUnusedSource() {
        val tablet = Tablet()
        Panel(overview = true, tablet = tablet).use { panel ->
            val state = panel.state
            val image = ImageBitmap(60, 40)
            Canvas(image).drawRect(0f, 0f, 60f, 40f, Paint().apply { color = Color.Green })
            state.reference.install("sample", image)
            state.showNavigator = false
            state.sampling.sensitivity = 5
            state.tool = StudioTool.Eraser
            panel.render()
            assertEquals(0, tablet.users)
            val original = state.color
            val center = Offset(150f, 116f)
            val near = center + Offset(1f, 0f)
            state.penOnlyMode = true
            panel.render()
            assertEquals(1, tablet.users)
            panel.pointer(Press, center)
            tablet.packet = .5f
            panel.pointer(Move, near)
            tablet.packet = null
            panel.pointer(Move, center)
            panel.awaitSample(null)
            panel.pointer(Release, center)
            assertEquals(original, state.color)
            assertEquals(StudioTool.Eraser, state.tool)

            panel.pointer(Press, center)
            panel.awaitSample(Color.Green)
            tablet.packet = .6f
            panel.pointer(Move, near)
            assertNull(state.reference.picked)
            panel.pointer(Release, near)
            assertEquals(original, state.color)
            tablet.packet = null
            panel.pointer(Press, center)
            panel.awaitSample(Color.Green)
            panel.pointer(Release, center)
            assertEquals(Color.Green, state.color)
            assertEquals(StudioTool.Brush, state.tool)

            state.sampling.longPressEnabled = false
            panel.render()
            assertEquals(0, tablet.users)
            state.sampling.longPressEnabled = true
            state.reference.sample = true
            panel.render()
            assertEquals(0, tablet.users)
            val reads = tablet.reads
            tablet.packet = .7f
            panel.pointer(Press, center)
            assertEquals(Color.Green, state.reference.picked)
            panel.pointer(Release, center)
            assertEquals(reads, tablet.reads)
            state.reference.sample = false
            panel.render()
            assertEquals(1, tablet.users)
            state.penModeStylusEyedropperEnabled = true
            panel.render()
            assertEquals(0, tablet.users)
        }
    }

    @Test fun transparentAndCancelledSamplesKeepTheOriginalColor() = Panel().use { panel ->
        val target = panel.point(280f, 200f)
        val color = panel.state.color
        panel.state.referenceCanvasColorAt = { _, _ -> Color.Transparent }
        panel.pointer(Press, target, alt = true)
        assertNull(panel.state.reference.picked)
        panel.pointer(Release, target, alt = true)
        assertEquals(color, panel.state.color)
        panel.state.referenceCanvasColorAt = { _, _ -> Color.Yellow }
        panel.pointer(Press, target, alt = true)
        assertEquals(Color.Yellow, panel.state.reference.picked)
        panel.focused = false
        panel.render()
        panel.pointer(Release, target, alt = true)
        assertNull(panel.state.reference.picked)
        assertEquals(color, panel.state.color)
    }

    @Test fun hiddenFrameStopsBothDimmingAndMainViewDrag() = Panel().use { panel ->
        panel.state.referenceShowViewport = false
        panel.render()
        val outside = panel.point(30f, 200f)
        assertEquals(Color.Red, panel.pixels()[outside.x.toInt(), outside.y.toInt()])
        val center = panel.point(300f, 200f)
        panel.pointer(Press, center)
        panel.pointer(Release, center + Offset(25f, 0f))
        panel.center(300f, 200f)
        assertEquals(Offset(25f, 0f), panel.state.reference.navigatorPan)
    }

    @Test fun multipleImagesRenderAndSampleIndependentlyWhileGapsLeaveColorAlone() =
        Panel(overview = true).use { panel ->
            fun solid(name: String, w: Int, color: Color): ReferenceImage {
                val bitmap = ImageBitmap(w, w * 2)
                Canvas(bitmap).drawRect(0f, 0f, w.toFloat(), w * 2f, Paint().apply { this.color = color })
                return ReferenceImage(name, bitmap)
            }
            val red = solid("red", 25, Color.Red)
            val blue = solid("blue", 40, Color.Blue)
            val images = mutableListOf(red, blue)
            val reference = panel.state.reference
            reference.install(images)
            images.clear()
            assertEquals(listOf(red, blue), reference.images)
            assertSame(red.bitmap, reference.image)
            assertEquals("red", reference.fileName)
            panel.state.showNavigator = false
            panel.render()
            fun pick(x: Float) {
                val point = Offset(x, 116f)
                panel.pointer(Press, point, alt = true)
                panel.pointer(Release, point, alt = true)
            }
            val image = panel.pixels()
            assertEquals(Color.Red, image[90, 116])
            assertEquals(Color.Blue, image[210, 116])
            pick(90f)
            assertEquals(Color.Red, panel.state.color)
            pick(150f)
            assertEquals(Color.Red, panel.state.color)
            pick(210f)
            assertEquals(Color.Blue, panel.state.color)
            panel.state.restoreReferenceView(ReferenceViewState(rotation = 90f, flipped = true, panY = 4f))
            panel.render()
            assertEquals(Color.Blue, panel.pixels()[150, 65])
            reference.install("old", red.bitmap)
            assertEquals(listOf(ReferenceImage("old", red.bitmap)), reference.images)
            assertEquals(0f, panel.state.referenceViewState().rotation)
            reference.install("pending", null)
            assertTrue(reference.images.isEmpty())
            assertNull(reference.image)
            assertEquals("pending", reference.fileName)
            reference.install(emptyList())
            assertEquals("", reference.fileName)
        }

    @Test fun imageUsesItsOwnMirroredRotatedCoordinatesAndSharesCollapsedBars() = Panel(overview = true).use { panel ->
        val image = ImageBitmap(60, 40)
        Canvas(image).drawRect(0f, 0f, 30f, 40f, Paint().apply { color = Color.Green })
        panel.state.reference.install("sample", image)
        panel.state.restoreReferenceView(ReferenceViewState(flipped = true, rotation = 90f, canvasZoom = 1.5f))
        panel.render()
        val target = Offset(150f, 156f)
        panel.pointer(Press, target, alt = true)
        panel.pointer(Release, target, alt = true)
        assertEquals(Color.Green, panel.state.color)
        panel.pointer(Scroll, target, -1f)
        assertTrue(panel.state.referenceViewState().zoom > 1f)
        panel.click(target)
        assertTrue(panel.state.referenceViewState().collapsed)
        panel.click(target)
        assertEquals(1f, panel.state.referenceViewState().zoom)
        assertEquals(0f, panel.state.referenceViewState().rotation)
        assertEquals(1.5f, panel.state.referenceViewState().canvasZoom)
        panel.state.showNavigator = true
        panel.render()
        assertFalse(panel.controlsVisible())
    }
}
