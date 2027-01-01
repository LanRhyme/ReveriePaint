// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BackKeyAction
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.model.ReferenceViewState
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.model.TransformShape
import com.reverie.paint.model.PuppetPin
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.*
import com.reverie.paint.studio.create.TemplateDetails
import com.reverie.paint.studio.home.ArtworkAnimation
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.template_save_success
import com.reverie.paint.studio.resources.layer_toast_cleared
import com.reverie.paint.studio.resources.layer_mask_toast_cleared
import com.reverie.paint.studio.resources.toast_layer_delete_locked
import com.reverie.paint.studio.resources.canvas_toast_no_layer_content
import com.reverie.paint.studio.resources.reference_cache_failed
import com.reverie.paint.studio.resources.file_error
import com.reverie.paint.studio.resources.file_issue_changed
import com.reverie.paint.studio.resources.gallery_copy_files_failed
import com.reverie.paint.studio.resources.gallery_files_copied
import com.reverie.paint.studio.resources.ic_erase
import com.reverie.paint.studio.resources.ic_select
import com.reverie.paint.studio.resources.selection_toast_added
import com.reverie.paint.studio.resources.selection_toast_subtracted
import com.reverie.paint.studio.resources.selection_toast_intersected
import com.reverie.paint.studio.resources.toast_selection_from_layer_success
import com.reverie.paint.studio.resources.toast_selection_layer_empty
import com.reverie.paint.studio.resources.toast_selection_empty_pixels
import com.reverie.paint.studio.resources.timeline_inbetween_done
import com.reverie.paint.studio.resources.timeline_propagate_none
import com.reverie.paint.studio.resources.timeline_to_layers_done
import com.reverie.paint.studio.resources.toast_undo_vertex
import com.reverie.paint.studio.resources.shortcut_clipboard_unavailable
import com.reverie.paint.studio.resources.shortcut_unavailable
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.writeAndroidTimeline
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.CameraKey
import com.reverie.paint.desktop.files.readNamedGradient
import com.reverie.paint.desktop.files.writeGradient
import com.reverie.paint.desktop.files.ImportedTip
import com.reverie.paint.desktop.files.RecoveryStore
import kotlinx.coroutines.runBlocking
import java.awt.EventQueue
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

/** Exercises the real EDT -> serial worker -> JNI -> Skia path. Views never inspect the native singleton. */
class DesktopSessionTest {
    private val state = StudioState()
    private lateinit var session: DesktopSession
    private lateinit var controller: DesktopController
    private val closed = CountDownLatch(1)
    private val exited: Boolean get() = closed.count == 0L
    private val directory = createTempDirectory("reverie-studio-").toFile()
    private val recoveryRoot = File(directory, "copies")
    private val clipboard = Clipboard("session-test")
    private val preferences = DesktopPreferences(directory)

    private fun event(block: () -> Unit) = EventQueue.invokeAndWait(block)

    private fun waitForIo() = state.awaitDocumentIo()

    private fun edit(block: DesktopSession.() -> Unit) {
        val drained = CountDownLatch(1)
        event {
            session.block()
            session.settled { drained.countDown() }
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(drained.await(2, TimeUnit.SECONDS))
    }

    private fun pixel(x: Int, y: Int): Int {
        val tile = session.frame.single { x >= it.bounds.left && x < it.bounds.right &&
            y >= it.bounds.top && y < it.bounds.bottom }
        return tile.bitmap.toPixelMap()[x - tile.origin.x, y - tile.origin.y].toArgb()
    }

    @BeforeTest
    fun start() {
        event {
            session = DesktopSession(
                state, "Layer", "Paper", "Copy",
                DesktopClipboard { clipboard }, RecoveryStore(recoveryRoot), preferences.stampStore::mask,
                creationStats = preferences.creationStats, brushAssets = preferences.brushAssets,
                referenceStore = preferences.references, autoSave = DesktopAutoSave(autoSaveTime::get),
            )
            controller = DesktopController(
                session, preferences, WindowState(size = DpSize(1024.dp, 720.dp)),
                FileLabels("Open", "Save", "Export", "Untitled", "Recovered", "Reference"),
            ) { closed.countDown() }
            session.create(1050, 580, transparent = true)
        }
        waitForIo()
        assertNull(session.error)
    }

    @Test
    fun androidTimelineOpenAndExportLeaveTheDrawingAndItsUndoIntact() {
        val source = File(directory, "preview.revp")
        val archive = File(directory, "sequence.zip")
        writeAndroidTimeline(source)
        event {
            session.down(34f, 72f, 1f, StudioTool.Brush)
            session.up()
            controller.open(source)
        }
        waitForIo()
        val prompt = assertIs<Modal.Unsaved>(controller.modal)
        val previous = state.document
        val ink = pixel(34, 72)
        assertTrue(previous.modified)
        event {
            controller.modal = null
            prompt.proceed()
        }
        waitForIo()
        assertNull(session.error)
        val dialog = assertIs<Modal.Timeline>(controller.modal)
        assertEquals(6, dialog.source.preview.frames.size)
        assertNull(session.pendingCanvas)
        assertNull(session.timelineProgress)
        assertNull(session.source)
        assertNull(session.target)
        assertSame(previous, state.document)
        event {
            controller.modal = null
            session.writeTimeline(dialog.source, FileVersion.observe(archive), AnimationPlaybackMode.ONCE, 24)
        }
        waitForIo()
        assertNull(session.error)
        assertNull(session.timelineProgress)
        java.util.zip.ZipFile(archive).use { assertEquals(6, it.size()) }
        assertSame(previous, state.document)
        assertNotEquals(0, ink)
        assertEquals(ink, pixel(34, 72))
        // Undo/redo run on the engine queue without the exclusive file I/O busy flag.
        edit { command(Command.Undo) }
        assertEquals(0, pixel(34, 72))
        edit { command(Command.Redo) }
        assertEquals(ink, pixel(34, 72))
    }

    @Test
    fun timelineAutomaticBrushAndOnionShareNeitherSourcePixelsNorUndoHistory() {
        event { session.create(210, 90, transparent = true, animation = true) }
        waitForIo()
        fun times() = assertNotNull(state.animation.timeline).tracks.single().frames.map { it.time }
        fun brush(x: Float, color: Color) = edit {
            state.color = color
            down(x, 45f, 1f, StudioTool.Brush)
            up()
        }
        fun seek(time: Int) = edit { editTimeline(TimelineEdit.Seek(time)) }
        assertFalse(state.animation.manualKeyframes)
        brush(32f, Color.Red)
        val ink = pixel(32, 45)
        assertNotEquals(0, ink)
        seek(3)
        assertEquals(ink, pixel(32, 45))
        edit {
            down(171f, 45f, 1f, StudioTool.Brush)
            cancel()
        }
        assertEquals(listOf(0), times())
        assertEquals(ink, pixel(32, 45))
        brush(171f, Color.Blue)
        assertEquals(listOf(0, 3), times())
        assertEquals(0, pixel(32, 45))
        val blue = pixel(171, 45)
        assertNotEquals(0, blue)
        val doc = state.document
        val settings = OnionSettings(previous = 1, next = 0, opacity = 255, tint = 0, keyframesOnly = true)
        event { state.animation.applyOnion(settings) }
        waitForIo()
        assertSame(doc, state.document)
        assertTrue(state.animation.onionSkin)
        assertEquals(ink, pixel(32, 45))
        assertEquals(blue, pixel(171, 45))
        edit {
            state.color = Color.Green
            down(32f, 45f, 1f, StudioTool.Picker)
            up()
        }
        assertEquals(Color.Green, state.color, "the picker ignores ghosts over transparent pixels")
        seek(5)
        assertEquals(ink, pixel(32, 45))
        event { state.animation.applyOnion(settings.copy(keyframesOnly = false)) }
        waitForIo()
        assertEquals(0, pixel(32, 45))
        seek(3)
        assertEquals(ink, pixel(32, 45))
        event { state.animation.toggleOnion() }
        waitForIo()
        assertFalse(state.animation.onionSkin)
        assertEquals(0, pixel(32, 45))
        edit { command(Command.Undo) }
        assertEquals(listOf(0), times())
        assertEquals(ink, pixel(32, 45))
        edit { command(Command.Redo) }
        assertEquals(listOf(0, 3), times())
        assertEquals(blue, pixel(171, 45))
        event { state.animation.applyOnion(settings) }
        waitForIo()
        event { session.create(128, 80, transparent = true, animation = true) }
        waitForIo()
        assertEquals(settings, state.animation.onionSettings)
        assertFalse(state.animation.onionSkin)
        assertEquals(0, pixel(32, 45))
    }

    private fun timelineEdit(request: TimelineEdit) {
        // Exclusive timeline commands already own the busy flag, so settled() cannot enqueue another barrier.
        if (request is TimelineEdit.Seek) return edit { editTimeline(request) }
        event { assertNotNull(state.animation.onEdit).invoke(request) }
        waitForIo()
        assertNull(session.error)
    }

    @Test
    fun timelineImportCreatesATrackAndStaticMarkerAndUndoesWithoutChangingTheDestination() {
        val image = BufferedImage(13, 18, BufferedImage.TYPE_INT_ARGB).apply { setRGB(1, 1, Color.Green.toArgb()) }
        val file = File(directory, "cel.png")
        assertTrue(ImageIO.write(image, "png", file))
        val source = session.source
        val id = assertNotNull(state.document.current).id
        assertNotNull(state.animation.onImportMedia)
        event { session.importTimelineMedia(id, 0, 12, listOf(FileVersion.observe(file))) }
        waitForIo()
        assertNull(session.error)
        assertEquals(1, state.animation.timeline?.tracks?.size)
        assertEquals(Color.Green.toArgb(), pixel(1, 1))
        timelineEdit(TimelineEdit.StaticLayer(id, foreground = true, enabled = true))
        assertEquals(state.document.active, state.animation.timeline?.foregroundLayer)
        edit { command(Command.Undo) }
        assertNull(state.animation.timeline?.foregroundLayer)
        edit { command(Command.Undo) }
        assertNull(state.animation.timeline)
        assertEquals(0, pixel(1, 1))
        assertEquals(source, session.source)
    }

    @Test
    fun cameraEditsEnableTheViewfinderAndOnlyAffectAnimationPlayback() {
        event { session.create(140, 72, transparent = true, animation = true) }
        waitForIo()
        val track = assertNotNull(state.animation.timeline).tracks
        val positions = listOf(CameraKey(0), CameraKey(5, tx = 10f, rotDeg = -15f))
        event { state.animation.cameraEnabled = false }
        timelineEdit(TimelineEdit.Camera(positions))
        assertTrue(state.animation.cameraEnabled)
        assertEquals(positions, state.animation.timeline?.camera)
        event { state.animation.cameraEnabled = false }
        timelineEdit(TimelineEdit.Camera(positions.take(1)))
        assertFalse(state.animation.cameraEnabled)
        var captured: Boolean? = null
        event { session.previewTimeline { captured = it.preview.cameraEnabled } }
        waitForIo()
        assertEquals(false, captured)
        edit { command(Command.Undo) }
        assertEquals(positions, state.animation.timeline?.camera)
        assertEquals(track, state.animation.timeline?.tracks)
        timelineEdit(TimelineEdit.Camera(emptyList()))
        assertEquals(emptyList(), state.animation.timeline?.camera)
        assertFalse(state.animation.cameraEnabled)
    }

    @Test
    fun timelineClipboardFollowsTheActiveDocumentAndBatchesUndoAsOneEdit() {
        event { session.create(140, 72, transparent = true, animation = true) }
        waitForIo()
        fun timeline() = assertNotNull(state.animation.timeline)
        fun apply(action: TimelineBatch, vararg times: Int, value: Int = 0) {
            val layer = assertNotNull(state.document.current).id
            timelineEdit(TimelineEdit.Batch(layer, action, times.toList(), value))
        }
        edit {
            state.color = Color.Red
            down(31f, 31f, 1f, StudioTool.Brush)
            up()
        }
        val ink = pixel(31, 31)
        assertNotEquals(0, ink)
        val saved = File(directory, "clipboard.revp")
        event { session.save(saved) }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.animation.hasClipboard)
        apply(TimelineBatch.Copy, 0)
        assertTrue(state.animation.hasClipboard)
        assertFalse(state.document.modified)
        edit { command(Command.AddLayer) }
        edit { layer(LayerEdit.Show(0, false)) }
        assertEquals(0, pixel(31, 31))
        apply(TimelineBatch.Paste, 4)
        assertEquals(2, timeline().tracks.size)
        edit { editTimeline(TimelineEdit.Seek(4)) }
        assertEquals(ink, pixel(31, 31))
        apply(TimelineBatch.Duplicate, 0, 4)
        val duplicated = timeline().tracks.last().frames
        assertEquals(4, duplicated.size)
        edit { command(Command.Undo) }
        assertEquals(listOf(0, 4), timeline().tracks.last().frames.map { it.time })
        edit { command(Command.Redo) }
        assertEquals(duplicated, timeline().tracks.last().frames)
        assertTrue(state.animation.hasClipboard)
        event { session.open(saved) }
        waitForIo()
        assertNull(session.error)
        assertEquals(1, timeline().tracks.size)
        assertFalse(state.animation.hasClipboard)
        assertEquals(ink, pixel(31, 31))
    }

    @Test
    fun timelineDrawingCommandsApplyToTheSelectedTrackAndUndoEachStep() {
        event { session.create(144, 98, transparent = true, animation = true) }
        waitForIo()
        val id = assertNotNull(state.document.current).id
        fun draw(x: Float, color: Color) = edit {
            state.color = color
            down(x, 49f, 1f, StudioTool.Brush)
            up()
        }
        fun timeline() = assertNotNull(state.animation.timeline)
        fun times() = timeline().tracks.single().frames.map { it.time }
        draw(43f, Color.Red)
        edit { editTimeline(TimelineEdit.Seek(4)) }
        draw(86f, Color.Blue)
        assertEquals(listOf(0, 4), times())
        timelineEdit(TimelineEdit.PropagateColor(id, 0, 4))
        assertEquals(Res.string.timeline_propagate_none, state.actions.message)
        timelineEdit(TimelineEdit.Inbetween(id, 0, 4))
        assertEquals(Res.string.timeline_inbetween_done, state.actions.message)
        assertEquals(2, timeline().current)
        assertEquals(listOf(0, 2, 4), times())
        edit { command(Command.Undo) }
        assertEquals(listOf(0, 4), times())
        edit { command(Command.Redo) }
        assertEquals(listOf(0, 2, 4), times())
        val source = timeline()
        timelineEdit(TimelineEdit.FramesToLayers(id, listOf(0, 4), "Selected", "Frame %1\$s"))
        assertEquals(Res.string.timeline_to_layers_done, state.actions.message)
        assertEquals(4, state.document.layers.size)
        val labels = state.document.layers.map { it.name }
        assertTrue(listOf("Selected", "Frame 00", "Frame 04").all { it in labels }, labels.toString())
        assertEquals(id, state.document.layers.first().id)
        assertEquals(source, timeline())
        edit { command(Command.Undo) }
        assertEquals(id, state.document.layers.single().id)
        assertEquals(source, timeline())
        edit { command(Command.Redo) }
        assertEquals(labels, state.document.layers.map { it.name })
    }

    @Test
    fun newAnimationStartsOnOneCleanKeyAndNeverUsesPaperAsItsTrack() {
        for (transparent in listOf(false, true)) {
            event { session.create(60, 36, transparent = transparent, animation = true) }
            waitForIo()
            assertNull(session.error)
            val track = assertNotNull(state.animation.timeline).tracks.single()
            assertEquals(0, track.frames.single().time)
            assertEquals(state.document.active, track.layer)
            assertFalse(state.document.layers[track.layer].isBackground)
            assertFalse(state.document.modified)
            assertFalse(state.document.canUndo)
            assertEquals(if (transparent) 0 else -1, pixel(5, 5))
            edit {
                down(5f, 5f, 1f, StudioTool.Brush)
                up()
            }
            assertTrue(state.document.canUndo)
            edit { command(Command.Undo) }
            assertFalse(state.document.canUndo)
            assertFalse(state.document.modified)
            assertEquals(0, assertNotNull(state.animation.timeline).current)
        }
    }

    @Test
    fun animationEditingKeepsExposureHistoryAndRestoresTheCompleteProject() {
        val project = File(directory, "animation.revp")
        val layer = assertNotNull(state.document.current).id
        fun change(change: TimelineEdit) = timelineEdit(change)
        fun go(time: Int) {
            edit { editTimeline(TimelineEdit.Seek(time)) }
            assertEquals(time, state.animation.timeline?.current)
        }
        fun brush(color: Color) {
            edit {
                state.color = color
                down(42f, 28f, 1f, StudioTool.Brush)
                up()
            }
        }
        brush(Color.Red)
        val original = pixel(42, 28)
        assertNotEquals(0, original)
        change(TimelineEdit.Key(layer, TimelineAction.Enable, 0))
        change(TimelineEdit.Key(layer, TimelineAction.Blank, 3))
        assertEquals(3, state.animation.timeline?.current)
        assertEquals(0, pixel(42, 28))
        brush(Color.Blue)
        val blue = pixel(42, 28)
        assertNotEquals(original, blue)
        assertNotEquals(0, blue)
        change(TimelineEdit.Key(layer, TimelineAction.Tag, 3, 2))
        change(TimelineEdit.Key(layer, TimelineAction.Hold, 3, 4))
        assertEquals(6, state.animation.timeline?.last)
        assertEquals(listOf("revp"), state.pickerExtensions(Command.SaveAs))
        assertFalse(state.available(Command.SaveTemplate))
        assertFalse("kra" in state.pickerExtensions(Command.Export))
        assertFalse("psd" in state.pickerExtensions(Command.Export))
        event { session.save(project) }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.modified)
        go(2)
        assertEquals(original, pixel(42, 28))
        edit { command(Command.NextFrame) }
        assertEquals(3, state.animation.timeline?.current)
        assertEquals(blue, pixel(42, 28))
        assertFalse(state.document.modified)
        go(5)
        event { assertNotNull(state.animation.onManualKeyframes).invoke(true) }
        waitForIo()
        assertTrue(state.animation.manualKeyframes)
        brush(Color.Green)
        val green = pixel(42, 28)
        assertNotEquals(blue, green)
        go(3)
        assertEquals(green, pixel(42, 28))
        edit { command(Command.Undo) }
        assertEquals(blue, pixel(42, 28))
        assertFalse(state.document.modified)
        edit { command(Command.Redo) }
        assertEquals(green, pixel(42, 28))
        event { controller.save() }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.modified)
        event { session.create(16, 16) }
        waitForIo()
        assertNull(state.animation.timeline)
        event { session.open(project) }
        waitForIo()
        assertNull(session.error)
        assertEquals(project, session.target)
        val loaded = assertNotNull(state.animation.timeline)
        assertEquals(2, loaded.tracks.single().frames.last().tag)
        assertEquals(6, loaded.last)
        assertEquals(green, pixel(42, 28))
        go(0)
        assertEquals(original, pixel(42, 28))
        assertFalse(state.document.modified)
    }

    @Test
    fun androidCopyOpensIntoTheEditorAndPlaysWithoutChangingThePlayhead() {
        val android = File(directory, "android.revp")
        val saved = File(directory, "desktop.revp")
        val frames = File(directory, "sequence.zip")
        writeAndroidTimeline(android)
        val bytes = android.readBytes()
        event { controller.open(android) }
        waitForIo()
        val preview = assertIs<Modal.Timeline>(controller.modal)
        assertTrue(preview.source.canEditCopy)
        event { controller.editTimelineCopy(preview) }
        waitForIo()
        assertNull(session.error)
        assertNull(session.target)
        assertEquals(android, session.source)
        val timeline = assertNotNull(state.animation.timeline)
        assertEquals(3, timeline.current)
        assertEquals(3, timeline.tracks.size)
        assertEquals(listOf("revp"), state.pickerExtensions(Command.Recovery, "revp"))
        event { controller.execute(Command.Animation) }
        waitForIo()
        val playback = assertIs<Modal.Playback>(controller.modal)
        assertFalse(playback.autoPlay)
        assertEquals(6, playback.source.preview.frames.size)
        event {
            controller.modal = null
            session.writeProjectTimeline(playback.source, FileVersion.observe(frames), AnimationPlaybackMode.ONCE, 24)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(timeline, state.animation.timeline)
        java.util.zip.ZipFile(frames).use { assertEquals(6, it.size()) }
        event { session.save(saved) }
        waitForIo()
        assertNull(session.error)
        assertEquals(saved, session.target)
        val animation = ArtworkAnimation(6, 60)
        assertEquals(animation, session.savedArtwork?.animation)
        assertEquals(animation, readGalleryEntry(saved)?.animation)
        for (file in listOf(android, saved)) {
            val preview = runBlocking { controller.preview(RecentArtwork(file.path, file.name, "")) }
            assertEquals(animation, preview?.animation)
        }
        assertContentEquals(bytes, android.readBytes())
    }

    @Test
    fun textInputCommitsOnSaveAndResumesOnItsOwnLayer() {
        val file = File(directory, "text.ora")
        val draft = state.typography
        event {
            state.tool = StudioTool.Text
            session.down(100f, 110f, 1f, StudioTool.Text)
            session.move(250f, 130f, 1f)
            session.up()
            assertFalse(draft.active)
            session.down(100f, 110f, 1f, StudioTool.Text)
            session.up()
            assertTrue(draft.active)
            draft.change(draft.config.copy(text = "First"))
            session.settled { session.save(file) {} }
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(file.isFile)
        assertFalse(draft.active)
        val original = state.document.current!!.node.textItems.single()
        assertEquals("First", original.text)
        assertFalse(state.document.modified)
        event {
            state.tool = StudioTool.Brush
            assertEquals(StudioTool.Text, state.tool)
            session.down(130f, 130f, 1f, StudioTool.Text)
            session.up()
            assertEquals(original.id, draft.config.id)
            draft.change(draft.config.copy(text = "Discard"))
            controller.execute(Command.Undo)
            assertFalse(draft.active)
        }
        assertEquals(original, state.document.current!!.node.textItems.single())
        event {
            session.down(150f, 320f, 1f, StudioTool.Text)
            session.up()
            draft.change(draft.config.copy(text = "Second", isVertical = true))
            session.layer(LayerEdit.Select(0))
        }
        waitForIo()
        // Selection is queued after the exclusive text commit without holding the busy flag.
        edit {}
        assertEquals(2, state.document.layers.size)
        assertEquals(0, state.document.active)
        assertEquals(listOf("First", "Second"), state.document.layers[1].node.textItems.map { it.text })
        assertFalse(draft.active)
        edit { layer(LayerEdit.Select(1)) }
        edit { command(Command.Rasterize) }
        assertFalse(state.document.current!!.node.hasText)
        edit { command(Command.Undo) }
        assertTrue(state.document.current!!.node.hasText)
    }

    @Test
    fun editingSiblingsDoesNotRestoreThePreviousLayerSnapshot() {
        val text = state.typography
        fun tap(x: Float, y: Float) {
            session.down(x, y, 1f, StudioTool.Text)
            session.up()
        }
        event {
            state.tool = StudioTool.Text
            tap(60f, 70f)
            text.change(text.config.copy(text = "A"))
            text.finish(true)
        }
        waitForIo()
        event {
            tap(60f, 300f)
            text.change(text.config.copy(text = "B"))
            text.finish(true)
        }
        waitForIo()
        event {
            tap(90f, 95f)
            assertEquals("A", text.config.text)
            text.change(text.config.copy(text = "New A"))
            tap(90f, 325f)
        }
        waitForIo()
        event {
            assertEquals("B", text.config.text)
            text.change(text.config.copy(text = "New B"))
            text.finish(true)
        }
        waitForIo()
        fun items() = state.document.current!!.node.textItems
        assertEquals(listOf("New A", "New B"), items().map { it.text })
        event {
            state.brushOpacity = .3f
            text.editItem(1, items().first().id)
            text.finish(true)
        }
        waitForIo()
        edit { command(Command.Undo) }
        assertEquals(listOf("New A", "B"), items().map { it.text })
        event { text.removeItem(1, items().first().id) }
        waitForIo()
        assertEquals("B", items().single().text)
        event { text.removeItem(1, items().single().id) }
        waitForIo()
        assertFalse(state.document.current!!.node.hasText)
        edit { command(Command.Undo) }
        assertEquals("B", items().single().text)
    }

    @Test
    fun insertingADraftRemapsBothEndsOfLayerOperations() {
        fun row(id: Long) = StudioLayer(id, "Same", true, false, 255)
        val before = state.document.copy(layers = listOf(row(1), row(2), row(3)))
        val after = before.copy(layers = listOf(row(1), row(4), row(2), row(3)))
        val batch = LayerEdit.Branches(0, listOf(0, 1), NodeAction.DeleteBranches)
        assertEquals(batch.copy(indices = listOf(0, 2)), batch.afterTextCommit(before, after))
        assertNull(batch.afterTextCommit(before, after.copy(layers = listOf(row(1), row(4)))))
        assertEquals(LayerEdit.Move(2, 3), LayerEdit.Move(1, 2).afterTextCommit(before, after))
        val bring = LayerEdit.Node(1, NodeAction.MoveAbove, 2)
        assertEquals(bring.copy(index = 2, value = 3), bring.afterTextCommit(before, after))
    }

    @AfterTest
    fun stop() {
        event {
            controller.dispose()
            session.close()
        }
        assertTrue(session.awaitClosed(20, TimeUnit.SECONDS))
        directory.deleteRecursively()
    }

    private fun waitForAlpha(alpha: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        var actual = -1
        while (System.nanoTime() < deadline) {
            event { actual = pixel(32, 36) ushr 24 }
            if (actual == alpha) return
            Thread.sleep(5)
        }
        assertEquals(alpha, actual)
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun opacityPreviewOnlyChangesPublishedPixelsAndEscDiscardsEveryQueuedFrame() {
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        val original = state.document
        val top = original.active
        val base = session.frame
        val drag = state.layerOpacity.begin(top, original.layers[top].id, inline = true)
        event {
            for (i in 1..7) drag.change(i * 20, i * 50L)
        }
        waitForAlpha(140)
        event {
            assertSame(original, state.document)
            assertFalse(state.busy)
            assertFalse(session.drawing)
            drag.change(80, 500L)
            drag.change(40, 600L)
            assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            assertSame(base, session.frame)
            drag.change(5, 700L)
            drag.finish { fail("Cancelled opacity committed") }
        }
        edit {}
        assertSame(original, state.document)
        assertSame(base, session.frame)
        assertEquals(255, pixel(32, 36) ushr 24)
        edit {
            down(900f, 200f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(255, pixel(32, 36) ushr 24)
        edit { command(Command.Undo) }
        edit { command(Command.Undo) }
        assertFalse(state.document.canUndo)
        assertEquals(0, pixel(32, 36))
    }

    private fun pendingOpacity(inline: Boolean = false) =
        state.layerOpacity.begin(state.document.active, state.document.current!!.id, inline).apply {
            change(90, 100L)
            change(53, 110L) // Last value is newer than the throttled preview.
        }

    @Test
    fun opacitySaveWhileDraggingPersistsTheLastByteAndCommitsOnce() {
        val file = File(directory, "opacity.ora")
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        event { session.save(file) }
        waitForIo()
        event {
            val drag = pendingOpacity(inline = true)
            controller.execute(Command.Save)
            drag.change(31)
            drag.finish { fail("Late release committed a second edit") }
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.modified)
        assertEquals(53, state.document.current!!.opacity)
        edit { command(Command.Undo) }
        assertEquals(255, pixel(32, 36) ushr 24)
        event { session.open(file) }
        waitForIo()
        assertNull(session.error)
        assertEquals(53, pixel(32, 36) ushr 24)
    }

    @Test
    fun opacityExportWhileDraggingUsesTheLastValueAndKeepsTheDocumentDirty() {
        val file = File(directory, "opacity.png")
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        event {
            pendingOpacity()
            session.save(file, export = true)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(53, ImageIO.read(file).getRGB(32, 36) ushr 24)
        assertTrue(state.document.modified)
        assertEquals(53, state.document.current!!.opacity)
    }

    @Test
    fun opacityCloseWhileDraggingPromptsBeforeLeavingACleanProject() {
        event { session.save(File(directory, "opacity.ora")) }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.modified)
        event {
            pendingOpacity(inline = true)
            controller.execute(Command.Close)
        }
        waitForIo()
        assertIs<Modal.Unsaved>(controller.modal)
        assertEquals(53, state.document.current!!.opacity)
        assertEquals(1L, closed.count)
    }

    @Test
    fun layerOpacityDragCommitsOnceAndUndoRestoresTheExactInitialByte() {
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        val index = state.document.active
        edit { layer(LayerEdit.Opacity(index, 127)) }
        val original = state.document
        val drag = state.layerOpacity.begin(index, original.layers[index].id)
        event { drag.change(210, 0L) }
        waitForAlpha(210)
        edit {
            drag.change(90, 100L)
            drag.change(53, 110L)
            drag.finish(::layer)
            // Until the worker publishes the commit, keep displaying the preview.
            assertEquals(210, pixel(32, 36) ushr 24)
        }
        assertEquals(53, pixel(32, 36) ushr 24)
        assertEquals(53, state.document.layers[index].opacity)
        edit { command(Command.Undo) }
        assertEquals(127, state.document.layers[index].opacity)
        assertEquals(127, pixel(32, 36) ushr 24)
        val cancelled = state.layerOpacity.begin(index, original.layers[index].id)
        edit {
            cancelled.change(70)
            command(Command.Redo)
            cancelled.finish { fail("Redo left a live drag") }
        }
        assertEquals(53, pixel(32, 36) ushr 24)
        assertFalse(state.document.canRedo)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun rotationKeysKeepDocumentPixelsAndResetOnlyTheViewAngle() {
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        val original = state.document
        val ink = pixel(32, 36)
        assertNotEquals(0, ink)
        event {
            fun press(key: Key, shift: Boolean = false) {
                assertTrue(controller.key(KeyEvent(key, KeyEventType.KeyDown, isShiftPressed = shift)))
                controller.key(KeyEvent(key, KeyEventType.KeyUp, isShiftPressed = shift))
            }
            state.shortcuts = StudioShortcuts.decode("rotate_canvas\tF6\nrotate_reset\tF7")
            val view = state.viewport
            view.resize(900, 600, original.width, original.height)
            view.zoom(true)
            view.pan(47f, -23f)
            controller.execute(Command.Mirror)
            controller.execute(Command.FlipVertical)
            press(Key.Six)
            val fine = view.view
            assertEquals(15f, fine.rotation)
            press(Key.R, shift = true)
            assertEquals(fine.copy(rotation = 285f), view.view)
            press(Key.F6)
            assertEquals(fine, view.view)
            controller.execute(Command.LockView)
            press(Key.Four)
            assertEquals(fine, view.view)
            press(Key.F6)
            assertEquals(fine.copy(rotation = 105f), view.view)
            press(Key.F7)
            assertEquals(fine.copy(rotation = 0f), view.view)
            assertTrue(view.locked && view.mirrored && view.flippedY)
        }
        waitForIo()
        assertEquals(original, state.document)
        assertEquals(ink, pixel(32, 36))
    }

    @Test
    fun viewFlipIsTransientAndCanvasFlipClearsOnlyTheAppliedAxisAfterPublication() {
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        val original = state.document
        val ink = pixel(32, 36)
        assertNotEquals(0, ink)
        val view = state.viewport
        event {
            view.resize(900, 600, original.width, original.height)
            view.pan(47f, -23f)
            controller.execute(Command.LockView)
            assertTrue(view.locked)
            assertFalse(state.available(Command.ZoomIn))
            assertFalse(state.available(Command.RotateRight))
            controller.execute(Command.Mirror)
            controller.execute(Command.FlipVertical)
        }
        assertTrue(view.mirrored && view.flippedY)
        assertEquals(original, state.document)
        assertEquals(ink, pixel(32, 36))
        val position = view.view
        event { controller.gearHost().flipCanvas(true) }
        waitForIo()
        assertNull(session.error)
        assertFalse(view.mirrored)
        assertTrue(view.flippedY)
        assertEquals(position, view.view)
        assertEquals(ink, pixel(original.width - 1 - 32, 36))
        assertEquals(0, pixel(32, 36))
        edit { command(Command.Undo) }
        assertEquals(ink, pixel(32, 36))
        assertFalse(view.mirrored)
        assertTrue(view.flippedY)
        event {
            assertTrue(view.locked)
            controller.gearHost().flipCanvas(false)
            assertTrue(state.busy)
            assertFalse(state.available(Command.Mirror))
            assertFalse(state.available(Command.FlipVertical))
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(view.locked)
        assertFalse(view.mirrored || view.flippedY)
        assertEquals(position, view.view)
        assertEquals(ink, pixel(32, original.height - 1 - 36))
        assertEquals(0, pixel(32, 36))
        edit { command(Command.Undo) }
        assertEquals(ink, pixel(32, 36))
        assertTrue(view.locked)
    }

    @Test
    fun releaseCachesKeepsPublishedTilesAndBothHistoryStacksAndRebuildsOnDemand() {
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        edit { command(Command.AddLayer) }
        edit { command(Command.Undo) }
        val original = state.document
        val ink = pixel(32, 36)
        val tile = session.frame.first().bitmap
        fun preview() = runBlocking { assertNotNull(state.presets.stroke("Basic_circle.kpp", null)) }
        val strip = if (state.kritaAvailable) preview().also { assertSame(it, preview()) } else null
        event { controller.openMemory() }
        waitForIo()
        val prompt = assertIs<Modal.Memory>(controller.modal)
        val results = mutableListOf<String>()
        event {
            controller.releaseCaches(Modal.Memory(prompt.history), results::add)
            assertFalse(state.busy)
            controller.releaseCaches(prompt, results::add)
            assertTrue(state.busy)
            controller.releaseCaches(prompt, results::add)
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(results.single().endsWith(" MiB"))
        assertSame(prompt, controller.modal)
        assertSame(original, state.document)
        assertSame(tile, session.frame.first().bitmap)
        assertEquals(ink, pixel(32, 36))
        if (strip != null) assertNotSame(strip, preview())
        event { controller.modal = null }
        edit { command(Command.Redo) }
        assertEquals(original.layers.size + 1, state.document.layers.size)
        edit { command(Command.Undo) }
        edit { command(Command.Undo) }
        assertEquals(0, pixel(32, 36))
        edit { command(Command.Redo) }
        assertEquals(ink, pixel(32, 36))
    }

    @Test
    fun clearHistoryRespectsModalAndStrokeTransactionsAndKeepsTheSaveBoundary() {
        fun inspect(): Modal.Memory {
            event { controller.gearHost().openMemory() }
            waitForIo()
            return assertIs<Modal.Memory>(controller.modal)
        }
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        edit { command(Command.AddLayer) }
        edit { command(Command.Undo) }
        val original = state.document
        val oldSession = state.history.session
        val ink = pixel(32, 36)
        assertTrue(original.modified && original.canUndo && original.canRedo)
        val prompt = inspect()
        assertEquals(1, prompt.history.undo)
        assertEquals(1, prompt.history.redo)
        event {
            controller.modal = Modal.Crop
            controller.clearUndoHistory(prompt)
            controller.modal = null
            session.down(70f, 36f, 1f, StudioTool.Brush)
            assertFalse(session.canClearHistory(prompt.history))
            session.cancel()
        }
        edit {}
        assertEquals(original, state.document)
        val fresh = inspect()
        event {
            controller.clearUndoHistory(prompt)
            assertFalse(state.busy)
            controller.clearUndoHistory(fresh)
        }
        waitForIo()
        assertNull(session.error)
        assertNotSame(oldSession, state.history.session)
        val after = assertIs<Modal.Memory>(controller.modal)
        assertEquals(0, after.history.undo)
        assertEquals(0, after.history.redo)
        assertFalse(session.canClearHistory(after.history))
        assertEquals(original.copy(canUndo = false, canRedo = false), state.document)
        assertEquals(ink, pixel(32, 36))
        event { controller.modal = null }
        edit { command(Command.AddLayer) }
        edit { command(Command.Undo) }
        assertTrue(state.document.modified)
        assertFalse(state.document.canUndo)
        event { session.create(32, 32, transparent = true) }
        waitForIo()
        edit { command(Command.AddLayer) }
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        val redoOnly = inspect()
        event { controller.clearUndoHistory(redoOnly) }
        waitForIo()
        assertFalse(state.document.modified)
        assertFalse(state.document.canRedo)
    }

    @Test
    fun staleHistoryConfirmationCannotClearANewerEditEvenAtTheSameStackDepth() {
        event { session.create(16, 16, transparent = true) }
        waitForIo()
        event { session.updateUndoLimit(10) }
        repeat(10) { step -> edit { layer(LayerEdit.Rename(0, "Step $step")) } }
        event { controller.openMemory() }
        waitForIo()
        val prompt = assertIs<Modal.Memory>(controller.modal)
        assertEquals(10, prompt.history.undo)
        event {
            // A command already queued by the host replaces the oldest step before the clear reaches JNI.
            session.layer(LayerEdit.Rename(0, "Keep this edit"))
            controller.clearUndoHistory(prompt)
        }
        waitForIo()
        assertNotNull(session.error)
        assertNull(controller.modal)
        assertTrue(state.document.canUndo)
        assertEquals("Keep this edit", state.document.current?.name)
        event { session.error = null }
        edit { command(Command.Undo) }
        assertEquals("Step 9", state.document.current?.name)
    }

    @Test
    fun droppedInkUsesTheFillOptionsAsOneUndoStepAndKeepsTheSelectedTool() {
        edit {
            state.tool = StudioTool.Eraser
            state.color = Color.Red
            state.sampling.fill = state.sampling.fill.copy(opacity = .5)
            dropColor(34, 72)
        }
        val ink = pixel(34, 72)
        assertEquals(0xff0000, ink and 0xffffff)
        assertTrue((ink ushr 24) in 127..128)
        assertEquals(ink, pixel(1, 1))
        assertEquals(StudioTool.Eraser, state.tool)
        assertFalse(session.drawing)
        edit { command(Command.Undo) }
        assertEquals(0, pixel(34, 72))
        assertFalse(state.document.canUndo)
        edit { command(Command.Redo) }
        assertEquals(ink, pixel(34, 72))
    }

    @Test
    fun droppedPatternIsCapturedOnReleaseAndStaysInsideTheSelection() {
        prepareSelectionErase()
        val tile = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(0, 0, Color.Blue.toArgb())
            setRGB(1, 0, Color.Green.toArgb())
        }.toComposeImageBitmap()
        val before = undoCount()
        edit {
            state.sampling.pattern = tile
            dropColor(10, 10)
            state.sampling.pattern = null
        }
        assertEquals(before + 1, undoCount())
        assertEquals(Color.Blue.toArgb(), pixel(10, 10))
        assertEquals(Color.Green.toArgb(), pixel(11, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
    }

    @Test
    fun queuedSelectionAndMaskChangesCannotRetargetTheDroppedInk() {
        prepareSelectionErase()
        edit {
            state.color = Color.Black
            command(Command.Deselect)
            dropColor(10, 10)
        }
        assertNull(state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit {
            layer(LayerEdit.Node(0, NodeAction.AddMask))
            dropColor(10, 10)
        }
        assertTrue(state.document.current!!.node.maskSelected)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        edit { dropColor(10, 10) }
        assertEquals(0, pixel(10, 10))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
    }

    @Test
    fun lockedLayerRefusesDropsWithoutChangingHistory() {
        edit { layer(LayerEdit.Lock(0, true)) }
        val before = undoCount()
        edit {
            state.color = Color.Blue
            dropColor(4, 4)
        }
        assertEquals(before, undoCount())
        assertEquals(0, pixel(4, 4))
    }

    @Test
    fun dropOutsideTheDocumentOrDuringAPenStrokeDoesNotWriteOrReleaseThePen() {
        edit {
            state.color = Color.Red
            dropColor(-1, 1)
            dropColor(0, state.document.height)
            dropColor(state.document.width, 0)
            down(34f, 72f, 1f, StudioTool.Brush)
            dropColor(1, 1)
            assertTrue(drawing)
            cancel()
        }
        assertEquals(0, pixel(1, 1))
        assertFalse(state.document.canUndo)
    }

    @Test
    fun layerFlashUsesOnlyTheConfirmedLayerAndNeverChangesTheProjection() {
        edit {
            state.color = Color.Red
            down(1f, 1f, 1f, StudioTool.Fill)
            up()
        }
        edit { command(Command.AddLayer) }
        edit { layer(LayerEdit.Select(0)) }
        assertNull(state.layerFlash.image)
        edit {
            state.layerFlash.enabled = true
            layer(LayerEdit.Select(1))
        }
        assertNull(state.layerFlash.image) // Empty layer
        edit {
            state.color = Color.Blue
            down(1f, 1f, 1f, StudioTool.Fill)
            up()
        }
        edit {
            layer(LayerEdit.Select(0))
            layer(LayerEdit.Select(1))
            layer(LayerEdit.Select(0))
        }
        assertEquals(0, state.document.active)
        val red = assertNotNull(state.layerFlash.image)
        // The 1050 x 580 document fits into a 512 x 283 rect without the thumbnail's centered padding.
        assertEquals(512, red.width)
        assertEquals(283, red.height)
        assertEquals(Color.Red, red.toPixelMap()[0, 0])
        assertEquals(Color.Red, red.toPixelMap()[511, 282])
        assertEquals(Color.Blue.toArgb(), pixel(1, 1))
        edit { layer(LayerEdit.Select(0)) }
        assertNull(state.layerFlash.image)
        edit { layer(LayerEdit.Select(1)) }
        assertEquals(Color.Blue, assertNotNull(state.layerFlash.image).toPixelMap()[0, 0])
        assertEquals(Color.Red, red.toPixelMap()[0, 0])
        edit {
            down(1f, 1f, 1f, StudioTool.Picker)
            cancel()
        }
        assertNull(state.layerFlash.image)
        edit {
            layer(LayerEdit.Show(0, false))
            layer(LayerEdit.Select(0))
        }
        assertNull(state.layerFlash.image)
        edit {
            layer(LayerEdit.Show(0, true))
            layer(LayerEdit.Select(1))
        }
        assertNotNull(state.layerFlash.image)
        event {
            session.layer(LayerEdit.Select(0))
            session.create(48, 48, transparent = true)
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(state.layerFlash.enabled)
        assertNull(state.layerFlash.image)
    }

    private fun heldLine() {
        event {
            state.diameter = 10f
            state.quickShapeOptions = QuickShapeOptions(delayMs = 150)
            state.viewport.resize(1050, 580, 1050, 580)
            session.down(100f, 120f, 1f, StudioTool.Brush)
            for (x in 120..480 step 20) session.move(x.toFloat(), 120f, 1f)
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            var ready = false
            event { ready = state.quickShape.active }
            if (ready) return
            Thread.sleep(10)
        }
        fail("Held brush did not create an editable line")
    }

    @Test
    fun heldLineEditsRemainOneBrushOperationAndUndoRestoresTheBlankDocument() {
        heldLine()
        event {
            assertEquals(ShapeStage.Holding, state.quickShape.stage)
            session.move(500f, 120f, 1f)
            session.up()
            assertEquals(ShapeStage.Ready, state.quickShape.stage)
            state.quickShape.edit()
            session.down(500f, 120f, 1f, StudioTool.Brush)
            session.move(500f, 320f, 1f)
            session.up()
            assertTrue(session.drawing)
            assertFalse(state.document.canUndo)
        }
        edit { state.quickShape.accept() }
        assertFalse(session.drawing)
        assertFalse(state.quickShape.active)
        assertEquals(state.ink, pixel(300, 220))
        assertEquals(0, pixel(300, 120))
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        assertFalse(state.document.canUndo)
        assertEquals(0, pixel(300, 220))
        edit { command(Command.Redo) }
        assertEquals(state.ink, pixel(300, 220))
    }

    @Test
    fun blankTapCommitsTheFinalShapeEvenBeforeTheFirstAnimationFrame() {
        heldLine()
        event {
            session.up()
            state.quickShape.edit()
            session.down(100f, 120f, 1f, StudioTool.Brush)
            session.up()
            assertTrue(state.quickShape.active)
        }
        edit {
            down(800f, 420f, 1f, StudioTool.Brush)
            up()
        }
        assertFalse(state.quickShape.active)
        assertEquals(state.ink, pixel(300, 120))
        assertEquals(0, pixel(800, 420))
        edit { command(Command.Undo) }
        assertFalse(state.document.canUndo)
        assertFalse(state.document.modified)
    }

    @Test
    fun cancellingHeldShapeKeepsTheFreehandPixelsAndCannotLeakAcrossStrokes() {
        heldLine()
        event {
            session.move(480f, 420f, 1f)
            session.up()
        }
        edit { cancel() }
        assertEquals(state.ink, pixel(290, 120))
        assertEquals(0, pixel(290, 270))
        assertFalse(state.quickShape.active)
        edit {
            down(340f, 480f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(state.ink, pixel(340, 480))
        edit { command(Command.Undo) }
        assertEquals(state.ink, pixel(290, 120))
        edit { command(Command.Undo) }
        assertFalse(state.document.canUndo)
    }

    @Test
    fun tappingAfterRecognitionAcceptsWithoutADotAndDraggingStartsANewStroke() {
        heldLine()
        edit {
            up()
            down(540f, 220f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(0, pixel(540, 220))
        assertEquals(state.ink, pixel(200, 120))
        edit { command(Command.Undo) }
        heldLine()
        edit {
            up()
            down(540f, 220f, 1f, StudioTool.Brush)
            move(640f, 220f, 1f)
            up()
        }
        assertEquals(state.ink, pixel(540, 220))
        assertEquals(state.ink, pixel(600, 220))
        edit { command(Command.Undo) }
        assertEquals(0, pixel(540, 220))
        assertEquals(state.ink, pixel(200, 120))
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun undoWhileEditingKeepsTheOriginalAndSwitchingToolsClosesTheDraft() {
        heldLine()
        edit {
            move(480f, 320f, 1f)
            up()
            state.quickShape.edit()
            assertTrue(state.available(Command.Undo))
            assertTrue(controller.key(KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true)))
            controller.key(KeyEvent(Key.Z, KeyEventType.KeyUp))
        }
        assertEquals(state.ink, pixel(300, 120))
        assertFalse(state.quickShape.active)
        edit { command(Command.Undo) }
        heldLine()
        edit {
            up()
            state.tool = StudioTool.Eraser
            assertFalse(state.quickShape.active)
        }
        assertEquals(state.ink, pixel(300, 120))
        assertFalse(session.drawing)
    }

    @Test
    fun cancellingBeforeTheDeadlineInvalidatesThePendingFit() {
        edit {
            state.quickShapeOptions = QuickShapeOptions(delayMs = 150)
            down(100f, 120f, 1f, StudioTool.Brush)
            for (x in 120..480 step 20) move(x.toFloat(), 120f, 1f)
            cancel()
            down(120f, 310f, 1f, StudioTool.Brush)
        }
        Thread.sleep(250)
        event { assertFalse(state.quickShape.active) }
        assertEquals(0, pixel(200, 120))
        assertEquals(state.ink, pixel(120, 310))
    }

    @Test
    fun measuringDoesNotPaintAndCannotLeakIntoTheNextDocument() {
        val before = state.document
        event {
            state.tool = StudioTool.Measure
            state.viewport.resize(800, 540, 1050, 580)
            session.down(200f, 180f, 1f, state.tool)
            assertTrue(session.drawing)
            session.move(500f, 580f, 1f)
            session.up()
            assertFalse(session.drawing)
            assertEquals(Offset(200f, 180f), state.measure.start)
            assertEquals(Offset(500f, 580f), state.measure.end)
            session.down(202f, 181f, 1f, state.tool)
            session.move(350f, 300f, 1f)
            session.cancel()
            assertEquals(Offset(200f, 180f), state.measure.start)
        }
        waitForIo()
        assertSame(before, state.document)
        assertNull(session.error)
        assertEquals(0, pixel(200, 180))
        event {
            preferences.save(state)
            val restored = StudioState()
            preferences.restore(restored)
            assertEquals(StudioTool.Measure, restored.tool)
            assertEquals(Offset.Unspecified, restored.measure.start)
            session.create(1050, 580, transparent = true)
        }
        waitForIo()
        assertEquals(Offset.Unspecified, state.measure.start)
        assertEquals(Offset.Unspecified, state.measure.end)
    }

    @Test
    fun enclosureCapturesInkAndOptionsAndNeverReplacesTheSelection() {
        event { session.create(64, 64, transparent = true) }
        waitForIo()
        fun DesktopSession.draw(cancelled: Boolean) {
            state.tool = StudioTool.EncloseFill
            state.sampling.enclose = EncloseFillOptions(includeContour = true)
            state.color = Color.Red
            state.opacity = 1f
            down(5f, 5f, 1f, state.tool)
            move(45f, 5f, 1f)
            state.color = Color.Blue
            state.sampling.enclose = EncloseFillOptions(erase = true)
            move(45f, 45f, 1f)
            move(5f, 45f, 1f)
            assertTrue(drawing)
            assertNull(state.selectionPreview)
            assertContentEquals(intArrayOf(5, 5, 45, 5, 45, 45, 5, 45), enclosePreview?.pack())
            if (cancelled) cancel() else up()
            assertNull(enclosePreview)
            assertFalse(drawing)
            assertNull(state.selectionPreview)
        }
        edit { draw(true) }
        assertFalse(state.document.canUndo)
        edit { draw(false) }
        assertNull(state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(0, pixel(55, 55))
        edit { command(Command.Undo) }
        assertEquals(0, pixel(10, 10))
        edit { command(Command.Redo) }
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun enclosureEscAndShortGesturesLeaveTheOriginalClipAndHistoryIntact() {
        event { session.create(64, 64, transparent = true) }
        waitForIo()
        edit {
            down(10f, 10f, 1f, StudioTool.SelectEllipse)
            move(40f, 40f, 1f)
            up()
        }
        val selected = state.document
        assertEquals(SelectionShape.Ellipse, selected.selection?.shape)
        fun DesktopSession.trace() {
            down(4f, 4f, 1f, state.tool)
            move(50f, 4f, 1f)
            move(50f, 50f, 1f)
            move(4f, 50f, 1f)
            assertNotNull(enclosePreview)
            assertNull(state.selectionPreview)
            assertEquals(selected, state.document)
        }
        edit {
            state.tool = StudioTool.EncloseFill
            state.sampling.enclose = EncloseFillOptions(includeContour = true)
            state.color = Color.Red
            down(4f, 4f, 1f, state.tool)
            move(12f, 4f, 1f)
            up()
            assertNull(enclosePreview)
            trace()
            assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            assertNull(enclosePreview)
            move(25f, 25f, 1f)
            up()
        }
        assertEquals(selected, state.document)
        assertEquals(0, pixel(25, 25))
        edit {
            trace()
            up()
        }
        assertEquals(selected.selection, state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(25, 25))
        assertEquals(0, pixel(11, 11))
        edit { command(Command.Undo) }
        assertEquals(selected.selection, state.document.selection)
        assertEquals(0, pixel(25, 25))
        assertTrue(state.document.canUndo)
        edit { command(Command.Undo) }
        assertNull(state.document.selection)
        assertEquals(0, pixel(25, 25))
        assertFalse(state.document.canUndo)
        assertTrue(state.document.canRedo)
    }

    @Test
    fun enclosurePreferencesRecoverTheirOwnSamplingSourceAfterReferenceRemoval() {
        val options = EncloseFillOptions(
            45, LayerSampling.CURRENT, -4, 8, 20,
            com.reverie.paint.model.EncloseFillRegionMode.SPECIFIC_COLOR, Color.Blue.toArgb(), true, true,
        )
        event {
            state.sampling.enclose = options
            state.sampling.syncReference(10)
            assertEquals(LayerSampling.REFERENCE, state.sampling.enclose.sampleLayers)
            preferences.save(state)
            val restored = StudioState()
            DesktopPreferences(directory).restore(restored)
            assertEquals(options, restored.sampling.enclose)
            state.sampling.syncReference(null)
            assertEquals(options, state.sampling.enclose)
            assertEquals(LayerSampling.ALL, state.sampling.fill.sampleLayers)
        }
    }

    @Test
    fun foregroundIsPickedFromHiddenReferenceAndCancellationDoesNotChangeTools() {
        event { session.create(32, 20, transparent = true) }
        waitForIo()
        edit {
            state.color = Color.Red
            down(1f, 1f, 1f, StudioTool.Fill)
            up()
            layer(LayerEdit.Reference(0, true))
        }
        val reference = state.document.referenceLayer!!.id
        assertEquals(LayerSampling.REFERENCE, state.sampling.fill.sampleLayers)
        assertEquals(LayerSampling.ALL, state.sampling.picker)
        assertEquals(LayerSampling.ALL, state.selectionOptions.sampleLayers)
        edit {
            layer(LayerEdit.Show(0, false))
            command(Command.AddLayer)
        }
        edit {
            state.color = Color.Blue
            down(4f, 3f, 1f, StudioTool.Fill)
            up()
        }
        assertEquals(Color.Blue.toArgb(), pixel(4, 3))
        edit {
            state.tool = StudioTool.Eraser
            state.tool = StudioTool.Picker
            state.sampling.picker = LayerSampling.REFERENCE
            state.sampling.after = PickerAfterAction.PREVIOUS
            down(4f, 3f, 1f, StudioTool.Picker)
            move(14f, 5f, 1f)
            cancel()
        }
        assertEquals(Color.Blue, state.color)
        assertEquals(StudioTool.Picker, state.tool)
        edit {
            down(4f, -5f, 1f, StudioTool.Picker)
            move(14f, 5f, 1f)
            up()
        }
        assertEquals(Color.Red, state.color)
        assertEquals(StudioTool.Eraser, state.tool)
        edit { layer(LayerEdit.Remove(0)) }
        assertNull(state.document.referenceLayer)
        assertEquals(LayerSampling.ALL, state.sampling.fill.sampleLayers)
        assertEquals(LayerSampling.ALL, state.sampling.picker)
        edit { command(Command.Undo) }
        assertEquals(reference, state.document.referenceLayer?.id)
        assertEquals(LayerSampling.REFERENCE, state.sampling.fill.sampleLayers)
        assertEquals(LayerSampling.ALL, state.sampling.picker)
    }

    @Test
    fun cancelAndReleaseOfAVisibleFillPreviewPreserveTheExpectedHistory() {
        event { session.create(40, 30, transparent = true) }
        waitForIo()
        val before = state.document
        event {
            state.color = Color.Red
            state.tool = StudioTool.Fill
            session.down(2f, 2f, 1f, StudioTool.Fill)
            // StudioCanvas now sends the first move when the drag reaches 12 dp.
            session.move(14f, 2f, 1f)
        }
        val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        var presented = false
        while (!presented && System.nanoTime() < limit) {
            event { presented = pixel(2, 2) == Color.Red.toArgb() }
            Thread.sleep(5)
        }
        assertTrue(presented)
        assertEquals(before, state.document)
        edit { cancel() }
        assertEquals(0, pixel(2, 2))
        assertEquals(before, state.document)
        edit {
            down(2f, 2f, 1f, StudioTool.Fill)
            repeat(60) {
                state.sampling.fill = state.sampling.fill.copy(tolerance = 1 + it)
                move(2f, 2f, 1f)
            }
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Undo) }
        assertFalse(state.document.canUndo)
        assertEquals(0, pixel(2, 2))
        edit { command(Command.Redo) }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    @Test
    fun externalFilesSkipTheGalleryWaveButACardMenuStillUsesItWithoutBounds() {
        val file = directory.resolve("external.png")
        ImageIO.write(BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB), "png", file)
        event { session.returnHome() }
        waitForIo()
        event {
            session.open(file)
            assertEquals(PendingCanvas(CanvasEntrance.DirectOpen), session.pendingCanvas)
        }
        waitForIo()
        assertEquals(CanvasEntrance.DirectOpen, session.canvasEntrance)
        assertNull(session.canvasCard)
        assertEquals(file, session.source)
        event { controller.execute(Command.Home) }
        waitForIo()
        event { controller.open(file, card = null) }
        waitForIo()
        assertEquals(CanvasEntrance.Document, session.canvasEntrance)
        assertEquals(CanvasCard(file.path, Rect.Zero), session.canvasCard)
        event { controller.open(file) }
        waitForIo()
        assertEquals(CanvasEntrance.DirectOpen, session.canvasEntrance)
        assertNull(session.canvasCard)
    }

    @Test
    fun galleryReleaseFollowsOnlyItsOwnPendingAndSuccessfulOpen() {
        val rect = Rect(18f, 34f, 240f, 288f)
        val focus = Offset(193.5f, 72.25f)
        val file = directory.resolve("focus.png")
        ImageIO.write(BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB), "png", file)
        event { session.returnHome() }
        waitForIo()
        event {
            session.open(file, gallery = CanvasCard(file.path, rect, focus))
            assertEquals(PendingCanvas(CanvasEntrance.Document, rect, focus), session.pendingCanvas)
        }
        waitForIo()
        assertNull(session.pendingCanvas)
        assertEquals(CanvasCard(file.absolutePath, rect, focus), session.canvasCard)
        event { controller.execute(Command.Home) }
        waitForIo()
        assertNull(session.canvasCard)
        event { controller.open(file, rect, focus) }
        waitForIo()
        assertEquals(CanvasCard(file.absolutePath, rect, focus), session.canvasCard)
        event { controller.execute(Command.Home) }
        waitForIo()
        event { controller.open(file, rect) }
        waitForIo()
        assertEquals(CanvasCard(file.absolutePath, rect), session.canvasCard)
    }

    @Test
    fun galleryReturnMetadataFollowsSuccessfulProjectSavesButNeverExportsOrOtherDocuments() {
        val a = directory.resolve("A.ora")
        val b = directory.resolve("B.ora")
        val rect = Rect(18f, 34f, 240f, 288f)
        event { session.save(b) }
        waitForIo()
        assertNull(session.error)
        val created = assertNotNull(session.savedArtwork)
        assertEquals(b.absolutePath, created.key)
        assertEquals(b.length(), created.fileSize)
        assertEquals(b.lastModified(), created.modified)
        assertNull(session.canvasCard)
        event { session.save(a) }
        waitForIo()
        assertEquals(a.absolutePath, session.savedArtwork?.key)
        event { session.open(a, gallery = CanvasCard(a.path, rect)) }
        waitForIo()
        assertNull(session.savedArtwork)
        event { session.save(b) }
        waitForIo()
        assertNull(session.error)
        assertEquals(CanvasCard(a.absolutePath, rect), session.canvasCard)
        val saved = assertNotNull(session.savedArtwork)
        assertEquals(CanvasCard(b.absolutePath, rect), galleryReturnCard(session.canvasCard, saved.key))
        event { session.save(directory.resolve("Export.png"), export = true) }
        waitForIo()
        assertNull(session.error)
        assertEquals(saved, session.savedArtwork)
        event { session.save(directory.resolve("Invalid.xyz")) }
        waitForIo()
        assertNotNull(session.error)
        assertEquals(saved, session.savedArtwork)
        event {
            session.error = null
            session.returnHome()
        }
        waitForIo()
        assertNull(session.savedArtwork)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun creatingOverADocumentRevealsOnlySuccessfulReplacementsEvenAtTheSameSize() {
        val original = session.canvasIdentity
        // Keep the offscreen scene on the same event queue as keyboard and document callbacks.
        // A frame sampled by a different thread can race the pending snapshot notification.
        fun <T> onEdt(block: () -> T): T {
            val task = FutureTask { block() }
            EventQueue.invokeAndWait(task)
            return task.get()
        }
        val scene = onEdt {
            ImageComposeScene(360, 400) {
                RevoTheme(RevoStyle()) {
                    DesktopCanvasStage(controller, background = { _, _, _ ->
                        val color = if (controller.modal == Modal.New || controller.painting) Color.Blue else Color.Green
                        Box(Modifier.fillMaxSize().background(color))
                    }) {
                        val color = if (session.canvasIdentity === original) Color.Yellow else Color.Red
                        Box(Modifier.fillMaxSize().background(color))
                    }
                }
            }
        }
        var time = 0L
        fun frame(): Pair<Color, Color> = onEdt {
            Snapshot.sendApplyNotifications()
            time += 16_000_000L
            scene.render(time).use {
                val pixels = it.toComposeImageBitmap().toPixelMap()
                pixels[180, 340] to pixels[180, 200]
            }
        }
        val old = Color.Yellow to Color.Yellow
        val form = Color.Blue to Color.Blue
        fun openForm() {
            event { controller.execute(Command.New) }
            waitForIo()
            assertEquals(Modal.New, controller.modal)
            repeat(3) { assertEquals(form, frame()) }
        }
        try {
            repeat(3) { assertEquals(old, frame()) }
            openForm()
            event { session.create(0, 580, entrance = CanvasEntrance.CreationPage) }
            waitForIo()
            assertNotNull(session.error)
            assertSame(original, session.canvasIdentity)
            assertEquals(form, frame())
            event {
                session.error = null
                assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            }
            assertNull(controller.modal)
            repeat(3) { assertEquals(old, frame()) }
            openForm()
            event {
                session.create(1050, 580, transparent = true, entrance = CanvasEntrance.CreationPage) {
                    controller.modal = null
                }
            }
            waitForIo()
            assertNull(session.error)
            assertNotSame(original, session.canvasIdentity)
            assertEquals(form, frame())
            var lowerFirst = false
            for (index in 1..160) {
                val (bottom, center) = frame()
                if (bottom.red > bottom.blue && center.blue > center.red) lowerFirst = true
                if (bottom == Color.Red && center == Color.Red) break
                Thread.sleep(3)
            }
            assertTrue(lowerFirst, "Expected a wave from the creation button")
            repeat(30) { frame() }
            assertEquals(Color.Red to Color.Red, frame())
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun onlySuccessfulCardOpensSupplyAnAnchorForTheReturnTrip() {
        val rect = Rect(18f, 34f, 240f, 288f)
        val file = directory.resolve("work.png")
        ImageIO.write(BufferedImage(96, 64, BufferedImage.TYPE_INT_ARGB), "png", file)
        event { session.returnHome() }
        waitForIo()
        event { controller.open(directory.resolve("unavailable.ora"), rect) }
        waitForIo()
        assertNotNull(session.error)
        assertNull(session.canvasCard)
        assertFalse(controller.painting)
        event {
            session.error = null
            controller.open(file, rect)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(CanvasCard(file.absolutePath, rect), session.canvasCard)
        event { controller.execute(Command.Home) }
        waitForIo()
        assertFalse(controller.painting)
        assertNull(session.canvasCard)
        event {
            session.open(file, gallery = CanvasCard(file.path, rect))
            assertEquals(PendingCanvas(CanvasEntrance.Document, rect), session.pendingCanvas)
            assertNull(session.canvasCard)
            assertFalse(controller.painting)
        }
        waitForIo()
        event {
            assertNull(session.error)
            assertNull(session.pendingCanvas)
            assertEquals(CanvasCard(file.absolutePath, rect), session.canvasCard)
        }
        edit {
            down(16f, 20f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(CanvasCard(file.absolutePath, rect), session.canvasCard)
        assertTrue(state.document.canUndo)
        event {
            session.create(128, 64, entrance = CanvasEntrance.CreationPage)
            assertEquals(PendingCanvas(CanvasEntrance.CreationPage), session.pendingCanvas)
            assertEquals(CanvasCard(file.absolutePath, rect), session.canvasCard)
        }
        waitForIo()
        event {
            assertNull(session.error)
            assertNull(session.pendingCanvas)
            assertNull(session.canvasCard)
            assertEquals(CanvasEntrance.CreationPage, session.canvasEntrance)
            session.create(128, 64)
            assertTrue(state.busy)
            val quick = PendingCanvas(CanvasEntrance.QuickCreate)
            assertEquals(quick, session.pendingCanvas)
            session.open(file, gallery = CanvasCard(file.path, rect))
            assertEquals(quick, session.pendingCanvas)
        }
        waitForIo()
        event {
            assertNull(session.error)
            assertNull(session.pendingCanvas)
            assertEquals(CanvasEntrance.QuickCreate, session.canvasEntrance)
            session.open(file, gallery = CanvasCard(file.path, rect))
        }
        waitForIo()
        assertEquals(CanvasEntrance.Document, session.canvasEntrance)
        assertEquals(CanvasCard(file.absolutePath, rect), session.canvasCard)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun rejectedCanvasRequestsCannotReplaceThePendingEntranceAndFailuresClearIt() {
        val rect = Rect(18f, 34f, 240f, 288f)
        val missing = directory.resolve("missing.ora")
        event { session.returnHome() }
        waitForIo()
        event {
            controller.completeSetup(true, 1f, 1f, state.style, true)
            controller.tab = 1
            controller.galleryBack = { fail("Escape navigated away from the loading card") }
            session.open(missing, gallery = CanvasCard(missing.path, rect))
            assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            controller.galleryBack = null
            val expected = PendingCanvas(CanvasEntrance.Document, rect)
            assertEquals(expected, session.pendingCanvas)
            // No worker completion can be published until this event returns.
            session.open(missing, gallery = CanvasCard(missing.path, Rect(300f, 34f, 522f, 288f)))
            assertEquals(expected, session.pendingCanvas)
            session.create(128, 64)
            assertEquals(expected, session.pendingCanvas)
        }
        waitForIo()
        event {
            assertNotNull(session.error)
            assertNull(session.pendingCanvas)
            assertNull(session.canvasCard)
            assertFalse(controller.painting)
            session.error = null
            session.create(0, 64, entrance = CanvasEntrance.CreationPage)
            assertEquals(PendingCanvas(CanvasEntrance.CreationPage), session.pendingCanvas)
            session.open(missing, gallery = CanvasCard(missing.path, rect))
            assertEquals(PendingCanvas(CanvasEntrance.CreationPage), session.pendingCanvas)
        }
        waitForIo()
        event {
            assertNotNull(session.error)
            assertNull(session.pendingCanvas)
            assertNull(session.canvasCard)
            assertFalse(controller.painting)
        }
    }

    @Test
    fun returningToHomeChecksQueuedStrokesAndDoesNotCreateAnImplicitDocument() {
        event {
            controller.tab = 1
            session.down(34f, 72f, 1f, StudioTool.Brush)
            session.up()
            controller.execute(Command.Home)
        }
        waitForIo()
        val prompt = assertIs<Modal.Unsaved>(controller.modal)
        assertTrue(controller.painting)
        assertTrue(state.document.modified)
        event {
            controller.modal = null
            prompt.proceed()
        }
        waitForIo()
        assertFalse(controller.painting)
        assertEquals(1, controller.tab)
        assertTrue(state.document.layers.isEmpty())
        assertTrue(session.frame.isEmpty())
        assertFalse(exited)
        event { controller.execute(Command.New) }
        waitForIo()
        assertEquals(Modal.New, controller.modal)
        event { controller.modal = null }
        assertFalse(controller.painting)
        event { session.create(90, 60) }
        waitForIo()
        assertTrue(controller.painting)
        assertNull(session.error)
        assertEquals(90, state.document.width)
        assertFalse(state.document.modified)
    }

    @Test
    fun escapeDispatchesToAuthorDialogsBeforeLeavingCanvasSettings() {
        event {
            controller.completeSetup(true, 1f, 1f, state.style, true)
            controller.settingsOverCanvas = true
            checkSettingsBackNavigation(controller, state)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun galleryLaunchStillReturnsHomeUnlessHiddenAndEscapeTargetsOnlyTheVisiblePage() {
        event { controller.execute(Command.Home) }
        waitForIo()
        event {
            fun escape() = controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            controller.completeSetup(true, 1f, 1f, state.style, true)
            for (entry in 0..2) {
                state.homeEntry = entry
                val root = if (entry == 2) 1 else 0
                assertEquals(if (entry == 0) 0 else 1, controller.startTab)
                controller.tab = 2
                // During the tab animation the outgoing page can still have a back handler.
                controller.galleryBack = { fail("Hidden gallery received Escape") }
                controller.settingsBack = { controller.settingsBack = null }
                assertTrue(controller.settingsActive)
                assertFalse(escape())
                assertNotNull(controller.settingsBack).invoke()
                assertEquals(2, controller.homeTab)
                assertTrue(escape())
                assertEquals(root, controller.homeTab)
                assertFalse(controller.settingsActive)
                controller.tab = 1
                controller.galleryBack = { controller.galleryBack = null }
                assertTrue(escape())
                assertEquals(1, controller.homeTab)
                assertEquals(entry != 2, escape())
                assertEquals(root, controller.homeTab)
                controller.dashboardBack = { controller.dashboardBack = null }
                assertEquals(entry != 2, escape())
                controller.dashboardBack = null
                assertFalse(escape())
            }
        }
    }

    @Test
    fun guideWaitsForHomeAndAppliesTheSelectionOnlyOnce() {
        assertFalse(controller.setupRequired)
        event { controller.execute(Command.Home) }
        waitForIo()
        assertTrue(controller.setupRequired)
        event {
            state.appearance.homeShaderUserForced = true
            controller.completeSetup(false, 1.1f, 1.2f, state.style, false)
            controller.completeSetup(true, 1f, 1f, state.style, true)
        }
        assertFalse(controller.setupRequired)
        assertEquals(1, controller.tab)
        assertEquals(2, state.homeEntry)
        assertFalse(state.appearance.homeShaderEnabled)
        assertFalse(state.appearance.homeShaderUserForced)
        assertEquals(1.1f, state.appearance.uiScale)
        assertEquals(1.2f, state.appearance.fontScale)
    }

    @Test
    fun returningWithoutAPromptSavesBeforeLeavingAndKeepsTheDocumentOnFailure() {
        val file = File(directory, "prompt.ora")
        event { session.save(file) }
        waitForIo()
        assertNull(session.error)
        event {
            state.promptSaveOnExit = false
            session.command(Command.AddLayer)
            controller.execute(Command.Home)
        }
        waitForIo()
        assertNull(controller.modal)
        assertFalse(controller.painting)
        event { session.open(file) }
        waitForIo()
        assertEquals(2, state.document.layers.size)
        file.writeText("externally changed")
        edit { command(Command.AddLayer) }
        event { controller.execute(Command.Home) }
        waitForIo()
        assertNotNull(session.error)
        assertTrue(controller.painting)
        assertTrue(state.document.modified)
        assertEquals("externally changed", file.readText())
    }

    @Test
    fun creationStatisticsCountCompletedEditsAndExportsOnlyOnce() = runBlocking {
        edit { down(24f, 36f, 1f, StudioTool.Brush); cancel() }
        edit { down(24f, 36f, 1f, StudioTool.Brush); up() }
        edit { command(Command.Undo) }
        edit { command(Command.Redo) }
        val project = directory.resolve("stats.ora")
        event { session.save(project) }
        waitForIo()
        assertNull(session.error)
        event { session.open(project) }
        waitForIo()
        assertNull(session.error)
        event { session.save(directory.resolve("stats.png"), export = true) }
        waitForIo()
        assertNull(session.error)
        val snapshot = preferences.creationStats.snapshot()
        assertTrue(snapshot.saved)
        assertEquals(1, snapshot.summary.totalCanvases)
        assertEquals(1L, snapshot.summary.totalStrokes)
        assertEquals(1, snapshot.summary.totalExports)
    }

    @Test
    fun changingTheUndoLimitWorksOnTheCurrentAndTheNextDocument() {
        event { session.create(32, 32, transparent = true) }
        waitForIo()
        fun editLayers() = repeat(14) { edit { command(Command.AddLayer) } }
        fun undoToLimit() {
            repeat(10) { edit { command(Command.Undo) } }
            assertFalse(state.document.canUndo)
            assertTrue(state.document.canRedo)
            assertEquals(5, state.document.layers.size)
        }
        editLayers()
        val before = state.document
        edit {
            state.maxUndoSteps = 10
            updateUndoLimit(state.maxUndoSteps)
        }
        assertSame(before, state.document)
        undoToLimit()
        event { session.create(32, 32, transparent = true) }
        waitForIo()
        editLayers()
        undoToLimit()
    }

    @Test
    fun settingsOpenedFromACanvasKeepTheDocumentAndTheUndoHistory() {
        edit { command(Command.AddLayer) }
        val doc = state.document
        event { controller.execute(Command.Settings) }
        assertTrue(controller.settingsOverCanvas)
        event { controller.settingsOverCanvas = false }
        assertSame(doc, state.document)
        edit { command(Command.Undo) }
        assertEquals(1, state.document.layers.size)
    }

    @Test
    fun paintedFillKeepsItsTagAndPixelsAcrossUndoClipboardAndProjectReopen() {
        val blue = Color.Blue.toArgb()
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, blue, "Sky")) }
        val id = state.document.current!!.id
        assertTrue(state.document.editable)
        edit {
            state.color = Color.Red
            state.diameter = 48f
            down(100f, 200f, 1f, StudioTool.Brush)
            up()
        }
        val mark = pixel(100, 200)
        assertEquals(Color.Red.toArgb(), mark)
        assertEquals(id, state.document.current!!.id)
        assertEquals(LayerKind.PaintedFill, state.document.current!!.node.kind)
        edit { command(Command.Undo) }
        assertEquals(LayerKind.Fill, state.document.current!!.node.kind)
        assertEquals(blue, pixel(100, 200))
        edit { command(Command.Redo) }
        for (ext in listOf("ora", "revp")) {
            val file = File(directory, "painted.$ext")
            event { session.save(file) }
            waitForIo()
            assertNull(session.error)
            event { session.open(file) }
            waitForIo()
            assertNull(session.error)
            assertEquals(LayerKind.PaintedFill, state.document.current!!.node.kind)
            assertEquals(blue, state.document.current!!.node.argument)
            assertEquals(mark, pixel(100, 200))
            assertEquals(blue, pixel(500, 200))
            assertTrue(state.available(Command.Cut))
            event { controller.execute(Command.Cut) }
            waitForIo()
            assertNull(session.error)
            val clip = assertIs<BufferedImage>(clipboard.getData(DataFlavor.imageFlavor))
            assertEquals(mark, clip.getRGB(100, 200))
            assertEquals(0, pixel(100, 200))
            assertEquals(LayerKind.PaintedFill, state.document.current!!.node.kind)
            edit { command(Command.Undo) }
            assertEquals(mark, pixel(100, 200))
            assertFalse(state.document.modified)
        }
    }

    @Test
    fun queuedFillColorCannotOverwriteNewPixelsOnTheSameLayer() {
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, Color.Blue.toArgb(), "Sky")) }
        val index = state.document.active
        val id = state.document.current!!.id
        val history = undoCount()
        edit {
            layer(LayerEdit.Action(index, id, Command.Clear))
            layer(LayerEdit.Node(index, NodeAction.SetFill, Color.Red.toArgb()))
        }
        assertEquals(id, state.document.current!!.id)
        assertEquals(LayerKind.PaintedFill, state.document.current!!.node.kind)
        assertEquals(0, pixel(100, 200))
        assertEquals(history + 1, undoCount())
        edit { command(Command.Undo) }
        assertEquals(Color.Blue.toArgb(), pixel(100, 200))
    }

    @Test
    fun passThroughGroupReopensWithTheSameBackdropAndUndoRestoresTheSavedFrame() {
        edit {
            state.color = Color.Blue
            down(2f, 2f, 1f, StudioTool.Fill)
            up()
        }
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, Color.Red.toArgb(), "Ink")) }
        edit { layer(LayerEdit.Blend(1, LayerMode.Multiply)) }
        edit { layer(LayerEdit.Node(1, NodeAction.Group, name = "Mix")) }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { layer(LayerEdit.Node(2, NodeAction.SetPassThrough, 1)) }
        assertEquals(Color.Black.toArgb(), pixel(2, 2))
        comp(CompEdit.Capture("Pass", true))
        val file = directory.resolve("mix.revp")
        event { session.save(file) }
        waitForIo()
        assertNull(session.error)
        event { session.open(file) }
        waitForIo()
        assertNull(session.error)
        assertTrue(state.document.current!!.node.passThrough)
        assertFalse(state.document.modified)
        assertEquals(Color.Black.toArgb(), pixel(2, 2))
        edit { layer(LayerEdit.Node(2, NodeAction.SetPassThrough, 0)) }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertTrue(state.document.modified)
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        assertEquals(Color.Black.toArgb(), pixel(2, 2))
        edit { command(Command.Redo) }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        comp(CompEdit.Apply(state.layerComps.items.single()))
        assertFalse(state.document.current!!.node.passThrough)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    private fun comp(change: CompEdit) = edit {
        layer(LayerEdit.Composition(state.document.active, change))
    }

    @Test
    fun layerCompExportUsesFullCanvasWithRedosAndSavedDocumentUntouched() {
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, Color.Red.toArgb(), "Red")) }
        comp(CompEdit.Capture("Red", true))
        val index = state.document.active
        edit { layer(LayerEdit.Show(index, false)) }
        comp(CompEdit.Capture("Clear", false))
        val original = directory.resolve("states.revp")
        event { session.save(original) }
        waitForIo()
        edit { layer(LayerEdit.Rename(index, "Other")) }
        edit { command(Command.Undo) }
        val before = state.document
        assertTrue(before.canRedo)
        assertFalse(before.modified)
        val snapshots = state.layerComps.items
        val ready = CountDownLatch(1)
        var enlarged: ImageBitmap? = null
        event {
            checkNotNull(state.layerCompPreview)(snapshots.first(), 1024) {
                enlarged = it
                ready.countDown()
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        assertEquals(1024, assertNotNull(enlarged).width)
        assertEquals(Color.Red.toArgb(), enlarged!!.toPixelMap()[1010, 55].toArgb())
        for (batch in listOf(false, true)) {
            val file = directory.resolve(if (batch) "all.zip" else "selected.png")
            event {
                val request = checkNotNull(session.compExportRequest(snapshots.first().takeUnless { batch }))
                controller.exportCompsTo(request, FileVersion.observe(file))
                assertTrue(state.busy)
                assertEquals(1 to if (batch) 2 else 1, state.layerCompProgress)
            }
            waitForIo()
            assertNull(session.error)
            assertTrue(state.layerCompExported)
            assertNull(state.layerCompProgress)
            assertNull(state.cancelLayerCompExport)
            assertEquals(before, state.document)
            assertEquals(original, session.target)
            assertEquals(0, pixel(30, 45))
            val red = if (batch) {
                java.util.zip.ZipFile(file).use { zip ->
                    val blank = zip.getInputStream(zip.getEntry("002_Clear.png")).use { ImageIO.read(it) }
                    assertEquals(0, blank.getRGB(1049, 579))
                    zip.getInputStream(zip.getEntry("001_Red.png")).use { ImageIO.read(it) }
                }
            } else ImageIO.read(file)
            assertEquals(1050, red.width)
            assertEquals(580, red.height)
            assertEquals(Color.Red.toArgb(), red.getRGB(1049, 579))
        }
        edit { command(Command.Redo) }
        assertEquals("Other", state.document.current?.name)
    }

    @Test
    fun layerCompExportRejectsStaleReplacementsAndFileChangesAcrossTheOverwriteDialog() {
        comp(CompEdit.Capture("First", false))
        val comp = state.layerComps.items.single()
        val file = directory.resolve("approved.png").apply { writeText("original") }
        fun ask(): Modal.Replace {
            event {
                val request = checkNotNull(session.compExportRequest(comp))
                controller.exportCompsTo(request, FileVersion.observe(file))
            }
            return assertIs<Modal.Replace>(controller.modal).also { event { controller.modal = null } }
        }
        val conflict = ask()
        file.writeText("another writer")
        event { conflict.write() }
        waitForIo()
        assertNotNull(session.error)
        assertNull(state.layerCompProgress)
        assertNull(state.cancelLayerCompExport)
        assertFalse(state.layerCompExported)
        assertEquals("another writer", file.readText())
        event { session.error = null }
        val stale = ask()
        comp(CompEdit.Capture("Replacement", true, comp))
        event {
            stale.write()
            assertFalse(state.busy)
            assertNull(session.compExportRequest(comp))
        }
        assertEquals("another writer", file.readText())
        assertNull(session.error)
    }

    @Test
    fun layerCompExportCancellationRetainsAnExistingArchiveAndClearsProgress() {
        comp(CompEdit.Capture("Ink", false))
        comp(CompEdit.Capture("Test", true))
        val file = directory.resolve("untouched.zip").apply { writeText("keep") }
        val before = state.document
        event {
            val request = checkNotNull(session.compExportRequest(null))
            controller.exportCompsTo(request, FileVersion.observe(file))
            val replace = assertIs<Modal.Replace>(controller.modal)
            controller.modal = null
            replace.write()
            checkNotNull(state.cancelLayerCompExport).invoke()
        }
        waitForIo()
        assertNull(session.error)
        assertNull(state.layerCompProgress)
        assertNull(state.cancelLayerCompExport)
        assertFalse(state.layerCompExported)
        assertEquals("keep", file.readText())
        assertEquals(before, state.document)
    }

    @Test
    fun layerCompPreviewApplyUndoAndSaveUseStableLayerIdsAcrossBothFormats() {
        event { session.create(64, 42, transparent = true) }
        waitForIo()
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, Color.Red.toArgb(), "Color")) }
        val index = state.document.active
        edit { layer(LayerEdit.Opacity(index, 120)) }
        edit { layer(LayerEdit.Blend(index, LayerMode.Multiply)) }
        comp(CompEdit.Capture("Red", true))
        val red = state.layerComps.items.single()
        val original = pixel(10, 10)
        edit { layer(LayerEdit.Rename(index, "Renamed")) }
        edit { layer(LayerEdit.Blend(index, LayerMode.Normal)) }
        edit { layer(LayerEdit.Opacity(index, 255)) }
        edit { layer(LayerEdit.Show(index, false)) }
        comp(CompEdit.Capture("Hidden", false))
        val saved = state.layerComps
        for (ext in listOf("revp", "ora")) {
            val file = directory.resolve("states.$ext")
            event { session.save(file) }
            waitForIo()
            assertNull(session.error)
            event { session.open(file) }
            waitForIo()
            assertNull(session.error)
            assertEquals(file, session.target)
            assertEquals(saved, state.layerComps)
            val before = state.document
            assertFalse(before.modified)
            assertEquals(0, pixel(10, 10))
            val previewed = CountDownLatch(1)
            var image: ImageBitmap? = null
            event {
                checkNotNull(state.layerCompPreview)(red, 192) {
                    image = it
                    previewed.countDown()
                }
            }
            assertTrue(previewed.await(5, TimeUnit.SECONDS))
            assertEquals(original, assertNotNull(image).toPixelMap()[10, 10].toArgb())
            assertEquals(before, state.document)
            assertEquals(0, pixel(10, 10))
            comp(CompEdit.Apply(red))
            with(checkNotNull(state.document.current)) {
                assertEquals("Renamed", name)
                assertTrue(visible)
                assertEquals(120, opacity)
                assertEquals(LayerMode.Multiply, blend)
            }
            assertEquals(original, pixel(10, 10))
            assertTrue(state.document.modified)
            edit { command(Command.Undo) }
            assertFalse(state.document.modified)
            assertFalse(state.document.canUndo)
            assertEquals(0, pixel(10, 10))
            edit { command(Command.Redo) }
            comp(CompEdit.Apply(saved.items.last()))
            assertEquals(0, pixel(10, 10))
            assertEquals(120, state.document.current?.opacity)
            edit { command(Command.Undo) }
            edit { command(Command.Undo) }
        }
    }

    @Test
    fun layerCompEditsParticipateInAutosaveTemplatesAndDirtyChecksWithoutPixelHistory() {
        comp(CompEdit.Capture("A", false))
        assertTrue(state.document.modified)
        assertFalse(state.document.canUndo)
        val initial = state.layerComps.items.single()
        comp(CompEdit.Rename(initial, "  B  "))
        assertEquals("B", state.layerComps.items.single().name)
        comp(CompEdit.Capture("New", true, initial))
        val replacement = state.layerComps.items.single()
        assertNotEquals(initial.id, replacement.id)
        comp(CompEdit.Delete(initial))
        assertEquals(replacement, state.layerComps.items.single())
        comp(CompEdit.IncludeNew(true))
        val saved = state.layerComps
        edit { advanceAutoSave() }
        assertTrue(state.hasCheckpoint)
        val draft = recoveryRoot.walkTopDown().single { it.extension == "ora" }
        val copy = directory.resolve("snapshot.ora")
        draft.copyTo(copy)
        val store = preferences.templateStore
        event { session.saveTemplate(store, TemplateDetails("Comps", "A", "")) {} }
        waitForIo()
        assertNull(session.error)
        comp(CompEdit.Delete(replacement))
        assertTrue(state.layerComps.items.isEmpty())
        assertFalse(state.hasCheckpoint)
        event { session.open(copy) }
        waitForIo()
        assertNull(session.error)
        assertEquals(saved, state.layerComps)
        assertFalse(state.document.modified)
        event { session.create(12, 12) }
        waitForIo()
        assertTrue(state.layerComps.items.isEmpty())
        assertFalse(state.layerComps.includeNew)
        event { session.open(File(store.load().templates.single().filePath), asTemplate = true) }
        waitForIo()
        assertNull(session.error)
        assertEquals(saved, state.layerComps)
        assertTrue(state.document.modified)
        assertFalse(state.document.canUndo)
    }

    @Test
    fun layerCompMaskPropertiesSurviveBothFormatsAndOneUndoRestoresTheSavedFrame() {
        event { session.create(36, 24, transparent = true) }
        waitForIo()
        val red = Color.Red.toArgb()
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, red, "Sky")) }
        val index = state.document.active
        fun mask() = assertNotNull(state.document.current).node
        edit { layer(LayerEdit.Node(index, NodeAction.AddMask)) }
        // A black default outside the canvas is representable in both REVP and ORA.
        edit { layer(LayerEdit.Node(index, NodeAction.InvertMask)) }
        edit { layer(LayerEdit.Opacity(index, 89, mask = true)) }
        comp(CompEdit.Capture("Cut", true))
        val id = assertNotNull(mask().maskUuid)
        val cut = state.layerComps.items.single()
        assertEquals(89, cut.layers.getValue(id).style?.opacity)
        assertEquals(0, pixel(2, 2))
        edit { layer(LayerEdit.Opacity(index, 222, mask = true)) }
        edit { layer(LayerEdit.Node(index, NodeAction.EnableMask, 0)) }
        comp(CompEdit.Capture("Solid", false))
        val solid = state.layerComps.items.last()
        assertFalse(solid.layers.getValue(id).visible)
        assertNull(solid.layers.getValue(id).style)
        for (extension in listOf("revp", "ora")) {
            val file = directory.resolve("mask-states.$extension")
            event { session.save(file) }
            waitForIo()
            assertNull(session.error)
            event { session.open(file) }
            waitForIo()
            assertNull(session.error)
            assertEquals(file, session.target)
            assertEquals(id, mask().maskUuid)
            assertTrue(mask().maskSelected)
            assertFalse(state.document.modified)
            assertEquals(red, pixel(2, 2))
            comp(CompEdit.Apply(cut))
            assertTrue(mask().maskEnabled == true)
            assertEquals(89, mask().maskOpacity)
            assertEquals(0, pixel(2, 2))
            edit { command(Command.Undo) }
            assertFalse(state.document.modified)
            assertEquals(222, mask().maskOpacity)
            assertEquals(red, pixel(2, 2))
            edit { command(Command.Redo) }
            comp(CompEdit.Apply(solid))
            assertEquals(red, pixel(2, 2))
            assertEquals(89, mask().maskOpacity)
            edit { command(Command.Undo) }
            edit { command(Command.Undo) }
        }
    }

    @Test
    fun layerCompAutoAddTracksMaskCreationWithoutRecapturingTheHost() {
        comp(CompEdit.Capture("Before", true))
        val before = state.layerComps.items.single()
        edit { layer(LayerEdit.Opacity(0, 145)) }
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        fun mask() = assertNotNull(state.document.current).node
        val excluded = assertNotNull(mask().maskUuid)
        assertEquals(before, state.layerComps.items.single())
        comp(CompEdit.Apply(before))
        assertEquals(false, mask().maskEnabled)
        edit { layer(LayerEdit.Node(0, NodeAction.RemoveMask)) }
        edit { layer(LayerEdit.Opacity(0, 120)) }
        comp(CompEdit.IncludeNew(true))
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        val added = assertNotNull(mask().maskUuid)
        assertNotEquals(excluded, added)
        val expanded = state.layerComps.items.single()
        assertEquals(before.layers, expanded.layers - added)
        assertTrue(expanded.layers.getValue(added).visible)
        edit { command(Command.Undo) }
        edit { command(Command.Redo) }
        assertEquals(added, mask().maskUuid)
        assertEquals(expanded, state.layerComps.items.single())
        comp(CompEdit.Apply(before))
        assertEquals(true, mask().maskEnabled)
        assertEquals(255, state.document.current?.opacity)
    }

    @Test
    fun layerCompAutoAddOnlyCapturesNewLayersAndRestoresTheirIdsOnRedo() {
        comp(CompEdit.Capture("Visible", false))
        val base = state.layerComps.items.single()
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, -1, "Excluded")) }
        val excluded = state.document.active
        comp(CompEdit.IncludeNew(true))
        edit { layer(LayerEdit.Node(excluded, NodeAction.AddFill, Color.Blue.toArgb(), "Added")) }
        val included = state.document.active
        val expanded = state.layerComps.items.single()
        assertEquals(base.layers.size + 1, expanded.layers.size)
        edit { command(Command.Undo) }
        edit { command(Command.Redo) }
        assertEquals(expanded, state.layerComps.items.single())
        comp(CompEdit.Apply(base))
        assertFalse(state.document.layers[excluded].visible)
        assertTrue(state.document.layers[included].visible)
        assertEquals(Color.Blue.toArgb(), pixel(4, 4))
        edit { command(Command.Undo) }
        assertTrue(state.document.layers[excluded].visible)
    }

    @Test
    fun generatorColorEditsKeepTheSourceLiveAcrossUndoAndCanvasExpansion() {
        val file = directory.resolve("generator.revp")
        val blue = Color.Blue.toArgb()
        val red = Color.Red.toArgb()
        val json = """{"appName":"ReveriePaint","version":1,"width":8,"height":8,"selectedLayerIndex":1,
            "layers":[{"name":"Paper","background":true},{"name":"Ink","nodeType":2}]}"""
        val xml = """<layers>
            <paintlayer name="Paper" filename="layer_000.png" background="1" locked="1" alpha_locked="1"/>
            <generatorlayer name="Ink" filename="layer_001.png" color_argb="${blue.toUInt()}"/>
            </layers>"""
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, text) in listOf("meta.json" to json, "layers.xml" to xml)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
            listOf(-1, blue).forEachIndexed { index, color ->
                zip.putNextEntry(ZipEntry("layer_00$index.png"))
                val image = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
                image.setRGB(0, 0, 8, 8, IntArray(64) { color }, 0, 8)
                assertTrue(ImageIO.write(image, "png", zip))
                zip.closeEntry()
            }
        }
        event { session.open(file) }
        waitForIo()
        assertNull(session.error)
        val id = checkNotNull(state.document.current).id
        assertEquals(blue, state.document.current?.node?.generatorColor)
        val tile = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(0, 0, red)
            setRGB(1, 0, blue)
        }.toComposeImageBitmap()
        event { session.layer(LayerEdit.Pattern(1, id, tile)) }
        waitForIo()
        assertNull(session.error)
        assertNull(state.document.current?.node?.generatorColor)
        assertEquals(blue, pixel(1, 0))
        edit { layer(LayerEdit.Node(1, NodeAction.SetFill, red)) }
        assertEquals(red, state.document.current?.node?.generatorColor)
        assertEquals(red, pixel(1, 0))
        edit { command(Command.Undo) }
        assertEquals(blue, pixel(1, 0))
        edit { command(Command.Redo) }
        event { session.resize(Resize.Canvas(12, 12, 2, 2)) }
        waitForIo()
        assertNull(session.error)
        assertEquals(id, state.document.current?.id)
        assertEquals(red, pixel(11, 11))
        assertEquals(red, pixel(0, 0))
    }

    @Test
    fun patternLayerRejectsStaleIdsAndKeepsTheBucketAndOtherLayersUntouched() {
        val tile = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB).apply {
            setRGB(0, 0, Color.Red.toArgb())
            setRGB(1, 0, Color.Blue.toArgb())
        }.toComposeImageBitmap()
        val bucket = ImageBitmap(1, 1)
        edit {
            state.sampling.pattern = bucket
            layer(LayerEdit.Node(0, NodeAction.AddFill, -1, "Wash"))
        }
        val target = state.document.active
        val request = LayerEdit.Pattern(target, checkNotNull(state.document.current).id, tile)
        edit { layer(request.copy(layerId = -1)) }
        assertEquals(-1, pixel(100, 200))
        event { session.layer(request) }
        waitForIo()
        assertNull(session.error)
        assertEquals(Color.Red.toArgb(), pixel(100, 200))
        assertEquals(Color.Blue.toArgb(), pixel(101, 200))
        assertEquals(Color.Red.toArgb(), state.document.current!!.paintedFillColor)
        assertEquals(-1, state.document.current!!.node.argument)
        assertTrue(state.document.editable)
        assertTrue(state.sampling.pattern === bucket)
        edit { layer(LayerEdit.Node(target, NodeAction.SetFill, -1)) }
        edit { layer(LayerEdit.Select(0)) }
        edit { layer(request) }
        assertEquals(-1, pixel(100, 200))
        assertEquals(LayerKind.Fill, state.document.layers[target].node.kind)
        assertTrue(state.sampling.pattern === bucket)
    }

    @Test
    fun groupFillAndLiveCloneEditsRemainUndoableAndRespectTheSource() {
        edit { layer(LayerEdit.Node(0, NodeAction.Group, name = "Group")) }
        assertEquals(LayerKind.Group, state.document.current?.node?.kind)
        assertFalse(state.document.editable)
        assertFalse(state.available(Command.Animation))
        val ink = Color.Red.toArgb()
        edit { layer(LayerEdit.Node(1, NodeAction.AddFill, ink, "Fill")) }
        assertEquals(ink, pixel(100, 200))
        assertEquals(1, state.document.current?.node?.depth)
        edit { layer(LayerEdit.Node(1, NodeAction.SetFill, Color.Blue.toArgb())) }
        assertEquals(Color.Blue.toArgb(), pixel(100, 200))
        edit { layer(LayerEdit.Node(1, NodeAction.Rasterize)) }
        assertTrue(state.document.editable)
        edit { layer(LayerEdit.Node(1, NodeAction.Clone, name = "Clone")) }
        assertEquals(1, state.document.current?.node?.argument)
        edit { layer(LayerEdit.Node(2, NodeAction.MoveOut)) }
        assertEquals(0, state.document.current?.node?.depth)
        edit { layer(LayerEdit.Show(2, false)) }
        assertEquals(Color.Blue.toArgb(), pixel(100, 200))
        edit { layer(LayerEdit.Select(1)) }
        assertFalse(state.document.editable)
        edit { layer(LayerEdit.Show(2, true)) }
        edit { command(Command.Clear) }
        assertEquals(0, pixel(100, 200))
        edit { command(Command.Undo) }
        assertEquals(Color.Blue.toArgb(), pixel(100, 200))
        edit { command(Command.Redo) }
        assertEquals(0, pixel(100, 200))
    }

    @Test
    fun templateCopiesPreservePixelsAndDpiWithAnIndependentSaveTargetAndHistory() {
        val store = preferences.templateStore
        event { session.create(120, 80, transparent = true, dpi = 600) }
        waitForIo()
        edit { down(33f, 31f, 1f, StudioTool.Brush); up() }
        val color = pixel(33, 31)
        val original = directory.resolve("original.revp")
        event { session.save(original) }
        waitForIo()
        assertNull(session.error)
        val before = state.document
        event {
            session.saveTemplate(store, TemplateDetails("Draft", "A", "Notes")) {}
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(Res.string.template_save_success, state.actions.message)
        assertEquals(before, state.document)
        assertEquals(original, session.target)
        val template = store.load().templates.single()
        assertEquals("Notes", template.description)
        val source = File(template.filePath)
        val bytes = source.readBytes()
        event {
            session.open(source, asTemplate = true)
            assertEquals(PendingCanvas(CanvasEntrance.Import), session.pendingCanvas)
        }
        waitForIo()
        assertEquals(CanvasEntrance.Import, session.canvasEntrance)
        assertNull(session.pendingCanvas)
        assertNull(session.error)
        assertNull(session.target)
        assertNull(session.source)
        assertFalse(session.recovered)
        assertTrue(state.document.modified)
        assertFalse(state.document.canUndo)
        assertEquals(color, pixel(33, 31))
        event { controller.execute(Command.Properties) }
        waitForIo()
        val metadata = assertIs<Modal.Properties>(controller.modal).metadata
        assertEquals(600, metadata.dpi)
        assertEquals(0, metadata.strokeCount)
        event {
            controller.modal = null
            session.save(source)
        }
        waitForIo()
        assertNotNull(session.error)
        assertContentEquals(bytes, source.readBytes())
        val own = directory.resolve("own.ora")
        event {
            session.error = null
            session.save(own)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(own, session.target)
        assertFalse(state.document.modified)
        assertContentEquals(bytes, source.readBytes())
    }

    @Test
    fun savingAStructuredTemplatePreservesTheLayerTreeAndItsGeneratedContents() {
        val store = preferences.templateStore
        edit { layer(LayerEdit.Node(0, NodeAction.Group, name = "Section")) }
        edit { layer(LayerEdit.Node(1, NodeAction.AddFill, Color.Blue.toArgb(), "Sky")) }
        val before = state.document.layers.map { it.name to it.node }
        event { session.saveTemplate(store, TemplateDetails("Comic", "Cover", "")) {} }
        waitForIo()
        assertNull(session.error)
        assertTrue(state.document.modified)
        val file = File(store.load().templates.single().filePath)
        assertEquals("ora", file.extension)
        event { session.create(64, 64) }
        waitForIo()
        event { session.open(file, asTemplate = true) }
        waitForIo()
        assertNull(session.error)
        assertEquals(before, state.document.layers.map { it.name to it.node })
        assertEquals(Color.Blue.toArgb(), pixel(100, 200))
        assertNull(session.target)
    }

    @Test
    fun brokenTemplatesLeaveTheCurrentDrawingAndUndoStackAlone() {
        edit { down(33f, 31f, 1f, StudioTool.Brush); up() }
        val before = state.document
        val color = pixel(33, 31)
        val broken = directory.resolve("broken.ora").apply { writeText("invalid") }
        var opened = false
        event { session.open(broken, asTemplate = true) { opened = true } }
        waitForIo()
        assertNotNull(session.error)
        assertFalse(opened)
        assertEquals(before, state.document)
        assertEquals(color, pixel(33, 31))
        event { session.error = null }
        edit { command(Command.Undo) }
        assertEquals(0, pixel(33, 31))
    }

    @Test
    fun pigmentChangesAffectTheNextStrokeWithoutChangingExistingPixelsOrTakingAnUndoSlot() {
        assertFalse(state.pigmentMixing)
        edit { state.updatePigmentMixing(true) }
        assertTrue(state.pigmentMixing)
        assertTrue(state.document.modified)
        assertFalse(state.document.canUndo)
        edit { state.updatePigmentMixing(false) }
        assertFalse(state.document.modified)
        edit {
            state.diameter = 18f
            state.color = Color.Yellow
            state.opacity = 1f
            down(36.5f, 48.5f, 1f, StudioTool.Brush)
            // The document cannot change mixing partway through an active stroke.
            state.updatePigmentMixing(true)
            up()
        }
        assertFalse(state.pigmentMixing)
        val yellow = pixel(36, 48)
        val file = directory.resolve("mix.ora")
        event { session.save(file) }
        waitForIo()
        fun DesktopSession.overlap() {
            state.color = Color.Blue
            state.opacity = .5f
            down(36.5f, 48.5f, 1f, StudioTool.Brush)
            up()
        }
        edit { overlap() }
        val regular = pixel(36, 48)
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        edit { state.updatePigmentMixing(true) }
        assertTrue(state.document.modified)
        assertTrue(state.document.canRedo)
        assertEquals(yellow, pixel(36, 48))
        edit { command(Command.Redo) }
        assertEquals(regular, pixel(36, 48))
        assertTrue(state.pigmentMixing)
        edit { command(Command.Undo) }
        assertTrue(state.document.modified)
        edit { state.updatePigmentMixing(false) }
        assertFalse(state.document.modified)
        edit {
            state.updatePigmentMixing(true)
            overlap()
        }
        val mixed = pixel(36, 48)
        assertNotEquals(regular, mixed)
        assertTrue((mixed ushr 8 and 255) > (mixed ushr 16 and 255))
    }

    @Test
    fun pigmentOnlyEditsSaveBothValuesAndRestoreWithoutLeakingAcrossDocuments() {
        for (extension in listOf("revp", "ora")) {
            val file = directory.resolve("mixing.$extension")
            for (enabled in listOf(true, false)) {
                edit { state.updatePigmentMixing(enabled) }
                assertTrue(state.document.modified)
                event { session.save(file) }
                waitForIo()
                assertNull(session.error)
                assertFalse(state.document.modified)
                event { session.create(12, 12, pigmentMixing = !enabled) }
                waitForIo()
                assertEquals(!enabled, state.pigmentMixing)
                event { session.open(file) }
                waitForIo()
                assertNull(session.error)
                assertEquals(enabled, state.pigmentMixing)
                assertFalse(state.document.modified)
            }
        }
        event {
            state.updatePigmentMixing(true)
            controller.execute(Command.Home)
        }
        waitForIo()
        val prompt = assertIs<Modal.Unsaved>(controller.modal)
        event {
            controller.modal = null
            prompt.proceed()
        }
        waitForIo()
        assertFalse(state.pigmentMixing)
        assertTrue(state.document.layers.isEmpty())
    }

    @Test
    fun metadataFollowsTheDocumentAcrossSaveAsAndAnOpenFailure() {
        fun properties(): com.reverie.paint.document.RasterMetadata {
            event { controller.execute(Command.Properties) }
            waitForIo()
            val result = assertIs<Modal.Properties>(controller.modal).metadata
            event { controller.modal = null }
            return result
        }
        event { session.create(100, 60, dpi = 600, pigmentMixing = true) }
        waitForIo()
        val initial = properties()
        assertEquals(600, initial.dpi)
        assertNotNull(initial.createdTime)
        edit { down(10f, 10f, 1f, StudioTool.Brush); cancel() }
        assertEquals(0, properties().strokeCount)
        edit { down(10f, 10f, 1f, StudioTool.Brush); up() }
        edit { command(Command.Undo) }
        edit { command(Command.Redo) }
        assertEquals(1, properties().strokeCount)

        for (extension in listOf("revp", "ora", "revp")) {
            val file = directory.resolve("分辨率.$extension")
            event { session.save(file) }
            waitForIo()
            assertNull(session.error)
            event { session.create(5, 7, dpi = 96) }
            waitForIo()
            assertEquals(96, properties().dpi)
            assertNull(properties().pigmentMixing)
            event { session.open(file) }
            waitForIo()
            assertNull(session.error)
            assertEquals(file, session.target)
            val restored = properties()
            assertEquals(initial.createdTime, restored.createdTime)
            assertEquals(true, restored.pigmentMixing)
            assertEquals(600, restored.dpi)
            assertEquals(1, restored.strokeCount)
        }
        event { session.open(directory.resolve("missing.revp")) }
        waitForIo()
        assertNotNull(session.error)
        event { session.error = null }
        assertEquals(600, properties().dpi)
        for (extension in listOf("png", "jpg", "psd")) {
            val file = directory.resolve("export.$extension")
            event { session.save(file, export = true) }
            waitForIo()
            assertNull(session.error)
            event { session.open(file) }
            waitForIo()
            assertNull(session.error)
            assertEquals(600, properties().dpi)
            assertEquals(0, properties().strokeCount)
        }
    }

    @Test
    fun psdExportIsACopyAndTheSourceAndExtraFilesAreProtected() {
        edit { command(Command.AddLayer) }
        edit { layer(LayerEdit.Rename(1, "导出🌙")) }
        edit {
            state.color = Color(0xff995511)
            down(44f, 22f, 1f, StudioTool.Brush)
            up()
        }
        val expected = pixel(44, 22)
        val exported = directory.resolve("静态副本.psd")
        event { session.save(exported, export = true) }
        waitForIo()
        assertNull(session.error)
        assertTrue(state.document.modified)
        assertNull(session.source)
        assertNull(session.target)
        val bytes = exported.readBytes()
        assertTrue(bytes.size > 26)
        event { session.save(exported, export = true) }
        waitForIo()
        assertNotNull(session.error)
        assertContentEquals(bytes, exported.readBytes())
        event {
            session.error = null
            session.open(exported)
        }
        waitForIo()
        assertNull(session.error)
        assertNull(session.target)
        assertEquals(exported, session.source)
        assertEquals(expected, pixel(44, 22))
        assertEquals("导出🌙", state.document.current?.name)
        event { session.save(exported, export = true) }
        waitForIo()
        assertNotNull(session.error)
        assertContentEquals(bytes, exported.readBytes())
    }

    private fun openTransform(targets: List<Int>, command: Command = Command.Transform): Modal.Transform {
        assertTrue(state.available(command))
        event { controller.execute(command) }
        waitForIo()
        assertNull(session.error)
        val editor = assertIs<Modal.Transform>(controller.modal)
        assertEquals(targets, state.transformTargets())
        assertEquals(targets, editor.targets)
        assertEquals(state.document, editor.preview.original)
        return editor
    }

    private fun confirmTransform(editor: Modal.Transform, plan: StudioTransform) {
        event { editor.editor.apply(plan) }
        waitForIo()
        assertNull(controller.modal)
        assertNull(session.error)
    }

    private fun undoCount(): Int {
        var count: Int? = null
        event { session.inspectHistory { count = it.undo } }
        waitForIo()
        return assertNotNull(count)
    }

    private fun switchToolAndWait(tool: StudioTool) {
        event { state.tool = tool }
        waitForIo()
        assertNull(session.error)
    }

    @Test
    fun transformPreviewAndDragUseTheSameDocumentCoordinatesAndOnlyCommitOnce() {
        event { session.create(32, 18, transparent = true) }
        waitForIo()
        edit {
            state.diameter = 4f
            state.color = Color(0xffff5500)
            down(8f, 6f, 1f, StudioTool.Brush)
            up()
        }
        val color = pixel(7, 5)
        assertEquals(0xffff5500.toInt(), color)
        edit {
            state.tool = StudioTool.Select
            down(4f, 2f, 1f, StudioTool.Select)
            move(14f, 10f, 1f)
            up()
        }
        val area = assertNotNull(state.document.selection)
        val before = undoCount()
        val editor = openTransform(listOf(0))
        val preview = editor.preview
        val plan = StudioTransform(tx = 10f, ty = 3f)
        event { preview.request(plan) }
        waitForEditPreview(preview)
        val expected = assertNotNull(preview.image).toPixelMap()
        assertEquals(0, expected[7, 5].toArgb())
        assertEquals(color, expected[17, 8].toArgb())
        assertEquals(color, pixel(7, 5))
        assertEquals(area, state.document.selection)
        confirmTransform(editor, plan)
        assertEquals(0, pixel(7, 5))
        assertEquals(color, pixel(17, 8))
        assertEquals(StudioTool.Brush, state.tool)
        assertNull(state.document.selection)
        assertTrue(state.savedSelections.items.isEmpty())
        assertEquals(before + 1, undoCount())
        edit { command(Command.Undo) }
        assertEquals(color, pixel(7, 5))
        assertEquals(0, pixel(17, 8))
        assertEquals(area, state.document.selection)
        edit { command(Command.Redo) }
        assertEquals(0, pixel(7, 5))
        assertEquals(color, pixel(17, 8))
        assertNull(state.document.selection)
        switchToolAndWait(StudioTool.SelectEllipse)
        assertEquals(area.copy(x = area.x + 10, y = area.y + 3), state.document.selection)
        assertTrue(state.savedSelections.items.isEmpty())
        assertEquals(before + 1, undoCount())
        edit { command(Command.Undo) }
        assertEquals(area, state.document.selection)
        edit { layer(LayerEdit.AlphaLock(0, true)) }
        assertFalse(state.available(Command.Transform))
        event { controller.execute(Command.Transform) }
        assertNull(controller.modal)
    }

    private fun confirmUnmovedSelection(): CanvasArea {
        event { session.create(32, 18, transparent = true) }
        waitForIo()
        edit {
            state.tool = StudioTool.SelectEllipse
            down(4f, 2f, 1f, state.tool)
            move(14f, 10f, 1f)
            up()
        }
        val area = assertNotNull(state.document.selection)
        val before = undoCount()
        confirmTransform(openTransform(listOf(0)), StudioTransform())
        assertEquals(StudioTool.Brush, state.tool)
        assertNull(state.document.selection)
        assertTrue(state.available(Command.Deselect))
        assertTrue(state.savedSelections.items.isEmpty())
        assertFalse(state.document.modified)
        assertEquals(before, undoCount())
        return area
    }

    @Test
    fun identityTransformRestoresSelectionOnlyOnceWithoutAddingHistory() {
        val area = confirmUnmovedSelection()
        val before = undoCount()
        switchToolAndWait(StudioTool.Brush)
        assertNull(state.document.selection)
        event {
            state.tool = StudioTool.SelectSimilar
            assertTrue(state.busy)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(area, state.document.selection)
        assertTrue(state.savedSelections.items.isEmpty())
        assertFalse(state.document.modified)
        assertEquals(before, undoCount())
        edit { command(Command.Deselect) }
        switchToolAndWait(StudioTool.Brush)
        switchToolAndWait(StudioTool.Select)
        assertNull(state.document.selection)
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun deselectShortcutDiscardsHiddenTransformSelectionWithoutEditingTheDocument() {
        confirmUnmovedSelection()
        val before = undoCount()
        assertFalse(state.available(Command.SaveSelection))
        assertFalse(state.available(Command.EraseSelection))
        event {
            assertTrue(controller.key(KeyEvent(Key.D, KeyEventType.KeyDown, isCtrlPressed = true)))
            controller.key(KeyEvent(Key.D, KeyEventType.KeyUp, isCtrlPressed = true))
            assertFalse(state.available(Command.Deselect))
            assertTrue(controller.key(KeyEvent(Key.M, KeyEventType.KeyDown)))
            controller.key(KeyEvent(Key.M, KeyEventType.KeyUp))
        }
        waitForIo()
        assertEquals(before, undoCount())
        assertEquals(StudioTool.Select, state.tool)
        assertNull(state.document.selection)
        assertFalse(state.available(Command.Deselect))
        assertFalse(state.document.modified)
        assertTrue(state.savedSelections.items.isEmpty())
        assertNull(session.error)
    }

    @Test
    fun firstStrokeAfterTransformPaintsOutsideSelectionAndDiscardsIt() {
        confirmUnmovedSelection()
        edit {
            state.diameter = 4f
            state.color = Color.Red
            down(24f, 12f, 1f, state.tool)
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(23, 11))
        switchToolAndWait(StudioTool.Lasso)
        assertNull(state.document.selection)
        edit { command(Command.Undo) }
        assertEquals(0, pixel(23, 11))
        assertNull(state.document.selection)
    }

    @Test
    fun cancelledFirstStrokeAfterTransformStillDiscardsTheHiddenSelection() {
        confirmUnmovedSelection()
        val before = undoCount()
        edit {
            down(24f, 12f, 1f, state.tool)
            cancel()
        }
        switchToolAndWait(StudioTool.Lasso)
        assertNull(state.document.selection)
        assertEquals(0, pixel(23, 11))
        assertFalse(state.document.modified)
        assertEquals(before, undoCount())
    }

    @Test
    fun transformedSelectionExpiresOnAnotherToolOrDocument() {
        confirmUnmovedSelection()
        switchToolAndWait(StudioTool.Eraser)
        assertFalse(state.available(Command.Deselect))
        switchToolAndWait(StudioTool.Select)
        assertNull(state.document.selection)

        confirmUnmovedSelection()
        event { session.create(32, 18, transparent = true) }
        waitForIo()
        assertFalse(state.available(Command.Deselect))
        switchToolAndWait(StudioTool.Lasso)
        assertNull(state.document.selection)
    }

    @Test fun perspectivePreviewUsesAbsoluteCornersAndAppliesOnlyOnce() = advancedPreviewUsesAbsolutePoints(false)

    @Test fun meshPreviewUsesAbsolutePointsAndAppliesOnlyOnce() = advancedPreviewUsesAbsolutePoints(true)

    @Test fun referenceAndSkewReachTheSamePixelsInPreviewCommitAndHistory() {
        event { session.create(42, 26, transparent = true) }
        waitForIo()
        edit {
            state.diameter = 8f
            state.color = Color(0xff3488e4)
            down(9f, 9f, 1f, StudioTool.Brush)
            up()
        }
        edit {
            state.tool = StudioTool.Select
            down(3f, 3f, 1f, StudioTool.Select)
            move(15f, 15f, 1f)
            up()
        }
        fun pixels() = IntArray(42 * 26) { i -> pixel(i % 42, i / 42) }
        val original = pixels()
        val selection = assertNotNull(state.document.selection)
        val color = pixel(8, 8)
        assertEquals(0xff3488e4.toInt(), color)
        for (copy in listOf(false, true)) {
            event { state.tool = StudioTool.Select }
            val count = undoCount()
            val editor = openTransform(listOf(0), if (copy) Command.CopySelectionHere else Command.Transform)
            val shape = TransformShape(
                pivot = Offset(1f, -2f), shearX = .25f, shearY = -.125f,
                corners = if (copy) null else listOf(
                    Offset(-3f, -4f), Offset(4f, -5f), Offset(5f, 4f), Offset(-4f, 3f),
                ),
            )
            val plan = StudioTransform(tx = 20f, ty = 4f, rotation = 19f, scaleX = -1.25f, shape = shape)
            assertTrue(assertNotNull(plan.destination(editor.bounds)).valid)
            event { editor.editor.requestPreview(plan) }
            waitForEditPreview(editor.preview)
            val preview = assertNotNull(editor.preview.image).toPixelMap()
            val projected = IntArray(original.size) { i -> preview[i % 42, i / 42].toArgb() }
            assertEquals(if (copy) color else 0, projected[8 * 42 + 8])
            assertEquals(color, projected[13 * 42 + 29])
            assertContentEquals(original, pixels())
            confirmTransform(editor, plan)
            assertContentEquals(projected, pixels())
            assertEquals(count + 1, undoCount())
            assertNull(state.document.selection)
            edit { command(Command.Undo) }
            assertContentEquals(original, pixels())
            assertEquals(selection, state.document.selection)
            edit { command(Command.Redo) }
            assertContentEquals(projected, pixels())
            edit { command(Command.Undo) }
        }
    }

    private fun advancedPreviewUsesAbsolutePoints(mesh: Boolean) {
        event { session.create(36, 24, transparent = true) }
        waitForIo()
        edit {
            state.diameter = 6f
            state.color = Color(0xffff5500)
            down(8f, 6f, 1f, StudioTool.Brush)
            up()
        }
        val color = pixel(7, 5)
        assertEquals(0xffff5500.toInt(), color)
        val editor = openTransform(listOf(0))
        assertTrue(editor.editor.allowAdvanced)
        val plan = if (mesh) {
            val grid = StudioMesh.from(editor.editor.source)
            StudioTransform(
                nearest = true,
                mesh = StudioMesh(List(16) { i -> grid[i] + Offset(15f, 3f) }),
            )
        } else StudioTransform(
            nearest = true,
            quad = StudioQuad(Offset(18f, 4f), Offset(26f, 4f), Offset(30f, 16f), Offset(14f, 16f)),
        )
        event { editor.editor.requestPreview(plan) }
        waitForEditPreview(editor.preview)
        val preview = assertNotNull(editor.preview.image).toPixelMap()
        assertEquals(0, preview[7, 5].toArgb())
        assertEquals(color, preview[22, 8].toArgb())
        assertEquals(color, pixel(7, 5))
        event { editor.editor.apply(plan) }
        waitForIo()
        assertNull(controller.modal)
        assertNull(session.error)
        for (y in 0 until 24) for (x in 0 until 36) {
            assertEquals(preview[x, y].toArgb(), pixel(x, y), "at ($x,$y)")
        }
        edit { command(Command.Undo) }
        assertEquals(color, pixel(7, 5))
        assertEquals(0, pixel(22, 8))
        event { editor.editor.apply(plan) }
        waitForIo()
        assertEquals(color, pixel(7, 5))
        assertEquals(0, pixel(22, 8))
    }

    @Test fun puppetHitTestingFollowsThePublishedFrameAndClearsOnModeChange() {
        event { session.create(100, 70, transparent = true) }
        waitForIo()
        edit {
            state.diameter = 32f
            state.color = Color(0xff2288aa)
            down(24f, 32f, 1f, StudioTool.Brush)
            up()
        }
        val before = pixel(24, 32)
        val modal = openTransform(listOf(0))
        val editor = modal.editor
        val base = StudioPuppet()
        val moved = base.copy(pins = listOf(PuppetPin(24f, 32f, 62f, 32f)))
        event {
            editor.requestPreview(StudioTransform(puppet = base))
            editor.requestPreview(StudioTransform(puppet = moved))
        }
        waitForEditPreview(modal.preview)
        val mesh = assertNotNull(editor.puppetPreview())
        assertEquals(moved, mesh.plan)
        assertTrue(mesh.mesh.numTris > 0)
        assertEquals(mesh.mesh.numTris, mesh.order.size)
        assertEquals(mesh.mesh.restVerts.size, mesh.deformed.size)
        val image = assertNotNull(modal.preview.image).toPixelMap()
        assertEquals(before, image[62, 32].toArgb())
        assertEquals(0, image[24, 32].toArgb())
        assertEquals(before, pixel(24, 32))
        event { editor.requestPreview(StudioTransform()) }
        waitForEditPreview(modal.preview)
        assertNull(editor.puppetPreview())
        val plan = StudioTransform(puppet = moved)
        event { editor.requestPreview(plan) }
        waitForEditPreview(modal.preview)
        event { editor.apply(plan) }
        waitForIo()
        assertNull(controller.modal)
        assertNull(session.error)
        assertEquals(before, pixel(62, 32))
        assertEquals(0, pixel(24, 32))
        edit { command(Command.Undo) }
        assertEquals(before, pixel(24, 32))
        assertEquals(0, pixel(62, 32))
    }

    private fun selectFirstTwoDots() {
        createFilterLayers()
        edit { layer(LayerEdit.Select(1)) }
        event { state.markedLayerIds = setOf(state.document.layers.first().id) }
    }

    // Measure the published red and green dots independently of the engine's brush fringe.
    private fun firstTwoDotBounds(): CanvasArea {
        fun painted(x: Int, y: Int) = pixel(x, y) ushr 24 != 0
        val xs = (0 until 24).filter { x -> (0 until 16).any { y -> painted(x, y) } }
        val ys = (0 until 16).filter { y -> (0 until 24).any { x -> painted(x, y) } }
        return CanvasArea(xs.first(), ys.first(), xs.last() - xs.first() + 1, ys.last() - ys.first() + 1)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun canvasTransformKeysStayLocalUntilEnterAndEscapeDiscardsTheDraft() {
        fun press(key: Key, ctrl: Boolean = false, shift: Boolean = false) {
            event {
                val down = KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isShiftPressed = shift)
                assertTrue(controller.key(down))
                controller.key(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl, isShiftPressed = shift))
            }
            waitForIo()
            assertNull(session.error)
        }
        selectFirstTwoDots()
        edit {
            state.tool = StudioTool.Select
            down(2f, 4f, 1f, StudioTool.Select)
            move(22f, 12f, 1f)
            up()
        }
        val bounds = assertNotNull(state.document.selection)
        val targets = listOf(0, 1)
        val cancelled = openTransform(targets)
        press(Key.Z, ctrl = true)
        press(Key.DirectionLeft, shift = true)
        press(Key.Escape)
        assertNull(controller.modal)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(bounds, state.document.selection)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)

        switchToolAndWait(StudioTool.Lasso)
        press(Key.T, ctrl = true)
        val current = assertIs<Modal.Transform>(controller.modal)
        assertEquals(targets, current.targets)
        event { cancelled.editor.apply(StudioTransform(tx = 2f)) }
        assertSame(current, controller.modal)
        assertEquals(StudioTool.Lasso, state.tool)
        press(Key.DirectionRight, shift = true)
        repeat(3) { press(Key.DirectionLeft) }
        press(Key.DirectionDown)
        press(Key.DirectionDown, shift = true)
        press(Key.Z, ctrl = true)
        assertSame(current, controller.modal)
        assertEquals(bounds, state.document.selection)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        press(Key.Enter)
        assertNull(controller.modal)
        assertEquals(StudioTool.Brush, state.tool)
        assertNull(state.document.selection)
        switchToolAndWait(StudioTool.MagicWand)
        assertEquals(bounds.copy(x = bounds.x + 7, y = bounds.y + 1), state.document.selection)
        assertEquals(0, pixel(6, 8))
        assertEquals(Color.Red.toArgb(), pixel(13, 9))
        assertEquals(Color.Green.toArgb(), pixel(25, 9))
        assertEquals(Color.Blue.toArgb(), pixel(30, 8))
        edit { command(Command.Undo) }
        assertEquals(bounds, state.document.selection)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        edit { command(Command.Redo) }
        assertNull(state.document.selection)
        assertEquals(StudioTool.MagicWand, state.tool)
        switchToolAndWait(StudioTool.MagicWand)
        assertEquals(bounds.copy(x = bounds.x + 7, y = bounds.y + 1), state.document.selection)
    }

    @Test
    fun multipleLayerTransformMirrorsAboutOnePivotAndOnlyConfirmationChangesHistory() {
        selectFirstTwoDots()
        val before = undoCount()
        val original = state.document
        val bounds = firstTwoDotBounds()
        val targets = listOf(0, 1)
        val plan = StudioTransform(scaleX = -1f, nearest = true)
        val editor = openTransform(targets)
        assertEquals(bounds, editor.bounds)
        event { editor.preview.request(plan) }
        waitForEditPreview(editor.preview)
        val pixels = assertNotNull(editor.preview.image).toPixelMap()
        assertEquals(Color.Green.toArgb(), pixels[6, 8].toArgb())
        assertEquals(Color.Red.toArgb(), pixels[18, 8].toArgb())
        assertEquals(Color.Blue.toArgb(), pixels[30, 8].toArgb())
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        event { controller.modal = null }
        assertNull(editor.preview.image)
        assertEquals(original, state.document)
        assertEquals(before, undoCount())
        assertFilterDots(Color.Red, Color.Green, Color.Blue)

        val reopened = openTransform(targets)
        event { state.markedLayerIds = setOf(original.layers[2].id) }
        confirmTransform(reopened, plan)
        assertEquals(before + 1, undoCount())
        assertEquals(original.active, state.document.active)
        assertFilterDots(Color.Green, Color.Red, Color.Blue)
        edit { command(Command.Undo) }
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        edit { command(Command.Redo) }
        assertFilterDots(Color.Green, Color.Red, Color.Blue)
    }

    @Test
    fun groupTransformExpandsOnceAndExcludesHiddenLockedAndAlphaLockedBranches() {
        createNestedDotLayers()
        val group = state.document.current?.id
        event {
            state.tool = StudioTool.Fill
            state.markedLayerIds = setOf(state.document.layers[0].id, state.document.layers[2].id)
        }
        val editor = openTransform(listOf(0, 1))
        assertEquals(firstTwoDotBounds(), editor.bounds)
        confirmTransform(editor, StudioTransform(tx = 5f))
        assertEquals(StudioTool.Brush, state.tool)
        switchToolAndWait(StudioTool.Select)
        assertNull(state.document.selection)
        assertEquals(group, state.document.current?.id)
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Blue)
        assertEquals(Color.Red.toArgb(), pixel(11, 8))
        assertEquals(Color.Green.toArgb(), pixel(23, 8))
        edit { command(Command.Undo) }
        assertFilterDots(Color.Red, Color.Green, Color.Blue)

        edit { layer(LayerEdit.AlphaLock(1, true)) }
        edit { layer(LayerEdit.Select(4)) }
        assertEquals(listOf(0), state.transformTargets())
        edit { layer(LayerEdit.Show(2, false)) }
        event { state.markedLayerIds = setOf(state.document.layers[0].id) }
        assertTrue(state.transformTargets().isEmpty())
        assertFalse(state.available(Command.Transform))
        event { controller.execute(Command.Transform) }
        waitForIo()
        assertNull(controller.modal)
        assertNull(session.error)
    }

    @Test
    fun transformBoundsClipTheUnionToSelectionAndFallBackToSelectionOrCanvas() {
        selectFirstTwoDots()
        val content = firstTwoDotBounds()
        fun selection(left: Int, right: Int) {
            edit {
                down(left.toFloat(), 1f, 1f, StudioTool.Select)
                move(right.toFloat(), 15f, 1f)
                up()
            }
        }
        selection(6, 25)
        val clipped = openTransform(listOf(0, 1))
        assertEquals(content.copy(x = 6, width = content.x + content.width - 6), clipped.bounds)
        event { controller.modal = null }
        selection(26, 35)
        val disjoint = openTransform(listOf(0, 1))
        assertEquals(CanvasArea(26, 1, 9, 14), disjoint.bounds)
        event {
            controller.modal = null
            session.create(36, 16, transparent = true)
        }
        waitForIo()
        val empty = openTransform(listOf(0))
        assertEquals(CanvasArea(0, 0, 36, 16), empty.bounds)
        event { controller.modal = null }
    }

    @Test
    fun pixelOnlyChangeInvalidatesTransformEvenWithIdenticalLayerMetadataAndBounds() {
        selectFirstTwoDots()
        val editor = openTransform(listOf(0, 1))
        event {
            controller.modal = null
            session.applyPixelFilter(editor.preview.original, PixelFilterPlan(LayerAdjustment.Invert.encode()))
        }
        waitForIo()
        assertNull(session.error)
        fun StudioDocument.withoutThumbnails() = copy(layers = layers.map { it.copy(preview = null) })
        assertEquals(editor.preview.original.withoutThumbnails(), state.document.withoutThumbnails())
        assertEquals(editor.bounds, firstTwoDotBounds())
        event { session.transform(editor.preview.original, StudioTransform(tx = 5f), editor.targets, editor.bounds) }
        waitForIo()
        assertNotNull(session.error)
        assertFilterDots(Color.Cyan, Color.Magenta, Color.Blue)
        event { session.error = null }
        confirmTransform(openTransform(listOf(0, 1)), StudioTransform(scaleX = -1f))
        assertFilterDots(Color.Magenta, Color.Cyan, Color.Blue)
    }

    @Test
    fun staleMultipleLayerTransformCannotApplyAfterARenameAtTheSameIndices() {
        selectFirstTwoDots()
        val editor = openTransform(listOf(0, 1))
        event { controller.modal = null }
        edit { layer(LayerEdit.Rename(0, "Changed")) }
        val changed = state.document
        assertEquals("Changed", changed.layers[0].name)
        event {
            session.transform(editor.preview.original, StudioTransform(tx = 5f), editor.targets, editor.bounds)
        }
        waitForIo()
        assertNotNull(session.error)
        assertEquals(changed, state.document)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        event { session.error = null }
        edit { command(Command.Undo) }
        assertEquals(editor.preview.original.layers[0].name, state.document.layers[0].name)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
    }

    @Test
    fun previewUsesLatestRequestAndOnlyApplyTouchesPixelsAndHistory() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        edit {
            state.color = Color(0xff335566)
            down(3f, 4f, 1f, StudioTool.Fill)
            up()
        }
        val initial = state.document
        val original = pixel(3, 4)
        assertEquals(0xff335566.toInt(), original)
        event { controller.execute(Command.Tone) }
        waitForIo()
        val preview = assertIs<Modal.Tone>(controller.modal).preview
        val threshold = StudioTone.threshold(180)
        event {
            repeat(150) { preview.request(StudioTone.threshold(it + 1)) }
            preview.request(threshold)
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            var ready = false
            event { ready = !preview.rendering || session.error != null }
            if (ready) break
            Thread.sleep(5)
        }
        assertNull(session.error)
        val filtered = assertNotNull(preview.image).toPixelMap()[3, 4].toArgb()
        assertEquals(Color.Black.toArgb(), filtered)
        assertEquals(original, pixel(3, 4))
        assertEquals(initial, state.document)
        event {
            preview.request(StudioTone())
            controller.modal = null
        }
        edit { command(Command.Undo) }
        assertNull(preview.image)
        assertFalse(state.document.modified)
        edit { command(Command.Redo) }
        event { session.adjust(state.document, threshold) }
        waitForIo()
        assertNull(session.error)
        assertEquals(filtered, pixel(3, 4))
        edit { command(Command.Undo) }
        assertEquals(original, pixel(3, 4))
    }

    @Test
    fun soloKeepsItsGroupWhileEditingOtherRowsAndExportStillUsesAllLayers() {
        createFilterLayers()
        edit { layer(LayerEdit.Branches(1, listOf(0, 1), NodeAction.Group, name = "Pair")) }
        val group = state.document.layers[2]
        val history = undoCount()
        event { session.runLayerRowAction(group.id, LayerRowAction.Solo) }
        waitForIo()
        assertNull(session.error)
        assertEquals(group.id, state.flipbook.display.solo?.id)
        assertFilterDots(Color.Red, Color.Green, Color.Transparent)
        edit { layer(LayerEdit.Select(3)) }
        assertEquals(3, state.document.active)
        assertFalse(state.canUseLayerComps())
        assertFilterDots(Color.Red, Color.Green, Color.Transparent)
        val png = directory.resolve("solo.png")
        event { session.save(png, export = true) }
        waitForIo()
        assertNull(session.error)
        val image = ImageIO.read(png)
        assertEquals(Color.Blue.toArgb(), image.getRGB(30, 8))
        assertFilterDots(Color.Red, Color.Green, Color.Transparent)
        event { session.command(Command.SoloLayer) }
        waitForIo()
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Blue)
        assertEquals(history, undoCount())
        event { session.command(Command.SoloLayer) }
        waitForIo()
        assertEquals(FrameMode.ALL, state.flipbook.display.mode)
        assertNull(state.flipbook.display.solo)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
    }

    @Test
    fun soloDistinguishesMaskFromItsHostAndExitsWhenThePlaneDisappears() {
        createFilterLayers()
        edit { layer(LayerEdit.Node(2, NodeAction.AddMask)) }
        event { session.command(Command.SoloLayer) }
        waitForIo()
        assertNull(session.error)
        assertTrue(assertNotNull(state.flipbook.display.solo).mask)
        assertFilterDots(Color.White, Color.White, Color.White)
        edit {
            state.color = Color.Black
            down(30f, 8f, 1f, StudioTool.Brush)
            up()
        }
        assertFilterDots(Color.White, Color.White, Color.Black)
        edit { layer(LayerEdit.Select(2)) }
        assertFilterDots(Color.White, Color.White, Color.Black)
        event { session.command(Command.SoloLayer) }
        waitForIo()
        val view = state.flipbook.display
        val host = assertNotNull(view.solo)
        assertFalse(host.mask)
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Transparent)
        event { session.showFrames(view.copy(solo = host.copy(raw = true))) }
        waitForIo()
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Blue)
        edit { layer(LayerEdit.Node(2, NodeAction.SelectMask)) }
        event { session.command(Command.SoloLayer) }
        waitForIo()
        assertFilterDots(Color.White, Color.White, Color.Black)
        edit { layer(LayerEdit.Node(2, NodeAction.RemoveMask)) }
        assertNull(state.flipbook.display.solo)
        assertEquals(FrameMode.ALL, state.flipbook.display.mode)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        edit { command(Command.Undo) }
        assertNull(state.flipbook.display.solo)
        assertFilterDots(Color.Red, Color.Green, Color.Transparent)
    }

    @Test
    fun layerRowActionsTargetTheTouchedLayerAndSoloDoesNotChangeLayerVisibility() {
        fun action(id: Long, action: LayerRowAction) {
            event { session.runLayerRowAction(id, action) }
            waitForIo()
            edit { }
        }
        edit {
            state.color = Color.Red
            down(1f, 1f, 1f, StudioTool.Fill)
            up()
            command(Command.AddLayer)
            state.color = Color.Blue
            down(1f, 1f, 1f, StudioTool.Fill)
            up()
        }
        val layers = state.document.layers
        val red = layers.first().id
        assertEquals(Color.Blue.toArgb(), pixel(1, 1))
        action(red, LayerRowAction.Solo)
        assertEquals(red, state.document.current?.id)
        assertEquals(FrameMode.CURRENT, state.flipbook.display.mode)
        assertEquals(Color.Red.toArgb(), pixel(1, 1))
        assertEquals(layers, state.document.layers)
        action(red, LayerRowAction.Solo)
        assertEquals(FrameMode.ALL, state.flipbook.display.mode)
        assertEquals(Color.Blue.toArgb(), pixel(1, 1))
        action(red, LayerRowAction.Clear)
        assertEquals(layers, state.document.layers)
        action(layers.last().id, LayerRowAction.Duplicate)
        assertEquals(3, state.document.layers.size)
        val copy = state.document.current?.id
        assertNotEquals(layers.last().id, copy)
        edit { command(Command.Undo) }
        action(checkNotNull(copy), LayerRowAction.Duplicate)
        assertEquals(2, state.document.layers.size)
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(1, 1))
    }

    @Test
    fun protectedTargetsRejectStrokesWithoutBlockingTheNextPaintLayerOrChangingHistory() {
        event { session.create(32, 32, transparent = true) }
        waitForIo()
        fun history(): Pair<Int, Int> {
            var counts: Pair<Int, Int>? = null
            event { session.inspectHistory { counts = it.undo to it.redo } }
            waitForIo()
            return assertNotNull(counts)
        }
        fun reject(tool: StudioTool, editable: Boolean = false) {
            val document = state.document
            assertEquals(editable, document.editable)
            val before = history()
            val color = pixel(8, 8)
            edit {
                down(8f, 8f, 1f, tool)
                assertNull(session.error)
                assertFalse(drawing)
                move(20f, 8f, 1f)
                move(20f, 20f, 1f)
                up()
                assertNull(enclosePreview)
            }
            assertNull(controller.modal)
            assertEquals(document, state.document)
            assertEquals(color, pixel(8, 8))
            assertEquals(before, history())
        }
        fun paint(color: Color) = edit {
            state.diameter = 6f
            state.color = color
            down(8f, 8f, 1f, StudioTool.Brush)
            up()
        }
        paint(Color.Red)
        assertEquals(Color.Red.toArgb(), pixel(8, 8))
        edit { layer(LayerEdit.Node(0, NodeAction.AddAdjustment, LayerAdjustment.Invert.encode(), "Invert")) }
        assertEquals(Color.Cyan.toArgb(), pixel(8, 8))
        reject(StudioTool.Brush)
        edit { layer(LayerEdit.Select(0)) }
        paint(Color.Blue)
        assertEquals(Color.Yellow.toArgb(), pixel(8, 8))
        edit { command(Command.Undo) }
        assertEquals(Color.Cyan.toArgb(), pixel(8, 8))
        edit { layer(LayerEdit.Select(1)) }
        assertTrue(state.document.canRedo)
        reject(StudioTool.Brush)
        edit { layer(LayerEdit.Select(0)) }
        edit { layer(LayerEdit.Lock(0, true)) }
        reject(StudioTool.Brush)
        edit { layer(LayerEdit.Lock(0, false)) }
        edit { layer(LayerEdit.Show(0, false)) }
        reject(StudioTool.Brush)
        reject(StudioTool.EncloseFill)
        edit { layer(LayerEdit.Show(0, true)) }
        edit { layer(LayerEdit.AlphaLock(0, true)) }
        reject(StudioTool.Eraser, editable = true)
        event { state.sampling.enclose = EncloseFillOptions(erase = true) }
        reject(StudioTool.EncloseFill, editable = true)
        edit { layer(LayerEdit.AlphaLock(0, false)) }
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        edit { layer(LayerEdit.Node(0, NodeAction.LockMask, 1)) }
        reject(StudioTool.Brush)
        edit { layer(LayerEdit.Select(0)) }
        assertTrue(state.document.editable)
        paint(Color.Blue)
        assertEquals(Color.Yellow.toArgb(), pixel(8, 8))
    }

    @Test
    fun maskEditsIgnoreAQueuedTargetSwitchAndLockOnlyTheMask() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        val host = assertNotNull(state.document.current).name
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        edit {
            layer(LayerEdit.Select(0))
            layer(LayerEdit.Node(0, NodeAction.LockMask, 1))
            layer(LayerEdit.Node(0, NodeAction.RenameMask, name = "Stale"))
        }
        fun current() = assertNotNull(state.document.current)
        assertFalse(current().node.maskSelected)
        assertFalse(current().node.maskLocked)
        assertEquals("", current().node.maskName)
        edit { layer(LayerEdit.Node(0, NodeAction.SelectMask)) }
        edit { layer(LayerEdit.Node(0, NodeAction.LockMask, 1)) }
        assertFalse(state.document.editable)
        edit { layer(LayerEdit.Node(0, NodeAction.RenameMask, name = "Edges")) }
        assertEquals(host, current().name)
        assertEquals("Edges", current().node.maskName)
        edit { command(Command.Undo) }
        assertEquals("", current().node.maskName)
        assertTrue(current().node.maskLocked)
        edit { command(Command.Redo) }
        edit { layer(LayerEdit.Select(0)) }
        assertTrue(state.document.editable)
        edit {
            state.color = Color.Red
            down(2f, 2f, 1f, StudioTool.Fill)
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertTrue(current().node.maskLocked)
        assertEquals("Edges", current().node.maskName)
    }

    @Test
    fun fillMaskPreservesTheHostWhenPaintingReopeningAndRejectingLatePickerResults() {
        event { session.create(40, 40, transparent = true) }
        waitForIo()
        val red = Color.Red.toArgb()
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, red, "Sky")) }
        val index = state.document.active
        fun current() = assertNotNull(state.document.current)
        val tile = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).toComposeImageBitmap()
        val pattern = LayerEdit.Pattern(index, current().id, tile)
        val color = LayerEdit.Node(index, NodeAction.SetFill, Color.Blue.toArgb())
        edit {
            layer(LayerEdit.Node(index, NodeAction.AddMask))
            layer(color)
        }
        assertTrue(current().node.maskSelected)
        val history = undoCount()
        edit { layer(pattern) }
        edit { layer(color) }
        assertEquals(history, undoCount())
        assertTrue(state.document.editable)
        edit {
            state.color = Color.Black
            state.diameter = 12f
            down(20f, 20f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(0, pixel(20, 20))
        assertEquals(red, pixel(2, 2))
        assertEquals(LayerKind.Fill, current().node.kind)
        assertEquals(red, assertNotNull(current().preview).toPixelMap()[32, 32].toArgb())
        assertEquals(Color.Black.toArgb(), assertNotNull(current().maskPreview).toPixelMap()[32, 32].toArgb())
        edit { controller.execute(Command.DecreaseLayerOpacity) }
        assertEquals(229, current().node.maskOpacity)
        assertEquals(255, current().opacity)
        val file = File(directory, "masked-fill.ora")
        event { session.save(file) }
        waitForIo()
        assertNull(session.error)
        event { session.open(file) }
        waitForIo()
        assertNull(session.error)
        assertEquals(LayerKind.Fill, current().node.kind)
        assertTrue(current().node.maskSelected)
        assertEquals(229, current().node.maskOpacity)
        assertEquals(0, pixel(20, 20))
        assertTrue(state.available(Command.ApplyMask))
        edit { controller.execute(Command.ApplyMask) }
        assertFalse(current().node.hasMask)
        assertEquals(LayerKind.PaintedFill, current().node.kind)
        assertEquals(0, pixel(20, 20))
        assertEquals(red, pixel(2, 2))
        edit { command(Command.Undo) }
        assertEquals(LayerKind.Fill, current().node.kind)
        assertTrue(current().node.maskSelected)
        assertEquals(229, current().node.maskOpacity)
        assertFalse(state.document.modified)
    }

    @Test
    fun mergeDownUsesTheDisplayedMasksAndNeverFollowsAQueuedMaskFocusChange() {
        event { session.create(40, 40, transparent = true) }
        waitForIo()
        fun paint(index: Int, color: Color, hole: Float) {
            edit {
                // Fill the entire plane, including the transparent hole in the masked layer below.
                state.sampling.fill = state.sampling.fill.copy(sampleLayers = LayerSampling.CURRENT)
                state.color = color
                down(2f, 2f, 1f, StudioTool.Fill)
                up()
            }
            edit { layer(LayerEdit.Node(index, NodeAction.AddMask)) }
            edit {
                state.color = Color.Black
                state.diameter = 10f
                down(hole, 20f, 1f, StudioTool.Brush)
                up()
            }
            edit { layer(LayerEdit.Select(index)) }
        }
        paint(0, Color.Blue, 10f)
        edit { command(Command.AddLayer) }
        paint(1, Color.Red, 30f)
        assertEquals(Color.Red.toArgb(), pixel(10, 20))
        assertEquals(Color.Blue.toArgb(), pixel(30, 20))
        assertTrue(state.available(Command.MergeDown))
        val lower = state.document.layers[0].id
        val before = undoCount()
        event {
            session.layer(LayerEdit.Node(1, NodeAction.SelectMask))
            session.command(Command.MergeDown)
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(state.document.current!!.node.maskSelected)
        assertFalse(state.available(Command.MergeDown))
        assertEquals(before, undoCount())
        edit { layer(LayerEdit.Select(1)) }
        event { session.command(Command.MergeDown) }
        waitForIo()
        assertNull(session.error)
        assertEquals(before + 1, undoCount())
        assertEquals(lower, state.document.layers.single().id)
        assertFalse(state.document.current!!.node.hasMask)
        assertEquals(Color.Red.toArgb(), pixel(10, 20))
        assertEquals(Color.Blue.toArgb(), pixel(30, 20))
        edit { command(Command.Undo) }
        assertEquals(2, state.document.layers.size)
        assertTrue(state.document.layers.all { it.node.hasMask && it.maskPreview != null })
        edit { command(Command.Redo) }
        assertEquals(Color.Red.toArgb(), pixel(10, 20))
        assertEquals(Color.Blue.toArgb(), pixel(30, 20))
    }

    @Test
    fun groupMaskBrushTargetsOnlyTheGroupMaskAndReopensWithItsOwnThumbnailAndHistory() {
        event { session.create(40, 40, transparent = true) }
        waitForIo()
        val red = Color.Red.toArgb()
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, red, "Ink")) }
        edit { layer(LayerEdit.Node(1, NodeAction.Group, name = "Mix")) }
        fun group() = assertNotNull(state.document.current).also { assertTrue(it.node.group) }
        assertFalse(state.document.editable)
        edit { layer(LayerEdit.Node(2, NodeAction.AddMask)) }
        assertTrue(group().node.maskSelected)
        assertTrue(state.document.editable)
        assertFalse(state.available(Command.ApplyMask))
        edit {
            state.color = Color.Black
            state.diameter = 12f
            down(20f, 20f, 1f, StudioTool.Brush)
            up()
        }
        fun checkMask() {
            assertEquals(0, pixel(20, 20))
            assertEquals(red, pixel(2, 2))
            assertTrue(group().node.maskSelected)
            assertEquals(Color.Black.toArgb(), assertNotNull(group().maskPreview).toPixelMap()[32, 32].toArgb())
            assertEquals(red, assertNotNull(state.document.layers[1].preview).toPixelMap()[32, 32].toArgb())
        }
        checkMask()
        comp(CompEdit.Capture("Masked", true))
        val id = assertNotNull(group().node.maskUuid)
        edit { layer(LayerEdit.Node(2, NodeAction.EnableMask, 0)) }
        assertFalse(state.document.editable)
        assertEquals(red, pixel(20, 20))
        comp(CompEdit.Apply(state.layerComps.items.single()))
        checkMask()
        val file = File(directory, "group.ora")
        event { session.save(file) }
        waitForIo()
        assertNull(session.error)
        event { session.open(file) }
        waitForIo()
        assertNull(session.error)
        assertEquals(id, group().node.maskUuid)
        checkMask()
        edit { layer(LayerEdit.Node(2, NodeAction.RemoveMask)) }
        assertFalse(group().node.hasMask)
        assertFalse(state.document.editable)
        assertEquals(red, pixel(20, 20))
        edit { command(Command.Undo) }
        checkMask()
        assertFalse(state.document.modified)
        edit { layer(LayerEdit.Select(2)) }
        assertFalse(state.document.editable)
        assertFalse(group().node.maskSelected)
    }

    @Test
    fun pairedMaskSelectionRoutesPaintingAndAnInactiveDrawerStillTargetsItsOwnLayer() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        edit {
            state.color = Color.Red
            down(2f, 2f, 1f, StudioTool.Fill)
            up()
        }
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        assertTrue(state.document.current?.node?.maskSelected == true)
        assertNotNull(state.document.current?.maskPreview)
        edit {
            state.color = Color.Black
            down(2f, 2f, 1f, StudioTool.Fill)
            up()
        }
        assertEquals(0, pixel(2, 2))
        val host = assertNotNull(state.document.current)
        assertEquals(Color.Red.toArgb(), assertNotNull(host.preview).toPixelMap()[32, 32].toArgb())
        assertEquals(Color.Black.toArgb(), assertNotNull(host.maskPreview).toPixelMap()[32, 32].toArgb())
        edit { layer(LayerEdit.Node(0, NodeAction.EnableMask, 0)) }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertFalse(state.document.editable)
        edit { layer(LayerEdit.Select(0)) }
        assertTrue(state.document.editable)
        edit { command(Command.AddLayer) }
        val blank = assertNotNull(state.document.current).id
        edit { layer(LayerEdit.Node(0, NodeAction.SelectMask)) }
        event { session.runLayerRowAction(blank, LayerRowAction.Duplicate) }
        waitForIo()
        edit { }
        assertEquals(3, state.document.layers.size)
        assertFalse(state.document.layers.first().node.maskSelected)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    @Test
    fun clearingTheOnlyPaintLayerFromTheDrawerIsUndoable() {
        edit {
            state.color = Color.Red
            down(1f, 1f, 1f, StudioTool.Fill)
            up()
        }
        edit {
            down(5f, 4f, 1f, StudioTool.SelectEllipse)
            move(25f, 24f, 1f)
            up()
        }
        val selection = assertNotNull(state.document.selection)
        val id = checkNotNull(state.document.current?.id)
        event { session.runLayerRowAction(id, LayerRowAction.Clear) }
        waitForIo()
        edit { }
        assertEquals(id, state.document.current?.id)
        assertEquals(0, pixel(1, 1))
        assertEquals(0, pixel(15, 14))
        assertEquals(selection, state.document.selection)
        assertEquals(Res.string.layer_toast_cleared, state.actions.message)
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(1, 1))
        assertEquals(Color.Red.toArgb(), pixel(15, 14))
        assertEquals(selection, state.document.selection)
    }

    private fun waitForEditPreview(preview: DesktopEditPreview<*>) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            var ready = false
            event {
                assertNull(session.error)
                ready = !preview.rendering
            }
            if (ready) return
            Thread.sleep(5)
        }
        fail("Edit preview timed out")
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    private fun pressEditorKey(key: Key) {
        event {
            assertTrue(controller.key(KeyEvent(key, KeyEventType.KeyDown)))
            controller.key(KeyEvent(key, KeyEventType.KeyUp))
        }
        waitForIo()
        assertNull(session.error)
    }

    @Test
    fun filterKeysOpenPreviewsAndOnlyConfirmationChangesAnAdjustment() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        edit {
            state.shortcuts = StudioShortcuts.decode("filter_cat_blur\tF6\nfilter_invert\tF7")
            state.color = Color.Red
            down(3f, 4f, 1f, StudioTool.Fill)
            up()
        }
        fun open(key: Key, expected: Command): DesktopEditPreview<PixelFilterPreview> {
            pressEditorKey(key)
            val modal = assertIs<Modal.PixelFilter>(controller.modal)
            assertEquals(expected, modal.entry)
            return modal.preview
        }
        val paint = state.document
        open(Key.F6, Command.FilterCategoryBlur)
        event { controller.modal = null }
        open(Key.F7, Command.Invert)
        event { controller.modal = null }
        assertEquals(paint, state.document)
        assertEquals(Color.Red.toArgb(), pixel(3, 4))

        val invert = LayerAdjustment.Invert.encode(listOf(25))
        edit { layer(LayerEdit.Node(0, NodeAction.AddAdjustment, invert, "effect")) }
        val original = state.document
        val before = pixel(3, 4)
        val plan = PixelFilterPlan(LayerAdjustment.Invert.encode())
        val preview = open(Key.F7, Command.Invert)
        event { preview.request(PixelFilterPreview(plan)) }
        waitForEditPreview(preview)
        assertEquals(Color.Cyan.toArgb(), assertNotNull(preview.image).toPixelMap()[3, 4].toArgb())
        assertEquals(original, state.document)
        assertEquals(before, pixel(3, 4))
        event {
            controller.modal = null
            session.applyPixelFilter(preview.original, plan)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(original.layers.map { it.id }, state.document.layers.map { it.id })
        assertEquals(plan.value, state.document.current!!.node.argument)
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))
        edit { command(Command.Undo) }
        assertEquals(invert, state.document.current!!.node.argument)
        assertEquals(before, pixel(3, 4))
        edit { layer(LayerEdit.Show(1, false)) }
        assertEquals(Color.Red.toArgb(), pixel(3, 4))
        val hidden = open(Key.F7, Command.Invert)
        event { hidden.request(PixelFilterPreview(plan)) }
        waitForEditPreview(hidden)
        assertEquals(Color.Red.toArgb(), assertNotNull(hidden.image).toPixelMap()[3, 4].toArgb())
        event {
            controller.modal = null
            session.applyPixelFilter(hidden.original, plan)
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.layers[1].visible)
        assertEquals(plan.value, state.document.layers[1].node.argument)
        assertEquals(Color.Red.toArgb(), pixel(3, 4))
        edit { layer(LayerEdit.Show(1, true)) }
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))
    }

    private fun createFilterLayers(width: Int = 36) {
        event {
            session.create(width, 16, transparent = true)
            state.shortcuts = StudioShortcuts.decode("filter_invert\tF6\nfilter_recent_apply\tF7")
        }
        waitForIo()
        listOf(Color.Red, Color.Green, Color.Blue).forEachIndexed { index, color ->
            if (index > 0) edit { command(Command.AddLayer) }
            edit {
                state.diameter = 6f
                state.color = color
                down(6f + 12f * index, 8f, 1f, StudioTool.Brush)
                up()
            }
        }
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
    }

    private fun assertFilterDots(first: Color, second: Color, third: Color) {
        assertEquals(first.toArgb(), pixel(6, 8))
        assertEquals(second.toArgb(), pixel(18, 8))
        assertEquals(third.toArgb(), pixel(30, 8))
    }

    private fun previewInvertedDots(targets: List<Int>, first: Color, second: Color, third: Color): Modal.PixelFilter {
        pressEditorKey(Key.F6)
        val modal = assertIs<Modal.PixelFilter>(controller.modal)
        assertEquals(targets, modal.targets)
        assertEquals(state.document, modal.preview.original)
        event { modal.preview.request(PixelFilterPreview(PixelFilterPlan(LayerAdjustment.Invert.encode()))) }
        waitForEditPreview(modal.preview)
        val pixels = assertNotNull(modal.preview.image).toPixelMap()
        assertEquals(first.toArgb(), pixels[6, 8].toArgb())
        assertEquals(second.toArgb(), pixels[18, 8].toArgb())
        assertEquals(third.toArgb(), pixels[30, 8].toArgb())
        return modal
    }

    private fun confirmInvertedDots(editor: Modal.PixelFilter) {
        event {
            controller.modal = null
            val plan = PixelFilterPlan(LayerAdjustment.Invert.encode())
            session.applyPixelFilter(editor.preview.original, plan, editor.targets)
        }
        waitForIo()
        assertNull(session.error)
    }

    @Test
    fun largePixelFilterShortcutsUseCurrentAndOnionFramesWithoutChangingTheCachedDocument() {
        createFilterLayers(2048)
        val plan = PixelFilterPlan(LayerAdjustment.Invert.encode())
        fun preview(original: Boolean): Modal.PixelFilter {
            val modal = assertIs<Modal.PixelFilter>(controller.modal)
            event { modal.preview.request(PixelFilterPreview(plan, original)) }
            waitForEditPreview(modal.preview)
            assertNull(modal.preview.image)
            assertEquals(modal.preview.original, state.document)
            return modal
        }
        event { session.showFrames(FrameDisplay(FrameMode.CURRENT)) }
        waitForIo()
        pressEditorKey(Key.F6)
        preview(false)
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Yellow)
        preview(true)
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Blue)
        preview(false)
        event { controller.modal = null }
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Blue)

        edit { layer(LayerEdit.Select(1)) }
        event {
            state.markedLayerIds = setOf(state.document.layers.first().id)
            session.showFrames(FrameDisplay(FrameMode.ONION, onion = OnionSettings(next = 0, opacity = 255, tint = 0)))
        }
        waitForIo()
        pressEditorKey(Key.F6)
        val editor = preview(false)
        assertEquals(listOf(0, 1), editor.targets)
        assertFilterDots(Color.Cyan, Color.Magenta, Color.Transparent)
        preview(true)
        assertFilterDots(Color.Red, Color.Green, Color.Transparent)
        confirmInvertedDots(editor)
        assertFilterDots(Color.Cyan, Color.Magenta, Color.Transparent)
        edit { command(Command.Undo) }
        assertFilterDots(Color.Red, Color.Green, Color.Transparent)
    }

    @Test
    fun directFilterAndCompareRespectCurrentAndOnionFrameVisibility() {
        createFilterLayers()
        event { session.showFrames(FrameDisplay(FrameMode.CURRENT)) }
        waitForIo()
        val solo = previewInvertedDots(listOf(2), Color.Transparent, Color.Transparent, Color.Yellow)
        val plan = PixelFilterPlan(LayerAdjustment.Invert.encode())
        event { solo.preview.request(PixelFilterPreview(plan, original = true)) }
        waitForEditPreview(solo.preview)
        val comparison = assertNotNull(solo.preview.image).toPixelMap()
        for (x in listOf(6, 18, 30)) assertEquals(pixel(x, 8), comparison[x, 8].toArgb())
        confirmInvertedDots(solo)
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Yellow)
        edit { command(Command.Undo) }
        assertFilterDots(Color.Transparent, Color.Transparent, Color.Blue)

        edit { layer(LayerEdit.Select(1)) }
        event {
            state.markedLayerIds = setOf(state.document.layers.first().id)
            session.showFrames(FrameDisplay(FrameMode.ONION, onion = OnionSettings(next = 0, opacity = 255, tint = 0)))
        }
        waitForIo()
        val onion = previewInvertedDots(listOf(0, 1), Color.Cyan, Color.Magenta, Color.Transparent)
        confirmInvertedDots(onion)
        assertFilterDots(Color.Cyan, Color.Magenta, Color.Transparent)
        edit { command(Command.Undo) }
        assertFilterDots(Color.Red, Color.Green, Color.Transparent)
    }

    @Test
    fun multipleLayerFilterCancelsOrCommitsTogetherAndRepeatUsesTheNewTargets() {
        selectFirstTwoDots()
        val original = state.document
        val targets = listOf(0, 1)
        assertEquals(targets, state.filterTargets())
        previewInvertedDots(targets, Color.Cyan, Color.Magenta, Color.Blue)
        event { controller.modal = null }
        assertEquals(original, state.document)
        assertNull(session.recentFilter)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)

        val editor = previewInvertedDots(targets, Color.Cyan, Color.Magenta, Color.Blue)
        confirmInvertedDots(editor)
        assertEquals(PixelFilterPlan(LayerAdjustment.Invert.encode()), session.recentFilter)
        assertEquals(original.active, state.document.active)
        assertFilterDots(Color.Cyan, Color.Magenta, Color.Blue)
        edit { command(Command.Undo) }
        assertFilterDots(Color.Red, Color.Green, Color.Blue)

        event { state.markedLayerIds = setOf(state.document.layers.last().id) }
        pressEditorKey(Key.F7)
        assertNull(controller.modal)
        assertFilterDots(Color.Red, Color.Magenta, Color.Yellow)
        edit { command(Command.Undo) }
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        edit { command(Command.Redo) }
        assertFilterDots(Color.Red, Color.Magenta, Color.Yellow)
    }

    private fun createNestedDotLayers() {
        createFilterLayers()
        edit { layer(LayerEdit.Branches(1, listOf(0, 1), NodeAction.Group, name = "Inner")) }
        edit { layer(LayerEdit.Branches(3, listOf(2, 3), NodeAction.Group, name = "Outer")) }
        edit { layer(LayerEdit.Lock(3, true)) }
        edit { layer(LayerEdit.Select(4)) }
        assertEquals(listOf(2, 2, 1, 1, 0), state.document.layers.map { it.node.depth })
    }

    @Test
    fun filterReturnLayerActionsUseTheChildIdentityAndPreserveTheActiveGroup() {
        createNestedDotLayers()
        edit { layer(LayerEdit.Lock(1, true)) }
        assertEquals(listOf(0), state.filterTargets())
        val parent = state.document.current
        val child = state.document.layers[0]
        val clear = LayerEdit.Action(0, child.id, Command.Clear)
        edit { layer(clear.copy(layerId = state.document.layers[1].id)) }
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        edit { layer(clear) }
        assertEquals(Res.string.layer_toast_cleared, state.actions.message)
        assertEquals(parent, state.document.current)
        assertFilterDots(Color.Transparent, Color.Green, Color.Blue)
        edit { command(Command.Undo) }
        assertEquals(parent, state.document.current)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        edit { command(Command.Redo) }
        assertFilterDots(Color.Transparent, Color.Green, Color.Blue)
        edit { command(Command.Undo) }
        edit { layer(clear.copy(command = Command.Duplicate)) }
        val copy = assertNotNull(state.document.current)
        assertEquals(1, state.document.active)
        assertEquals(child.node.depth, copy.node.depth)
        assertNotEquals(child.id, copy.id)
        assertEquals(6, state.document.layers.size)
        edit { command(Command.Undo) }
        assertEquals(parent, state.document.current)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
    }

    @Test
    fun groupFilterExpandsDescendantsOnceSkipsLockedLayersAndClearsMarksOnReopen() {
        createNestedDotLayers()
        val file = directory.resolve("nested.ora")
        event { session.save(file) }
        waitForIo()
        assertNull(session.error)
        val original = state.document
        assertTrue(state.available(Command.Filters))
        assertEquals(listOf(0, 1), state.filterTargets())
        event { state.markedLayerIds = setOf(original.layers[0].id, original.layers[2].id) }
        val editor = previewInvertedDots(listOf(0, 1), Color.Cyan, Color.Magenta, Color.Blue)
        confirmInvertedDots(editor)
        assertEquals(original.current?.id, state.document.current?.id)
        assertFilterDots(Color.Cyan, Color.Magenta, Color.Blue)
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
        event {
            state.markedLayerIds = setOf(state.document.layers[0].id)
            session.open(file)
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(state.markedLayerIds.isEmpty())
    }

    @Test
    fun groupFilterShortcutsPreviewAndRepeatOnTheOnlyUnlockedEffectWithoutMovingFocus() {
        createFilterLayers()
        edit { layer(LayerEdit.Node(2, NodeAction.Group, name = "Group")) }
        val partial = LayerAdjustment.Invert.encode(listOf(25))
        edit { layer(LayerEdit.Node(3, NodeAction.AddAdjustment, partial, "Invert")) }
        edit { layer(LayerEdit.Lock(2, true)) }
        edit { layer(LayerEdit.Select(4)) }
        val before = state.document
        val targets = listOf(3)
        assertEquals(targets, state.filterTargets())
        val editor = previewInvertedDots(targets, Color.Red, Color.Green, Color.Yellow)
        val full = PixelFilterPlan(LayerAdjustment.Invert.encode())
        event { editor.preview.request(PixelFilterPreview(full, original = true)) }
        waitForEditPreview(editor.preview)
        assertEquals(Color.Blue.toArgb(), assertNotNull(editor.preview.image).toPixelMap()[30, 8].toArgb())
        event { controller.modal = null }
        assertEquals(before, state.document)
        assertNull(session.recentFilter)

        confirmInvertedDots(previewInvertedDots(targets, Color.Red, Color.Green, Color.Yellow))
        fun checkGroup(value: Int) {
            assertEquals(before.active, state.document.active)
            assertEquals(before.layers.map { it.id }, state.document.layers.map { it.id })
            assertEquals(value, state.document.layers[3].node.argument)
        }
        checkGroup(full.value)
        assertFilterDots(Color.Red, Color.Green, Color.Yellow)
        assertEquals(full, session.recentFilter)
        edit { command(Command.Undo) }
        checkGroup(partial)
        pressEditorKey(Key.F7)
        assertNull(controller.modal)
        checkGroup(full.value)
        assertFilterDots(Color.Red, Color.Green, Color.Yellow)
        edit { layer(LayerEdit.Lock(4, true)) }
        assertFalse(state.available(Command.FilterRecentApply))
        assertTrue(state.filterTargets().isEmpty())
    }

    @Test
    fun mixedSelectionFiltersPaintWithoutReplacingTheActiveAdjustment() {
        createFilterLayers()
        val config = LayerAdjustment.Invert.encode()
        edit { layer(LayerEdit.Node(2, NodeAction.AddAdjustment, config, "Invert")) }
        val adjustment = assertNotNull(state.document.current)
        assertFilterDots(Color.Cyan, Color.Magenta, Color.Yellow)
        event { state.markedLayerIds = setOf(state.document.layers[0].id, state.document.layers[2].id) }
        val editor = previewInvertedDots(listOf(0, 2), Color.Red, Color.Magenta, Color.Blue)
        confirmInvertedDots(editor)
        assertEquals(adjustment.id, state.document.current?.id)
        assertEquals(adjustment.node, state.document.current?.node)
        assertFilterDots(Color.Red, Color.Magenta, Color.Blue)
        edit { command(Command.Undo) }
        assertFilterDots(Color.Cyan, Color.Magenta, Color.Yellow)
    }

    @Test
    fun recentFilterKeysReuseConfirmedControlsOnTheCurrentLayerAndSelection() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        assertTrue(state.shortcuts.keys(Command.FilterRecentEdit).isEmpty())
        assertTrue(state.shortcuts.keys(Command.FilterRecentApply).isEmpty())
        edit {
            state.shortcuts = StudioShortcuts.decode("filter_recent_edit\tF6\nfilter_recent_apply\tF7")
            state.color = Color.Black
            down(3f, 4f, 1f, StudioTool.Fill)
            up()
        }
        val filter = LayerAdjustment.GradientMap
        val initial = LayerMapping.defaultFor(filter)
        event {
            controller.openLayerFilter(LayerEdit.Node(0, NodeAction.AddAdjustment, filter.encode(), "Map", initial))
        }
        waitForIo()
        val editor = assertIs<Modal.FilterLayer>(controller.modal)
        assertNull(session.recentFilter)
        val mapping = LayerMapping.Gradient(
            listOf(GradientColorStop(0f, Color.Red.toArgb()), GradientColorStop(1f, Color.Cyan.toArgb())),
            reverse = true,
        )
        val plan = PixelFilterPlan(filter.encode(), mapping)
        event {
            controller.modal = null
            val change = LayerEdit.Node(editor.index, NodeAction.SetAdjustment, plan.value, mapping = mapping)
            session.applyFilterLayer(editor.preview.original, change)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(plan, session.recentFilter)
        edit { command(Command.Undo) }
        assertEquals(initial, state.document.current?.node?.mapping)
        pressEditorKey(Key.F7)
        assertNull(controller.modal)
        assertEquals(mapping, state.document.current?.node?.mapping)
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))

        edit { layer(LayerEdit.Show(editor.index, false)) }
        edit { layer(LayerEdit.Select(0)) }
        edit {
            down(2f, 2f, 1f, StudioTool.Select)
            move(12f, 10f, 1f)
            up()
        }
        val target = state.document
        assertNotNull(target.selection)
        pressEditorKey(Key.F6)
        val recent = assertIs<Modal.PixelFilter>(controller.modal)
        assertEquals(Command.FilterRecentEdit, recent.entry)
        assertEquals(target, recent.preview.original)
        assertEquals(plan, recent.initial)
        event {
            recent.preview.request(PixelFilterPreview(plan.copy(mapping = mapping.copy(reverse = false))))
        }
        waitForEditPreview(recent.preview)
        assertEquals(Color.Red.toArgb(), assertNotNull(recent.preview.image).toPixelMap()[3, 4].toArgb())
        event { controller.modal = null }
        assertEquals(target, state.document)
        assertEquals(plan, session.recentFilter)
        pressEditorKey(Key.F7)
        assertNull(controller.modal)
        assertEquals(target.selection, state.document.selection)
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))
        assertEquals(Color.Black.toArgb(), pixel(14, 4))
        edit { command(Command.Undo) }
        assertEquals(Color.Black.toArgb(), pixel(3, 4))
        assertEquals(plan, session.recentFilter)
    }

    @Test
    fun directFilterPreviewIsCancelableAndRejectsAStaleCommit() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        edit {
            state.color = Color.Red
            down(3f, 4f, 1f, StudioTool.Fill)
            up()
        }
        val plan = PixelFilterPlan(LayerAdjustment.Invert.encode())
        val original = state.document
        fun open(): DesktopEditPreview<PixelFilterPreview> {
            event { controller.execute(Command.Filters) }
            waitForIo()
            return assertIs<Modal.PixelFilter>(controller.modal).preview
        }
        val canceled = open()
        event {
            canceled.request(PixelFilterPreview(plan))
            controller.execute(Command.Close)
        }
        assertNull(controller.modal)
        assertFalse(exited)
        val preview = open()
        assertNull(canceled.image)
        assertNull(session.recentFilter)
        event { preview.request(PixelFilterPreview(plan)) }
        waitForEditPreview(preview)
        assertEquals(original, state.document)
        assertEquals(Color.Cyan.toArgb(), assertNotNull(preview.image).toPixelMap()[3, 4].toArgb())
        assertEquals(Color.Red.toArgb(), pixel(3, 4))
        event {
            controller.modal = null
            session.applyPixelFilter(preview.original, plan)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))
        assertEquals(1, state.document.layers.size)
        assertEquals(plan, session.recentFilter)
        event { session.applyPixelFilter(original, PixelFilterPlan(LayerAdjustment.Invert.encode(listOf(25)))) }
        waitForIo()
        assertNotNull(session.error)
        event { session.error = null }
        assertEquals(plan, session.recentFilter)
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(3, 4))
        edit { command(Command.Redo) }
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))
    }

    @Test
    fun recentFilterSurvivesSaveAndFailedOpenButDoesNotLeakAcrossDocumentSessions() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        edit {
            state.shortcuts = StudioShortcuts.decode("filter_recent_edit\tF6\nfilter_recent_apply\tF7")
            state.color = Color.Red
            down(3f, 4f, 1f, StudioTool.Fill)
            up()
        }
        val plan = PixelFilterPlan(LayerAdjustment.Invert.encode(listOf(25)))
        event { session.applyPixelFilter(state.document, plan) }
        waitForIo()
        assertNull(session.error)
        val file = directory.resolve("filter.ora")
        event { session.save(file) }
        waitForIo()
        assertNull(session.error)
        assertEquals(plan, session.recentFilter)
        event { session.open(directory.resolve("missing.ora")) }
        waitForIo()
        assertNotNull(session.error)
        event { session.error = null }
        pressEditorKey(Key.F6)
        assertEquals(plan, assertIs<Modal.PixelFilter>(controller.modal).initial)
        event {
            controller.modal = null
            session.open(file)
        }
        waitForIo()
        assertNull(session.error)
        assertNull(session.recentFilter)
        val reopened = state.document
        for (key in listOf(Key.F6, Key.F7)) {
            pressEditorKey(key)
            assertNull(controller.modal)
            assertEquals(reopened, state.document)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun rasterizeShortcutActsOnTheCurrentFilterAndIgnoresStaleLowerLayers() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        assertFalse(state.available(Command.Rasterize))
        assertTrue(state.shortcuts.keys(Command.Rasterize).isEmpty())
        edit {
            state.shortcuts = StudioShortcuts.decode("layer_rasterize\tF6")
            state.color = Color.Red
            down(3f, 4f, 1f, StudioTool.Fill)
            up()
        }
        edit { layer(LayerEdit.Node(0, NodeAction.AddAdjustment, LayerAdjustment.Invert.encode(), "Invert")) }
        val filter = state.document.current!!.id
        assertTrue(state.available(Command.Rasterize))
        event {
            // The filter stays at the same index while a previously queued command hides its target.
            session.layer(LayerEdit.Show(0, false))
            session.layer(LayerEdit.Node(1, NodeAction.Rasterize))
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(filter, state.document.current?.id)
        assertFalse(state.document.layers.first().visible)
        edit { layer(LayerEdit.Show(0, true)) }
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))
        event {
            assertTrue(controller.key(KeyEvent(Key.F6, KeyEventType.KeyDown)))
            controller.key(KeyEvent(Key.F6, KeyEventType.KeyUp))
        }
        waitForIo()
        assertNull(session.error)
        assertNull(controller.modal)
        assertEquals(LayerKind.Paint, state.document.layers.single().node.kind)
        assertFalse(state.available(Command.Rasterize))
        assertEquals(Color.Cyan.toArgb(), pixel(3, 4))
        edit { command(Command.Undo) }
        assertEquals(filter, state.document.current?.id)
        assertTrue(state.document.layers.first().visible)
        edit { command(Command.Redo) }
        assertEquals(LayerKind.Paint, state.document.layers.single().node.kind)
    }

    @Test
    fun fillPresetEditsSurviveReopenAndNeverReplaceTheGradientMapLibrary() {
        val ramp = listOf(GradientColorStop(0f, 0x00123456), GradientColorStop(1f, -1))
        val effect = state.gradient
        val presets = state.fillPresets
        val edit = assertNotNull(presets.actions)
        event {
            state.editingGradient = true
            assertTrue(controller.gradientMaps.showFillEditor)
            edit.save("Sunset", ramp)
            assertTrue(controller.gradientMaps.showFillEditor)
        }
        waitForIo()
        assertTrue(controller.gradientMaps.showFillEditor)
        event { state.editingGradient = false }
        assertFalse(controller.gradientMaps.showFillEditor)
        val saved = presets.items.single()
        assertEquals(ramp, saved.stops)
        assertEquals("Sunset", saved.name)
        assertEquals(effect, state.gradient)
        val reopened = StudioState()
        DesktopPreferences(directory).restore(reopened)
        assertEquals(presets.items, reopened.fillPresets.items)
        assertTrue(reopened.gradientSwatches.items.isEmpty())
        event { assertNotNull(state.gradientSwatches.actions).save("Sunset", ramp) }
        waitForIo()
        val map = state.gradientSwatches.items.single()
        assertNotEquals(saved.id, map.id)
        event { edit.delete(saved.id) }
        waitForIo()
        assertTrue(presets.items.isEmpty())
        DesktopPreferences(directory).restore(reopened)
        assertTrue(reopened.fillPresets.items.isEmpty())
        assertEquals(listOf(map), reopened.gradientSwatches.items)
        assertNull(session.error)
    }

    @Test
    fun gradientSwatchesPreserveFilterPreviewWhenImportFailsOrExportIsCancelled() {
        val fill = state.gradient
        val ramp = listOf(GradientColorStop(0f, -1), GradientColorStop(1f, 0xff2277aa.toInt()))
        val folder = directory.resolve("library").apply { mkdir() }
        val file = folder.resolve("fallback.ggr")
        writeGradient(file, ramp, "Ink")
        event {
            val filter = LayerAdjustment.GradientMap
            controller.openLayerFilter(
                LayerEdit.Node(0, NodeAction.AddAdjustment, filter.encode(), "Map", LayerMapping.defaultFor(filter)),
            )
        }
        waitForIo()
        val editor = assertIs<Modal.FilterLayer>(controller.modal)
        val document = state.document
        val maps = controller.gradientMaps
        val library = state.gradientSwatches
        assertSame(maps, library.actions)
        event { maps.importFrom(file, "Default") }
        waitForIo()
        val swatch = library.items.single()
        assertEquals("Ink", swatch.name)
        assertEquals(ramp, swatch.stops)
        assertEquals(fill, state.gradient)
        assertEquals(document, state.document)
        assertSame(editor, controller.modal)
        file.writeText("invalid")
        event { maps.importFrom(file, "Default") }
        waitForIo()
        assertEquals(listOf(swatch), library.items)
        assertNull(session.error)
        event { maps.export(file, "Blue", ramp) }
        assertEquals(file, maps.replace?.file)
        event { maps.finishReplace(false) }
        assertEquals("invalid", file.readText())
        event { maps.export(file, "Blue", ramp) }
        file.writeText("replaced by another instance")
        event { maps.finishReplace(true) }
        waitForIo()
        assertEquals("replaced by another instance", file.readText())
        event { maps.export(file, "Blue", ramp); maps.finishReplace(true) }
        waitForIo()
        assertEquals("Blue", readNamedGradient(file).name)
        assertSame(editor, controller.modal)
        event { maps.save("Copy", ramp) }
        waitForIo()
        event { maps.delete(swatch.id) }
        waitForIo()
        assertEquals("Copy", library.items.single().name)
        event {
            maps.export(file, "Unconfirmed", ramp)
            controller.modal = null
        }
        assertNull(maps.replace)
        assertEquals("Blue", readNamedGradient(file).name)
        assertEquals(fill, state.gradient)
        assertEquals(document, state.document)
        val reopened = StudioState()
        DesktopPreferences(directory).restore(reopened)
        assertEquals(library.items, reopened.gradientSwatches.items)
        assertNull(session.error)
    }

    @Test
    fun gradientSwatchSuggestionsCannotEscapeTheChosenDirectory() {
        assertEquals("_CON.ggr", suggestedSwatchFile("CON"))
        assertEquals("gradient.ggr", suggestedSwatchFile("..."))
        assertEquals("Ink__Blue.ggr", suggestedSwatchFile("Ink/:Blue"))
        val name = suggestedSwatchFile("../red\\blue")
        assertEquals(name, File(name).name)
        assertFalse(name.contains('\\'))
    }

    @Test
    fun largeFilterEditorPreviewsOriginalPixelsAndReleasesTilesOnDismissal() {
        val file = File(directory, "lines.png")
        val image = BufferedImage(2048, 64, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until image.height) image.setRGB(100, y, Color.Red.toArgb())
        assertTrue(ImageIO.write(image, "png", file))
        event { session.open(file) }
        waitForIo()
        assertNull(session.error)
        val start = LayerAdjustment.Invert.encode(listOf(50))
        event {
            controller.openLayerFilter(LayerEdit.Node(state.document.active, NodeAction.AddAdjustment, start, "Film"))
        }
        waitForIo()
        val editor = assertIs<Modal.FilterLayer>(controller.modal)
        val before = state.document
        val initial = pixel(100, 20)
        val plan = LayerEdit.Node(editor.index, NodeAction.SetAdjustment, LayerAdjustment.Invert.encode())
        fun request(compare: Boolean) {
            event { editor.preview.request(LayerFilterPreview(plan, compare)) }
            waitForEditPreview(editor.preview)
            assertEquals(before, state.document)
            assertNull(editor.preview.image)
            assertEquals(0, pixel(101, 20))
        }
        request(false)
        assertEquals(Color.Cyan.toArgb(), pixel(100, 20))
        request(true)
        assertEquals(Color.Red.toArgb(), pixel(100, 20)) // Compare hides just the active filter.
        request(false)
        assertEquals(Color.Cyan.toArgb(), pixel(100, 20))
        event {
            editor.preview.request(LayerFilterPreview(plan, true))
            controller.execute(Command.Close)
        }
        waitForEditPreview(editor.preview)
        assertNull(controller.modal)
        assertFalse(exited)
        assertEquals(initial, pixel(100, 20))
        assertEquals(before, state.document)
        event { controller.execute(Command.Invert) }
        waitForIo()
        val direct = assertIs<Modal.PixelFilter>(controller.modal)
        for (compare in listOf(false, true)) {
            event { direct.preview.request(PixelFilterPreview(PixelFilterPlan(plan.value), compare)) }
            waitForEditPreview(direct.preview)
            assertEquals((if (compare) Color.Red else Color.Cyan).toArgb(), pixel(100, 20))
        }
        event { controller.modal = null }
        assertEquals(initial, pixel(100, 20))
        event { session.applyFilterLayer(before, plan) }
        waitForIo()
        assertEquals(Color.Cyan.toArgb(), pixel(100, 20))
        edit { command(Command.Undo) }
        assertEquals(initial, pixel(100, 20))
    }

    @Test
    fun filterLayerPreviewAndCommitUseTheSameSettledDocument() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        edit {
            state.color = Color(0xff335566)
            down(3f, 4f, 1f, StudioTool.Fill)
            up()
        }
        val initial = state.document
        val partial = LayerAdjustment.Invert.encode(listOf(50))
        event { controller.openLayerFilter(LayerEdit.Node(0, NodeAction.AddAdjustment, partial, "Invert")) }
        waitForIo()
        val created = state.document
        val beforeEdit = pixel(3, 4)
        assertNotEquals(0xff335566.toInt(), beforeEdit)
        assertEquals(2, created.layers.size)
        assertEquals(partial, created.current?.node?.argument)
        event { controller.modal = null }
        assertEquals(created, state.document)
        event { controller.openLayerFilter(LayerEdit.Node(created.active, NodeAction.SetAdjustment)) }
        waitForIo()
        val editor = assertIs<Modal.FilterLayer>(controller.modal)
        val plan = LayerEdit.Node(editor.index, NodeAction.SetAdjustment, LayerAdjustment.Invert.encode())
        event {
            editor.preview.request(LayerFilterPreview(plan, true))
            editor.preview.request(LayerFilterPreview(plan, false))
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            var ready = false
            event { ready = !editor.preview.rendering || session.error != null }
            if (ready) break
            Thread.sleep(5)
        }
        assertNull(session.error)
        val result = assertNotNull(editor.preview.image).toPixelMap()[3, 4].toArgb()
        assertEquals(0xffccaa99.toInt(), result)
        assertEquals(beforeEdit, pixel(3, 4))
        assertEquals(created, state.document)
        event {
            controller.modal = null
            session.applyFilterLayer(editor.preview.original, plan)
        }
        waitForIo()
        assertNull(session.error)
        assertNull(editor.preview.image)
        assertEquals(result, pixel(3, 4))
        assertTrue(state.document.structured)
        assertEquals(LayerKind.Adjustment, state.document.current?.node?.kind)
        assertNull(state.document.current?.preview)
        event { session.applyFilterLayer(initial, plan.copy(value = partial)) }
        waitForIo()
        assertNotNull(session.error)
        assertEquals(PixelFilterPlan(plan.value), session.recentFilter)
        event { session.error = null }
        edit { command(Command.Undo) }
        assertEquals(beforeEdit, pixel(3, 4))
        assertEquals(partial, state.document.current?.node?.argument)
        edit { command(Command.Undo) }
        assertEquals(0xff335566.toInt(), pixel(3, 4))
        assertEquals(1, state.document.layers.size)
        edit { command(Command.Redo) }
        assertEquals(beforeEdit, pixel(3, 4))
        edit { command(Command.Redo) }
        assertEquals(result, pixel(3, 4))
    }

    @Test
    fun staleColorAdjustmentCannotModifyAReplacementLayer() {
        val old = state.document
        edit { command(Command.AddLayer) }
        event { session.adjust(old, StudioTone.threshold(128)) }
        waitForIo()
        assertNotNull(session.error)
        event { session.error = null }
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
    }

    @Test
    fun smudgeUsesLayerColorAndItsOwnParametersAndRestoresTheRegularBrush() {
        event { session.create(128, 80, transparent = true) }
        waitForIo()
        edit {
            state.presets.active = null
            state.tip = BrushTip.Round
            state.diameter = 34f
            state.color = Color.Red
            down(44.5f, 40.5f, 1f, StudioTool.Brush)
            up()
        }
        val source = IntArray(128) { pixel(it, 40) }
        val foreground = Color.Green
        edit {
            state.color = foreground
            state.opacity = 0f
            state.portableBrushFlow = 0f
            state.smudgeUseBuiltin()
            state.tool = StudioTool.Smudge
            state.diameter = 24f
            state.opacity = 1f
            state.brushFlow = 1f
            down(44.5f, 40.5f, 1f, StudioTool.Smudge)
            move(88.5f, 40.5f, 1f)
            up()
        }
        val bent = IntArray(128) { pixel(it, 40) }
        assertTrue((62..93).any { bent[it] ushr 24 > source[it] ushr 24 })
        assertTrue(bent.all { (it and 0x00ff00) == 0 })
        assertEquals(foreground, state.color)
        edit { command(Command.Undo) }
        assertContentEquals(source, IntArray(128) { pixel(it, 40) })
        edit { command(Command.Redo) }
        assertContentEquals(bent, IntArray(128) { pixel(it, 40) })
        event { state.tool = StudioTool.Brush }
        assertEquals(34f, state.diameter)
        assertEquals(0f, state.opacity)
        assertEquals(0f, state.brushFlow)
    }

    @Test
    fun portableFlowIsCapturedAtPenDownAndAppliesOnlyToThatStroke() {
        if (state.kritaAvailable) return
        edit {
            state.diameter = 12f
            state.opacity = .5f
            state.brushFlow = 0f
            down(32.5f, 36.5f, 1f, StudioTool.Brush)
            up()
        }
        assertFalse(state.document.canUndo)
        edit {
            state.brushFlow = .5f
            down(32.5f, 36.5f, 1f, StudioTool.Brush)
            state.brushFlow = 1f
            up()
        }
        assertEquals(64, pixel(32, 36) ushr 24)
        edit {
            down(62.5f, 36.5f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(128, pixel(62, 36) ushr 24)
    }

    private fun splitBrushSurface(): RasterSurface {
        val image = BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB)
        val source = directory.resolve("split.png")
        for (y in 0..1) {
            image.setRGB(0, y, -1)
            image.setRGB(1, y, 0xff000000.toInt())
        }
        assertTrue(ImageIO.write(image, "png", source))
        val assets = preferences.brushAssets
        val pattern = assets.patterns.install(source)
        val tip = assets.tips.install(source)
        return RasterSurface(
            texture = true, pattern = pattern.filename, strength = 1f, masking = true, maskTip = tip.filename,
        )
    }

    @Test
    fun rasterTextureAndSecondaryTipAreCapturedBeforeTheEngineReceivesTheStroke() {
        if (state.kritaAvailable) return
        val config = splitBrushSurface()
        edit {
            state.diameter = 32f
            state.opacity = 1f
            state.rasterSurface = config
            down(64f, 64f, 1f, StudioTool.Brush)
            state.rasterSurface = RasterSurface()
            up()
        }
        assertEquals(0, pixel(54, 64) ushr 24)
        assertEquals(8, pixel(56, 64) ushr 24) // Bilinear ramp starts half a texel before the split.
        assertEquals(255, pixel(72, 64) ushr 24)
        assertEquals(0, pixel(73, 64) ushr 24)
        edit { command(Command.Undo) }
        assertEquals(0, pixel(72, 64) ushr 24)
        edit {
            down(64f, 64f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(255, pixel(56, 64) ushr 24)
        assertEquals(255, pixel(73, 64) ushr 24)
    }

    @Test
    fun selectedAndTemporaryEraserUseTheirOwnSizeFlowAndSurfaceWithoutChangingTheBrush() {
        if (state.kritaAvailable) return
        val split = splitBrushSurface()
        edit {
            state.diameter = 64f
            state.color = Color.Red
            down(64f, 64f, 1f, StudioTool.Brush)
            up()
        }
        val red = Color.Red.toArgb()
        event {
            state.diameter = 32f
            state.rasterSurface = split
            state.eraserUseBuiltin()
            state.tool = StudioTool.Eraser
            state.diameter = 24f
            state.opacity = .5f
            state.brushFlow = .5f
            state.tool = StudioTool.Brush
        }
        for (temporary in listOf(true, false)) {
            edit {
                if (!temporary) state.tool = StudioTool.Eraser
                down(64f, 64f, 1f, StudioTool.Eraser, isStylus = temporary)
                up()
            }
            assertEquals(if (temporary) StudioTool.Brush else StudioTool.Eraser, state.tool)
            // Both sides of the independent round dab erase at half opacity and half flow.
            assertEquals(191, pixel(56, 64) ushr 24)
            assertEquals(191, pixel(72, 64) ushr 24)
            assertEquals(red, pixel(77, 64))
            edit { command(Command.Undo) }
            assertEquals(red, pixel(56, 64))
            assertEquals(red, pixel(72, 64))
        }
        edit {
            state.tool = StudioTool.Brush
            assertEquals(32f, state.diameter)
            assertEquals(1f, state.opacity)
            assertEquals(1f, state.brushFlow)
            assertEquals(split, state.rasterSurface)
            state.toggleBrushEraseMode()
            down(64f, 64f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(247, pixel(56, 64) ushr 24)
        assertEquals(0, pixel(72, 64))
        edit { command(Command.Undo) }
        edit {
            state.rasterSurface = RasterSurface()
            state.tool = StudioTool.Eraser
            state.diameter = 32f
            state.opacity = 1f
            state.brushFlow = 1f
            state.activeRasterSurface = split
            down(64f, 64f, 1f, StudioTool.Eraser)
            up()
        }
        assertEquals(247, pixel(56, 64) ushr 24)
        assertEquals(0, pixel(72, 64))
        edit { command(Command.Undo) }
        assertEquals(red, pixel(72, 64))
    }

    @Test
    fun canvasBrushLimitIsCapturedOnPressForPenAndEraserAndIsNeverBakedIntoTheDocument() {
        event {
            state.diameter = 130f
            state.eraserUseBuiltin()
            state.eraser.diameter = 156f
            session.create(160, 112, transparent = true)
        }
        waitForIo()
        assertEquals(80f, state.diameter)
        edit {
            down(80f, 56f, .5f, StudioTool.Brush)
            state.brushSizeScalesWithCanvas = false
            up()
        }
        // At half pressure the round tip has a radius of 23 px (40 * .575).
        assertTrue(pixel(96, 56) ushr 24 > 80)
        assertEquals(0, pixel(108, 56))
        assertEquals(130f, state.diameter)
        edit {
            down(80f, 56f, 1f, StudioTool.Brush)
            up()
        }
        val painted = state.document
        event { state.brushSizeScalesWithCanvas = true }
        assertSame(painted, state.document)
        assertEquals(80f, state.diameterFor(StudioTool.Eraser))
        assertEquals(state.ink, pixel(130, 56))
        edit {
            down(80f, 56f, 1f, StudioTool.Eraser)
            up()
        }
        assertEquals(0, pixel(115, 56))
        assertEquals(state.ink, pixel(130, 56))
        repeat(3) { edit { command(Command.Undo) } }
        assertFalse(state.document.modified)
        event { session.create(640, 480, transparent = true) }
        waitForIo()
        assertNull(session.error)
        assertEquals(130f, state.diameter)
        assertEquals(156f, state.diameterFor(StudioTool.Eraser))
        assertFalse(state.document.modified)
    }

    private fun waitForPreview(ready: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            var done = false
            event { done = ready() }
            if (done) return
            Thread.sleep(5)
        }
        fail("Preview did not settle")
    }

    @Test
    fun airbrushAndScratchpadFreezeTheSameSecondaryInkUntilTheNextPress() {
        if (!state.kritaAvailable) return
        event { state.presets.select("Basic_circle.kpp") }
        waitForIo()
        assertNull(session.error)
        edit {
            val preset = assertNotNull(state.activePreset)
            state.presets.active = preset.copy(
                flow = 1f,
                dynamics = PresetDynamics.restore("mask=-1\n@SecondaryMix=1\n@Airbrush=1\n@AirbrushRate=60"),
            )
            state.diameter = 24f
            state.opacity = 1f
            state.color = Color.Red
            state.previousColor = Color.Yellow
            state.secondaryColor = Color.Blue
            down(30f, 32f, 1f, StudioTool.Brush, 10L)
            state.secondaryColor = Color.Green
            move(64f, 32f, 1f, 80L)
            up()
        }
        assertEquals(Color.Blue.toArgb(), pixel(30, 32))
        assertEquals(Color.Blue.toArgb(), pixel(48, 32))
        edit {
            down(30f, 90f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(Color.Green.toArgb(), pixel(30, 90))
        val before = state.document
        lateinit var pad: DesktopScratchpad
        val pos = Offset(30f, 32f)
        val point = PointerInputChange(
            PointerId(1L), 10L, pos, true, 1f, 0L, pos, false, false, PointerType.Mouse,
        )
        event {
            pad = session.brushPreview()
            state.secondaryColor = Color.Blue
            assertTrue(pad.begin(point, IntSize(128, 64), state.color, 1f, pressure = 1f))
            state.secondaryColor = Color.Green
            pad.finish(cancel = false)
        }
        try {
            waitForPreview { pad.canUndo }
            event { assertEquals(pixel(30, 32), assertNotNull(pad.image).toPixelMap()[30, 32].toArgb()) }
            assertSame(before, state.document)
        } finally {
            event { pad.dispose() }
        }
        edit {
            state.secondaryColor = Color.White
            down(30f, 150f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(Color.White.toArgb(), pixel(30, 150))
        assertEquals(Color.Blue.toArgb(), pixel(30, 32))
        assertEquals(Color.Green.toArgb(), pixel(30, 90))
    }

    @Test
    fun importedTipIsCapturedBeforeScratchpadWorkIsQueued() {
        val tip = ImportedTip("Half", 2, 2, byteArrayOf(-1, 0, -1, 0), 1f, 90f)
        val batch = StampImport.prepare(listOf(tip))
        lateinit var pad: DesktopScratchpad
        event {
            state.diameter = 88f
            session.create(64, 64, transparent = true)
        }
        waitForIo()
        val before = state.document
        val position = Offset(48f, 48f)
        val point = PointerInputChange(
            PointerId(1L), 10L, position, true, 1f, 0L, position, false, false, PointerType.Mouse,
        )
        event {
            assertTrue(preferences.stampStore.install(state.stamps, batch))
            assertEquals(32f, state.diameter)
            state.opacity = 1f
            pad = session.brushPreview()
            assertTrue(pad.begin(point, IntSize(96, 96), Color.Red, 1f, pressure = 1f))
            state.stamps.select(null)
            pad.finish(cancel = false)
        }
        try {
            waitForPreview { pad.canUndo }
            event {
                val pixels = assertNotNull(pad.image).toPixelMap()
                assertTrue(pixels[48, 40].alpha > .8f)
                // Use the document's effective diameter, independent of the pad's own bounds.
                assertTrue(pixels[48, 28].alpha < .2f)
                assertTrue(pixels[48, 56].alpha < .2f)
                pad.undo()
            }
            waitForPreview { !pad.hasInk && !pad.canUndo }
            assertEquals(before, state.document)
            assertNull(session.error)
        } finally {
            event { pad.dispose() }
        }
    }

    @Test
    fun brushEraseModeUsesTheCurrentBrushAndFreezesTheModeForOneUndoableStroke() {
        edit {
            state.color = Color.Red
            state.diameter = 64f
            down(80f, 60f, 1f, StudioTool.Brush)
            up()
        }
        val priorColors = state.palettes.recent
        edit {
            state.color = Color.Blue
            state.diameter = 20f
            state.opacity = .5f
            state.toggleBrushEraseMode()
            assertTrue(state.brushEraseMode)
            down(80f, 60f, 1f, StudioTool.Brush)
            state.toggleBrushEraseMode()
            up()
        }
        val erased = pixel(80, 60)
        assertTrue(erased ushr 24 in 126..129)
        assertEquals(0xff0000, erased and 0xffffff)
        assertEquals(Color.Red.toArgb(), pixel(102, 60))
        assertEquals(priorColors, state.palettes.recent)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(20f, state.diameter)
        assertEquals(.5f, state.opacity)
        assertFalse(state.brushEraseMode)
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(80, 60))
        edit { command(Command.Redo) }
        assertEquals(erased, pixel(80, 60))
        edit {
            state.opacity = 1f
            down(80f, 60f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(Color.Blue.toArgb(), pixel(80, 60))
    }

    @Test
    fun brushEraseModeKeepsTheStampMaskAndRejectsAlphaLockedTargets() {
        val tip = ImportedTip("Half", 2, 2, byteArrayOf(-1, 0, -1, 0), 1f, 0f)
        edit {
            state.color = Color.Red
            state.diameter = 64f
            down(100f, 80f, 1f, StudioTool.Brush)
            up()
        }
        edit {
            assertTrue(preferences.stampStore.install(state.stamps, StampImport.prepare(listOf(tip))))
            state.diameter = 32f
            state.toggleBrushEraseMode()
            down(100f, 80f, 1f, StudioTool.Brush)
            up()
        }
        assertTrue(pixel(92, 80) ushr 24 < 40)
        assertTrue(pixel(108, 80) ushr 24 > 220)
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(92, 80))
        edit {
            state.eraserUseBuiltin()
            state.eraser.diameter = 32f
            down(100f, 80f, 1f, StudioTool.Eraser)
            up()
        }
        assertEquals(0, pixel(92, 80))
        assertEquals(0, pixel(108, 80))
        assertEquals(StudioTool.Brush, state.tool)
        assertTrue(state.brushEraseMode)
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(108, 80))
        edit { layer(LayerEdit.AlphaLock(0, true)) }
        val locked = state.document
        edit {
            assertTrue(state.brushEraseMode)
            down(100f, 80f, 1f, StudioTool.Brush)
            assertFalse(drawing)
            up()
        }
        assertEquals(locked, state.document)
        assertEquals(Color.Red.toArgb(), pixel(92, 80))
        event { state.tool = StudioTool.Hand }
        assertFalse(state.brushEraseMode)
    }

    @Test
    fun stampSelectionIsCapturedOnPressAndWorksWithEraserUndoAndMirror() {
        val tip = ImportedTip("Half", 2, 2, byteArrayOf(-1, 0, -1, 0), 1f, 0f)
        val batch = StampImport.prepare(listOf(tip))
        edit {
            assertTrue(preferences.stampStore.install(state.stamps, batch))
            state.diameter = 32f
            state.guides = StudioGuides(DrawingGuideConfig(mode = GuideMode.SYMMETRY, assistedDrawing = true))
            down(100f, 80f, 1f, StudioTool.Brush)
            state.stamps.select(null)
            up()
        }
        assertTrue(pixel(92, 80) ushr 24 > 200)
        assertTrue(pixel(108, 80) ushr 24 < 32)
        assertEquals(pixel(92, 80), pixel(957, 80))
        val painted = pixel(92, 80)
        edit {
            assertTrue(state.stamps.select(batch.entries.single().id))
            state.toggleBrushEraseMode()
            down(100f, 80f, 1f, StudioTool.Brush)
            up()
        }
        assertTrue(pixel(92, 80) ushr 24 < 40)
        edit { command(Command.Undo) }
        assertEquals(painted, pixel(92, 80))
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
    }

    @Test
    fun fingerOnlyPressureKeepsRealPenPixelsIncludingLaterFullPressureStrokes() {
        edit {
            state.diameter = 40f
            state.speedPressureInfluence = 1f
            down(55f, 90f, .55f, StudioTool.Brush, 20L, isStylus = true)
            up()
            state.speedPressure = true
            down(125f, 90f, 1f, StudioTool.Brush, 120L, isStylus = true)
            up()
            down(195f, 90f, 1f, StudioTool.Brush, 220L)
            up()
            state.speedPressureFingerOnly = false
            down(265f, 90f, 1f, StudioTool.Brush, 320L, isStylus = true)
            up()
        }
        assertEquals(state.ink, pixel(125, 101))
        assertEquals(0, pixel(195, 101))
        assertEquals(0, pixel(265, 101))
        assertEquals(pixel(195, 90), pixel(265, 90))
        assertTrue(pixel(265, 90) ushr 24 in 130..140)
    }

    @Test
    fun speedPressureAffectsTheFirstDabAndRemainsFrozenUntilRelease() {
        edit {
            state.diameter = 40f
            state.speedPressure = true
            state.speedPressureInfluence = 1f
            down(60f, 90f, 1f, StudioTool.Brush, 100L)
            state.speedPressure = false
            repeat(20) { move(75f + it * 15f, 90f, 1f, 108L + it * 8L) }
            up()
        }
        assertTrue(pixel(60, 90) ushr 24 in 130..140)
        assertEquals(0, pixel(60, 101))
        assertTrue(pixel(350, 90) ushr 24 in 80..115)
        edit {
            down(60f, 175f, 1f, StudioTool.Brush, 500L)
            up()
        }
        assertEquals(state.ink, pixel(60, 186))
    }

    @Test
    fun symmetryIsFrozenAtPressAndUsesOneUndoEvenWhenCrossingMultipleTiles() {
        edit {
            state.guides = StudioGuides(DrawingGuideConfig(mode = GuideMode.SYMMETRY, assistedDrawing = true))
            down(100f, 80f, 1f, StudioTool.Brush)
            state.guides = StudioGuides()
            move(106f, 140f, 1f)
            up()
        }
        assertEquals(state.ink, pixel(100, 80))
        assertEquals(state.ink, pixel(949, 80))
        assertEquals(state.ink, pixel(943, 140))
        assertEquals(0, pixel(510, 100))
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        assertEquals(0, pixel(949, 80))
    }

    private fun DesktopSession.rectangleDraft() {
        state.tool = StudioTool.Rectangle
        state.color = Color.Red
        state.shapeOptions = ShapeOptions(fillMode = com.reverie.paint.model.ShapeFillMode.FILL)
        down(90f, 60f, 1f, state.tool)
        move(290f, 210f, 1f)
        up()
        assertTrue(state.shape.active)
        assertFalse(drawing)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun shapeDraftOnlyCommitsOnConfirmationAndUsesTheFinalStyleAcrossSymmetryBranches() {
        edit {
            state.guides = StudioGuides(DrawingGuideConfig(mode = GuideMode.SYMMETRY, assistedDrawing = true))
            rectangleDraft()
            assertFalse(state.document.modified)
            assertEquals(0, pixel(190, 120))
            state.color = Color.Blue
            state.brushOpacity = .5f
            assertTrue(controller.key(KeyEvent(Key.Enter, KeyEventType.KeyDown)))
            assertFalse(state.shape.active)
            state.color = Color.Green
        }
        assertEquals(0x7f0000ff, pixel(190, 120))
        assertEquals(0x7f0000ff, pixel(859, 120))
        assertEquals(0, pixel(430, 120))
        edit { command(Command.Undo) }
        assertEquals(0, pixel(190, 120))
        assertEquals(0, pixel(859, 120))
        assertFalse(state.document.canUndo)
        edit {
            rectangleDraft()
            assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
        }
        assertFalse(state.document.modified)
        assertFalse(state.shape.active)
        assertTrue(state.document.canRedo)
    }

    @Test
    fun shapeCloseDuringHandleDragFinishesTheCurrentGeometryBeforeCheckingForUnsavedEdits() {
        event {
            session.rectangleDraft()
            session.down(190f, 135f, 1f, state.tool)
            session.move(510f, 135f, 1f)
            assertTrue(session.drawing)
            controller.execute(Command.Close)
        }
        waitForIo()
        assertNull(session.error)
        assertIs<Modal.Unsaved>(controller.modal)
        assertFalse(session.drawing)
        assertFalse(state.shape.active)
        assertEquals(0, pixel(190, 135))
        assertEquals(Color.Red.toArgb(), pixel(510, 135))
        assertEquals(1L, closed.count)
    }

    @Test
    fun shapeDuplicateLeavesAMovableCopyAndToolChangeCommitsItSeparately() {
        edit {
            rectangleDraft()
            state.duplicateShape()
            assertTrue(state.shape.active)
            assertTrue(state.shape.centeredCopy)
            down(190f, 135f, 1f, state.tool)
            move(510f, 135f, 1f)
            up()
            state.color = Color.Blue
            state.tool = StudioTool.Brush
            assertFalse(state.shape.active)
        }
        assertEquals(Color.Red.toArgb(), pixel(190, 135))
        assertEquals(Color.Blue.toArgb(), pixel(510, 135))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(190, 135))
        assertEquals(0, pixel(510, 135))
        edit { command(Command.Undo) }
        assertFalse(state.document.canUndo)
    }

    @Test
    fun shapeNodeEditingKeepsHistoryCleanAndSavingCommitsOnePolygon() {
        val file = File(directory, "polygon.ora")
        event {
            state.tool = StudioTool.Polygon
            state.shapeOptions = ShapeOptions(fillMode = com.reverie.paint.model.ShapeFillMode.FILL)
            state.color = Color.Red
            fun vertex(x: Float, y: Float) {
                session.down(x, y, 1f, state.tool)
                session.up()
            }
            vertex(80f, 80f)
            vertex(330f, 80f)
            vertex(330f, 380f)
            assertEquals(3, state.shape.nodes.size)
            controller.execute(Command.Undo)
            assertEquals(2, state.shape.nodes.size)
            assertFalse(state.document.canUndo)
            vertex(330f, 380f)
            session.save(file)
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.shape.active)
        assertFalse(state.document.modified)
        assertEquals(Color.Red.toArgb(), pixel(255, 150))
        assertEquals(0, pixel(100, 330))
        edit { command(Command.Undo) }
        assertFalse(state.document.canUndo)
        event { session.open(file) }
        waitForIo()
        assertNull(session.error)
        assertEquals(Color.Red.toArgb(), pixel(255, 150))
    }

    @Test
    fun shapeToolFreezesPropertiesOnPressWithoutChangingTheBrush() {
        val settings = ShapeOptions(
            fillMode = com.reverie.paint.model.ShapeFillMode.FILL,
            strokeWidth = 2f, keepAspect = true, fromCenter = true, cornerRadius = 8f,
        )
        edit {
            state.diameter = 49f
            state.shapeOptions = settings
            down(80f, 100f, 1f, StudioTool.RoundedRectangle)
            state.shapeOptions = ShapeOptions()
            move(74f, 112f, .25f)
            up()
        }
        assertEquals(49f, state.diameter)
        assertEquals(state.ink, pixel(80, 100))
        assertEquals(state.ink, pixel(91, 100))
        assertEquals(0, pixel(91, 111))
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        edit {
            state.shapeOptions = settings
            down(120f, 80f, 1f, StudioTool.Line)
            move(150f, 80f, 1f)
            up()
        }
        assertEquals(state.ink, pixel(92, 80))
        assertEquals(0, pixel(120, 82))
        edit {
            down(240f, 240f, 1f, StudioTool.Star)
            move(240f, 180f, 1f)
            up()
        }
        assertEquals(state.ink, pixel(240, 192))
        assertEquals(0, pixel(240, 288))
    }

    @Test
    fun assistanceUsesInitialDirectionAndDoesNotAlterTheNextStroke() {
        edit {
            state.guides = StudioGuides(DrawingGuideConfig(mode = GuideMode.GRID_2D, assistedDrawing = true))
            state.diameter = 4f
            down(110f, 80f, 1f, StudioTool.Line)
            move(130f, 81f, 1f)
            move(240f, 120f, 1f)
            up()
        }
        assertEquals(state.ink, pixel(238, 80))
        assertEquals(0, pixel(238, 119))
        edit {
            state.guides = StudioGuides()
            down(110f, 80f, 1f, StudioTool.Line)
            move(240f, 120f, 1f)
            up()
        }
        assertEquals(state.ink, pixel(238, 119))
    }

    @Test
    fun onionDrawingSurvivesTilesUndoAndExportWithoutEditingVisibleLayers() {
        edit {
            state.color = Color.Blue
            down(512f, 64f, 1f, StudioTool.Brush)
            up()
            command(Command.AddLayer)
        }
        val project = directory.resolve("frame.ora")
        event { session.save(project) }
        waitForIo()
        val before = state.document
        assertFalse(before.modified)
        val view = FrameDisplay(FrameMode.ONION, onion = OnionSettings(opacity = 255, tint = 100))
        event { session.showFrames(view) }
        waitForIo()
        assertNull(session.error)
        assertSame(before, state.document)
        val past = 0xffe0555a.toInt()
        assertEquals(past, pixel(511, 64))
        assertEquals(past, pixel(512, 64))
        edit {
            state.color = Color.Green
            down(512f, 64f, 1f, StudioTool.Picker)
            up()
        }
        assertEquals(Color.Green, state.color)
        edit {
            down(512f, 64f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(Color.Green.toArgb(), pixel(512, 64))
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        assertEquals(past, pixel(512, 64))
        val png = directory.resolve("still.png")
        event { session.save(png, export = true) }
        waitForIo()
        assertEquals(Color.Blue.toArgb(), ImageIO.read(png).getRGB(512, 64))
        assertEquals(past, pixel(512, 64))
        edit { controller.execute(Command.PreviousFrame) }
        assertEquals(0, state.document.active)
        assertEquals(Color.Blue.toArgb(), pixel(512, 64))
        edit { controller.execute(Command.NextFrame) }
        assertEquals(past, pixel(512, 64))
        event { session.showFrames(view.copy(mode = FrameMode.CURRENT)) }
        waitForIo()
        assertEquals(0, pixel(512, 64))
        assertTrue(state.document.layers.all { it.visible })
        event { session.open(project) }
        waitForIo()
        assertNull(session.error)
        assertEquals(FrameMode.ALL, state.flipbook.display.mode)
        assertEquals(Color.Blue.toArgb(), pixel(512, 64))
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun flipbookKeysSkipPaperAndKeepPreviewIndependentOfThePaintLayer() {
        edit { command(Command.AddLayer) }
        edit { command(Command.AddLayer) }
        event {
            state.shortcuts = StudioShortcuts.decode("anim_first\tF2\nanim_last\tF3\nanim_play_pause\tF4\nanim_loop\tF5")
            session.showFrames(FrameDisplay(FrameMode.CURRENT, pin = true))
        }
        waitForIo()
        // Selecting a layer is non-exclusive. Drain the worker before reading the published frame.
        fun seek(key: Key) = edit {
            assertTrue(controller.key(KeyEvent(key, KeyEventType.KeyDown)))
            controller.key(KeyEvent(key, KeyEventType.KeyUp))
        }
        seek(Key.F2)
        assertEquals(1, state.document.active)
        seek(Key.F3)
        assertEquals(2, state.document.active)
        val before = state.document
        val mode = state.flipbook.mode
        pressEditorKey(Key.F5)
        assertEquals(mode.nextMode(), state.flipbook.mode)
        pressEditorKey(Key.F4)
        val preview = assertIs<Modal.Preview>(controller.modal).book
        assertEquals(FrameSequence(listOf(1, 2), 0), preview.sequence)
        assertEquals(2, preview.frames.size)
        event {
            assertFalse(controller.key(KeyEvent(Key.F2, KeyEventType.KeyDown)))
            controller.modal = null
        }
        assertSame(before, state.document)
    }

    @Test
    fun flipbookSnapshotsSurviveFurtherRenderingAndExportWithoutMutatingThePainting() {
        edit {
            state.color = Color.Red
            down(280f, 290f, 1f, StudioTool.Brush)
            up()
            command(Command.AddLayer)
        }
        edit {
            state.color = Color.Blue
            down(280f, 290f, 1f, StudioTool.Brush)
            up()
        }
        val before = state.document
        event { controller.execute(Command.Animation) }
        waitForIo()
        assertNull(session.error)
        val preview = assertIs<Modal.Preview>(controller.modal).book
        assertEquals(2, preview.frames.size)
        val x = 280 * preview.frames.first().width / before.width
        val y = preview.frames.first().height / 2
        assertEquals(Color.Red.toArgb(), preview.frames[0].toPixelMap()[x, y].toArgb())
        assertEquals(Color.Blue.toArgb(), preview.frames[1].toPixelMap()[x, y].toArgb())
        val archive = File(directory, "sequence.zip")
        event {
            controller.modal = null
            session.writeFrames(archive, preview)
        }
        waitForIo()
        assertNull(session.error)
        java.util.zip.ZipFile(archive).use { zip ->
            assertEquals(2, zip.size())
            val first = zip.getInputStream(zip.getEntry("0001.png")).use { ImageIO.read(it) }
            assertEquals(before.width, first.width)
            assertEquals(Color.Red.toArgb(), first.getRGB(280, 290))
        }
        assertSame(before, state.document)
        assertNull(session.target)
        assertEquals(Color.Blue.toArgb(), pixel(280, 290))
        edit { controller.execute(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(280, 290))
    }

    @Test
    fun importLayerFitsOrClipsWithoutChangingTheSaveTarget() {
        val project = File(directory, "layers.ora")
        val photo = File(directory, "image 帧.png")
        val red = Color.Red.toArgb()
        val green = Color.Green.toArgb()
        val pixels = BufferedImage(1500, 64, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            pixels.setRGB(x, y, if (x < 125) red else green)
        }
        ImageIO.write(pixels, "png", photo)
        event { session.save(project) }
        waitForIo()
        val stack = state.document.layers
        event { session.importLayer(photo, fit = true) }
        waitForIo()
        assertNull(session.error)
        assertTrue(state.document.modified)
        assertEquals(project, session.target)
        assertEquals("image 帧", state.document.current?.name)
        assertEquals(stack.size + 1, state.document.layers.size)
        assertEquals(red, pixel(0, 290))
        assertEquals(green, pixel(1049, 290))
        assertEquals(0, pixel(512, 261))
        edit { controller.execute(Command.Undo) }
        assertFalse(state.document.modified)
        assertEquals(stack.size, state.document.layers.size)
        event { session.importLayer(photo, fit = false) }
        waitForIo()
        assertNull(session.error)
        assertEquals(green, pixel(0, 290))
        assertEquals(green, pixel(512, 261))
        val before = state.document
        photo.writeText("damaged")
        event { session.importLayer(photo, fit = true) }
        waitForIo()
        assertNotNull(session.error)
        assertSame(before, state.document)
        assertEquals(project, session.target)
    }

    @Test
    fun canvasKeysChooseResizeSemanticsAndViewKeysPreserveUncommittedShapes() {
        event {
            state.shortcuts = StudioShortcuts.decode(
                "canvas_adjust\tF2\ncanvas_resize\tF3\ntoggle_pixel_grid\tF4\ntoggle_view_lock\tF5\nguide_show\tF6",
            )
        }
        pressEditorKey(Key.F2)
        assertTrue(assertIs<Modal.Size>(controller.modal).canvas)
        event { controller.modal = null }
        pressEditorKey(Key.F3)
        assertFalse(assertIs<Modal.Size>(controller.modal).canvas)
        event {
            controller.modal = null
            session.rectangleDraft()
        }
        val grid = state.appearance.pixelGridEnabled
        val locked = state.viewport.locked
        val lines = state.guides.linesVisible
        pressEditorKey(Key.F4)
        pressEditorKey(Key.F5)
        pressEditorKey(Key.F6)
        assertEquals(!grid, state.appearance.pixelGridEnabled)
        assertEquals(!locked, state.viewport.locked)
        assertEquals(!lines, state.guides.linesVisible)
        assertTrue(state.shape.active)
        assertFalse(state.document.modified)
        event { state.cancelShape() }
    }

    @Test
    fun guideKeysKeepMirroredDrawingWhenLinesAreHiddenAndUndoBothSides() {
        event {
            state.shortcuts = StudioShortcuts.decode(
                "guide_symmetry\tF3\nguide_show\tF4\nguide_perspective\tF5\npanel_drawing_guide\tF6\n" +
                    "guide_assist\tF2\nguide_close_panel\tF7",
            )
            state.guides = StudioGuides(
                DrawingGuideConfig(mode = GuideMode.GRID_2D, perspective3d = true),
                linesVisible = false,
            )
        }
        pressEditorKey(Key.F3)
        assertTrue(state.guidePanelOpen)
        assertTrue(state.guides.linesVisible)
        assertEquals(GuideMode.SYMMETRY, state.guides.config.mode)
        pressEditorKey(Key.F4)
        pressEditorKey(Key.F7)
        pressEditorKey(Key.F7)
        assertFalse(state.guidePanelOpen)
        assertFalse(state.guides.config.assistedDrawing)
        pressEditorKey(Key.F2)
        assertFalse(state.guidePanelOpen)
        assertFalse(state.guides.linesVisible)
        assertTrue(state.guides.config.assistedDrawing)
        pressEditorKey(Key.F6)
        assertTrue(state.guidePanelOpen)
        pressEditorKey(Key.F6)
        assertFalse(state.guidePanelOpen)
        edit {
            down(100f, 80f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(state.ink, pixel(100, 80))
        assertEquals(state.ink, pixel(949, 80))
        edit { command(Command.Undo) }
        assertEquals(0, pixel(100, 80))
        assertEquals(0, pixel(949, 80))
        pressEditorKey(Key.F5)
        assertTrue(state.guidePanelOpen)
        assertTrue(state.guides.linesVisible)
        assertEquals(GuideMode.PERSPECTIVE, state.guides.config.mode)
        assertFalse(state.guides.config.assistedDrawing)
        pressEditorKey(Key.F2)
        assertFalse(state.guides.config.assistedDrawing)
        assertTrue(state.guidePanelOpen)
        assertFalse(state.document.modified)
    }

    @Test
    fun resizeWaitsForQueuedEditsAndRefreshesTilesAcrossUndo() {
        edit {
            down(42f, 12f, 1f, StudioTool.Brush)
            up()
        }
        event { controller.execute(Command.ResizeImage) }
        waitForIo()
        assertFalse(assertIs<Modal.Size>(controller.modal).canvas)
        event {
            controller.modal = null
            session.resize(Resize.Image(2100, 1160, true))
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(2100, state.document.width)
        assertEquals(15, session.frame.size)
        assertEquals(state.ink, pixel(84, 24))
        event { controller.execute(Command.ResizeCanvas) }
        waitForIo()
        assertTrue(assertIs<Modal.Size>(controller.modal).canvas)
        event {
            controller.modal = null
            session.resize(Resize.Canvas(712, 130, 500, 20))
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(2, session.frame.size)
        assertEquals(0, pixel(84, 24))
        assertEquals(state.ink, pixel(584, 44))
        edit { controller.execute(Command.Undo) }
        assertEquals(15, session.frame.size)
        assertEquals(state.ink, pixel(84, 24))
        edit { controller.execute(Command.Undo) }
        assertEquals(6, session.frame.size)
        assertEquals(state.ink, pixel(42, 12))
        edit { controller.execute(Command.Redo) }
        assertEquals(2100, state.document.width)
        assertEquals(state.ink, pixel(84, 24))
    }

    private fun documentIo(block: DesktopSession.() -> Unit) {
        event { session.block() }
        waitForIo()
        assertNull(session.error)
    }

    @Test
    fun referencePreviewSamplesOnlyPublishedOpaqueCanvasPixelsAcrossTiles() {
        event {
            assertNull(state.referenceCanvasColorAt(1, 3))
        }
        documentIo { create(1050, 580) }
        event {
            for (x in listOf(0, 511, 512, 1023, 1024, 1049)) {
                assertEquals(Color.White, state.referenceCanvasColorAt(x, 579))
            }
            assertNull(state.referenceCanvasColorAt(-1, 0))
            assertNull(state.referenceCanvasColorAt(0, 580))
            assertNull(state.referenceCanvasColorAt(1050, 579))
        }
        documentIo { returnHome() }
        assertNull(state.referenceCanvasColorAt(1, 3))
    }

    @Test
    fun referenceAlbumDefersCommitUntilConfirmationAndKeepsOrderAcrossRestart() {
        val first = directory.resolve("one.png")
        val second = directory.resolve("two.png")
        val project = directory.resolve("album.ora")
        for ((i, file) in listOf(first, second).withIndex()) {
            val image = BufferedImage(9 + i, 4, BufferedImage.TYPE_INT_ARGB)
            image.setRGB(0, 0, if (i == 0) Color.Red.toArgb() else Color.Blue.toArgb())
            ImageIO.write(image, "png", file)
        }
        val original = ImageBitmap(3, 3)
        event {
            state.reference.install("old.png", original)
            controller.execute(Command.Reference)
            val album = assertIs<Modal.ReferenceAlbum>(controller.modal)
            controller.addReferenceFiles(album, emptyList()) { listOf(first, second) }
        }
        waitForIo()
        assertNull(session.error)
        assertSame(original, state.reference.image)
        val draft = assertIs<Modal.ReferenceAlbum>(controller.modal)
        assertEquals(listOf("one.png", "two.png"), draft.draft.selected.map { it.name })
        assertEquals(3, draft.draft.images.size)
        event { controller.finishAlbum(draft, draft.draft.selected.reversed()) }
        assertFalse(state.document.modified)
        assertEquals(listOf("two.png", "one.png"), state.reference.images.map { it.name })
        documentIo { save(project) }
        val bytes = project.readBytes()
        documentIo { returnHome() }
        assertTrue(first.delete())
        assertTrue(second.delete())
        documentIo { open(project) }
        assertEquals(listOf("two.png", "one.png"), state.reference.images.map { it.name })
        assertEquals(listOf(Color.Blue, Color.Red), state.reference.images.map { it.bitmap.toPixelMap()[0, 0] })
        event {
            controller.execute(Command.Reference)
            val album = assertIs<Modal.ReferenceAlbum>(controller.modal)
            controller.finishAlbum(album, album.draft.selected.takeLast(1))
        }
        documentIo { open(project) }
        assertEquals("one.png", state.reference.images.single().name)
        assertContentEquals(bytes, project.readBytes())
    }

    @Test
    fun referenceAlbumCancellationFailureAndStaleCallbacksPreserveTheActiveArtwork() {
        val original = ImageBitmap(9, 12)
        event {
            state.reference.install("old.png", original)
            controller.execute(Command.Reference)
            val album = assertIs<Modal.ReferenceAlbum>(controller.modal)
            controller.addReferenceFiles(album, emptyList()) { null }
        }
        waitForIo()
        event {
            val album = assertIs<Modal.ReferenceAlbum>(controller.modal)
            assertTrue(album.draft.selected.isEmpty())
            controller.finishAlbum(album, null)
            assertNull(controller.modal)
            assertSame(original, state.reference.image)
            val locked = Modal.ReferenceAlbum(state.reference, returnToPreview = true)
            controller.modal = locked
            controller.addReferenceFiles(locked, emptyList()) { listOf(directory.resolve("missing.png")) }
        }
        waitForIo()
        assertNotNull(session.error)
        event {
            session.error = null
            val failed = assertIs<Modal.ReferenceAlbum>(controller.modal)
            controller.finishAlbum(failed, null)
            assertSame(Modal.Reference, controller.modal)
            assertSame(original, state.reference.image)
            controller.modal = failed
            state.resetReferenceWindow()
            controller.finishAlbum(failed, failed.draft.images)
            assertNull(state.reference.image)
            assertNull(controller.modal)
        }
    }

    @Test
    fun referenceFollowsSaveAsButNotExportAndClearSurvivesReopening() {
        val first = directory.resolve("first.ora")
        val second = directory.resolve("second.ora")
        val export = directory.resolve("export.png")
        val view = ReferenceViewState(
            flipped = true, grayscale = true, tab = 1, collapsed = true, zoom = 1.3f, rotation = 8f,
            panX = 7f, panY = -8f, canvasZoom = 2f, canvasRotation = 12f, canvasPanX = 3f, canvasPanY = -4f,
        )
        event {
            state.reference.install("local.png", ImageBitmap(17, 23))
            state.restoreReferenceView(view)
        }
        documentIo { save(first) }
        documentIo { save(export, export = true) }
        assertNull(preferences.references.read(export))
        assertEquals(first, session.source)
        documentIo { save(second) }
        val archive = second.readBytes()
        event { state.reference.grayscale = false }
        documentIo { open(first) }
        assertEquals(view, session.references.capture().view)
        assertEquals("local.png", state.reference.fileName)
        assertEquals(17, state.reference.image?.width)
        documentIo { open(second) }
        assertEquals(view.copy(grayscale = false), session.references.capture().view)
        val old = state.reference
        documentIo { references.clear { assertTrue(it) } }
        assertNotSame(old, state.reference)
        assertNull(state.reference.image)
        documentIo { returnHome() }
        documentIo { open(first) }
        assertNull(state.reference.image)
        assertFalse(state.showNavigator)
        assertEquals(0L, preferences.references.cacheBytes())
        assertContentEquals(archive, second.readBytes())
    }

    @Test
    fun referenceOpenStateRestoresInRailLayoutsWithoutRearrangingStudio() {
        val file = directory.resolve("window.ora")
        val item = DockItem.REFERENCE
        event {
            state.applyStyle(StudioLayoutStyle(WorkspaceMode.ATTACHED))
            state.showPanel(item)
            state.showNavigator = true
        }
        documentIo { save(file) }
        assertTrue(assertNotNull(preferences.references.read(file)).view.open)
        documentIo { returnHome() }
        event { state.applyStyle(StudioLayoutStyle(WorkspaceMode.FLOATING)) }
        documentIo { open(file) }
        assertTrue(state.panelVisible(item))
        assertTrue(state.showNavigator)
        documentIo { returnHome() }
        val hidden = state.workspace.hide(item).copy(locked = true)
        event {
            state.applyStyle(StudioLayoutStyle(WorkspaceMode.STUDIO))
            state.workspace = hidden
        }
        documentIo { open(file) }
        assertEquals(hidden, state.workspace)
        assertFalse(state.panelVisible(item))
        assertTrue(state.showNavigator)
    }

    @Test
    fun damagedReferenceDoesNotBlockTheArtworkOrGetOverwrittenOnExit() {
        val file = directory.resolve("intact.ora")
        event { state.showNavigator = true }
        documentIo { save(file) }
        documentIo { returnHome() }
        val record = directory.resolve("project_references").listFiles()!!.single { it.extension == "ref" }
        record.writeText("broken")
        event { session.open(file) }
        waitForIo()
        assertEquals(file, session.source)
        assertEquals(1050, state.document.width)
        assertFalse(state.showNavigator)
        assertEquals(Res.string.reference_cache_failed, session.error?.title)
        event { session.error = null }
        documentIo { returnHome() }
        assertEquals("broken", record.readText())
    }

    @Test
    fun replacingTheDocumentDropsOnlyItsOwnReferenceWindow() {
        val project = directory.resolve("next.ora")
        documentIo { save(project) }
        documentIo { create(80, 120) }
        val original = state.reference
        event {
            original.install("previous.png", null)
            original.loading = true
            state.showNavigator = true
        }
        assertSame(original, state.reference)
        event { session.open(directory.resolve("missing.ora")) }
        waitForIo()
        assertNotNull(session.error)
        assertSame(original, state.reference)
        assertTrue(state.showNavigator)
        assertEquals("previous.png", original.fileName)
        event {
            session.error = null
            session.open(project)
        }
        waitForIo()
        assertNull(session.error)
        assertNotSame(original, state.reference)
        assertFalse(state.reference.loading)
        assertEquals("", state.reference.fileName)
        assertFalse(state.showNavigator)
        event {
            state.showNavigator = true
            session.create(1050, 580)
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.showNavigator)
        event {
            state.showNavigator = true
            session.returnHome()
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.showNavigator)
    }

    @Test
    fun navigatorUsesTheReferenceSlotAndHonorsLockedHiddenPanels() {
        val reference = DockItem.REFERENCE
        event {
            val hidden = state.workspace.hide(reference).copy(locked = true)
            state.workspace = hidden
            controller.execute(Command.Navigator)
            assertTrue(state.showNavigator)
            assertSame(hidden, state.workspace)
            assertSame(Modal.Reference, controller.modal)
            controller.modal = null
            state.workspace = hidden.copy(locked = false)
            controller.execute(Command.Navigator)
            assertNull(controller.modal)
            assertTrue(state.workspace.visible(reference))
            assertFalse(state.document.modified)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun escapeClosesPanelThenReturnsToBrushBeforeAskingToLeaveAModifiedCanvas() {
        val escape = DesktopEscapeKey { true }
        fun down() = escape.dispatchKeyEvent(escapeEvent(pressed = true)) ||
            controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown))
        fun up() {
            assertFalse(escape.dispatchKeyEvent(escapeEvent(pressed = false)))
            controller.key(KeyEvent(Key.Escape, KeyEventType.KeyUp))
        }
        edit {
            session.down(80f, 45f, 1f, StudioTool.Brush)
            session.move(120f, 45f, 1f)
            session.up()
        }
        event {
            assertTrue(state.document.modified)
            assertFalse(down())
            up()
            state.backKeyAction = BackKeyAction.EXIT
            state.tool = StudioTool.Fill
            state.guidePanelOpen = true
            assertTrue(down())
            up()
            assertFalse(state.guidePanelOpen)
            assertEquals(StudioTool.Fill, state.tool)
            state.editingText = true
            assertFalse(down())
            up()
            state.editingText = false
            assertFalse(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown, isCtrlPressed = true)))
            up()
            assertEquals(StudioTool.Fill, state.tool)
            assertTrue(down())
            assertEquals(StudioTool.Brush, state.tool)
            assertTrue(down()) // Auto-repeat must not skip the brush step.
            up()
        }
        waitForIo()
        assertNull(controller.modal)
        event {
            assertTrue(down())
            up()
        }
        waitForIo()
        assertIs<Modal.Unsaved>(controller.modal)
        assertFalse(exited)
        event { controller.modal = null }
        assertTrue(controller.painting)
        assertEquals(state.ink, pixel(120, 45))
    }

    @Test
    fun closeAndNewAccountForTheLastStrokeEvenBeforeItsSnapshotArrives() {
        event {
            session.down(80f, 45f, 1f, StudioTool.Brush)
            session.move(120f, 45f, 1f)
            controller.execute(Command.Close)
        }
        waitForIo()
        assertTrue(state.document.modified)
        assertEquals(state.ink, pixel(120, 45))
        assertIs<Modal.Unsaved>(controller.modal)
        assertFalse(exited)
        event {
            controller.modal = null // Cancel the close.
            controller.execute(Command.New)
        }
        waitForIo()
        assertIs<Modal.Unsaved>(controller.modal)
        event {
            val discard = (controller.modal as Modal.Unsaved).proceed
            controller.modal = null
            discard()
        }
        assertEquals(Modal.New, controller.modal)
        assertTrue(state.document.modified) // Cancelling the new document dialog is still safe.
    }

    @Test
    fun preferencesFailureAlwaysRequiresAnExplicitDecisionEvenOnRetry() {
        File(directory, "settings.properties").mkdir()
        repeat(2) {
            event {
                controller.modal = null
                controller.execute(Command.Close)
            }
            waitForIo()
            assertSame(Modal.SettingsFailure, controller.modal)
            assertFalse(exited)
        }
        event { controller.discardSettingsAndClose() }
        assertTrue(closed.await(10, TimeUnit.SECONDS))
    }

    @Test
    fun savingBeforeCloseRunsTheContinuationOnlyOnSuccess() {
        val project = File(directory, "draft.ora")
        event { session.save(project) }
        waitForIo()
        assertNull(session.error)
        event {
            session.down(60f, 50f, 1f, StudioTool.Brush)
            session.up()
            controller.execute(Command.Close)
        }
        waitForIo()
        val proceed = assertIs<Modal.Unsaved>(controller.modal).proceed
        // An externally replaced target must not be overwritten as an empty or damaged project.
        project.writeText("preserve me")
        event {
            controller.modal = null
            controller.save(done = proceed)
        }
        waitForIo()
        assertNotNull(session.error)
        assertEquals("preserve me", project.readText())
        assertTrue(state.document.modified)
        assertFalse(exited)
        assertTrue(project.delete())
        event {
            session.error = null
            controller.save(done = proceed)
        }
        assertTrue(closed.await(10, TimeUnit.SECONDS))
        assertTrue(exited)
        assertFalse(state.document.modified)
        assertTrue(project.length() > 0)
    }

    private fun waitForHistoryPosition(target: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            var settled = false
            event {
                val history = state.history.session
                settled = !history.busy && history.nextStep() == 0 && history.position == target
            }
            if (settled) return
            Thread.sleep(5)
        }
        fail("History did not settle at $target, error = ${session.error}")
    }

    @Test
    fun historySliderScrubsBothWaysAndStopsAtTheLatestTarget() {
        edit { repeat(4) { command(Command.AddLayer) } }
        assertFalse(state.history.session.visible)
        edit { controller.execute(Command.Undo) }
        val mirror = state.history.session
        assertTrue(mirror.visible)
        assertEquals(3, mirror.position)
        assertEquals(4, mirror.max)
        event {
            val scrub = assertNotNull(state.history.scrubTo)
            scrub(0)
            assertTrue(mirror.busy)
            scrub(4)
        }
        waitForHistoryPosition(4)
        assertEquals(5, state.document.layers.size)
        assertFalse(state.document.canRedo)
        event { state.history.scrubTo?.invoke(-1) }
        waitForHistoryPosition(0)
        assertEquals(1, state.document.layers.size)
        assertFalse(state.document.modified)
        assertFalse(state.document.canUndo)
        event { state.history.scrubTo?.invoke(2) }
        waitForHistoryPosition(2)
        assertEquals(3, state.document.layers.size)
        edit { layer(LayerEdit.Rename(state.document.active, "Branch")) }
        assertFalse(mirror.visible)
        assertFalse(state.document.canRedo)
        edit { command(Command.Undo) }
        assertEquals(3, mirror.max)
        assertEquals(2, mirror.position)
        assertEquals(3, state.document.layers.size)
    }

    @Test
    fun startingAPolygonDismissesHistoryAndLateSliderInputCannotRedoTheDocument() {
        edit { repeat(2) { command(Command.AddLayer) } }
        edit { controller.execute(Command.Undo) }
        val history = state.history.session
        assertTrue(history.visible)
        val previous = state.document
        event {
            val scrub = assertNotNull(state.history.scrubTo)
            session.startSelectionDraft()
            assertFalse(history.visible)
            scrub(history.max)
        }
        edit { controller.execute(Command.Undo) }
        assertSame(previous, state.document)
        assertEquals(2, state.lasso.count)
        assertEquals(Res.string.toast_undo_vertex, state.actions.message)
        assertEquals(1, history.position)
        assertFalse(history.visible)
        edit { controller.execute(Command.FinishLasso) }
        assertFalse(state.lasso.active)
        assertSame(previous, state.document)
        edit { controller.execute(Command.Undo) }
        assertFalse(state.lasso.active)
        assertTrue(history.visible)
        assertEquals(0, history.position)
        assertEquals(1, state.document.layers.size)
    }

    @Test
    fun historyDismissalStopsFurtherStepsAndANewCanvasStartsFresh() {
        edit { repeat(4) { command(Command.AddLayer) } }
        edit { command(Command.Undo) }
        val previous = state.history.session
        event {
            state.history.scrubTo?.invoke(0)
            state.history.dismiss()
        }
        waitForHistoryPosition(2)
        assertFalse(previous.visible)
        assertEquals(3, state.document.layers.size)
        event { session.create(16, 16, transparent = true) }
        waitForIo()
        assertNotSame(previous, state.history.session)
        assertFalse(state.history.session.visible)
        assertEquals(0, state.history.session.max)
        assertFalse(state.document.canUndo)
        assertFalse(state.document.canRedo)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun historyBarRequiresRepeatedKeyCommandsAndCanBeDisabledWithoutDisablingUndo() {
        fun tapUndo() = edit {
            assertTrue(controller.key(KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true)))
            controller.key(KeyEvent(Key.Z, KeyEventType.KeyUp, isCtrlPressed = true))
        }
        edit { repeat(4) { command(Command.AddLayer) } }
        tapUndo()
        assertFalse(state.history.session.visible)
        tapUndo()
        assertTrue(state.history.session.visible)
        edit {
            state.history.barEnabled = false
            controller.execute(Command.Redo)
        }
        assertFalse(state.history.session.visible)
        assertEquals(4, state.document.layers.size)
    }

    @Test
    fun undoAndRedoImmediatelyAfterPenUpAreOrderedOnTheWorker() {
        edit {
            down(80f, 65f, 1f, StudioTool.Brush)
            up()
            assertFalse(state.document.canUndo)
            controller.execute(Command.Undo)
        }
        assertFalse(state.document.modified)
        assertEquals(0, pixel(80, 65))
        edit {
            controller.execute(Command.Redo)
            controller.execute(Command.Undo)
            controller.execute(Command.Redo)
            controller.execute(Command.Redo) // A redundant repeat must not open an error dialog.
        }
        assertTrue(state.document.modified)
        assertEquals(state.ink, pixel(80, 65))
    }

    @Test
    fun queuedEditsCannotAffectTheReplacementOfARemovedRow() {
        edit {
            command(Command.AddLayer)
            command(Command.AddLayer)
        }
        val survivor = state.document.layers[1]
        edit {
            layer(LayerEdit.Remove(0))
            layer(LayerEdit.Rename(0, "stale row"))
            layer(LayerEdit.Lock(0, true))
            layer(LayerEdit.Remove(0))
        }
        assertEquals(2, state.document.layers.size)
        assertEquals(survivor.id, state.document.layers.first().id)
        assertEquals(survivor.name, state.document.layers.first().name)
        assertFalse(state.document.layers.first().locked)
    }

    @Test
    fun liquifyFreezesMarkedRowsAtPenDownAndExpandsAnActiveGroupOnlyOnce() {
        createFilterLayers()
        val points = (0 until 36).toList()
        fun row() = points.map { pixel(it, 8) }
        fun warp(cancelled: Boolean = false) = edit {
            state.liquify = LiquifyOptions(size = 84f)
            down(18f, 8f, 1f, StudioTool.Liquify)
            state.markedLayerIds = emptySet()
            move(21f, 8f, 1f)
            if (cancelled) cancel() else up()
        }
        val original = row()
        val first = state.document.layers.first().id
        event { state.markedLayerIds = setOf(first) }
        val history = undoCount()
        val previews = state.document.layers.map { it.preview }
        warp()
        assertNotSame(previews[0], state.document.layers[0].preview)
        assertSame(previews[1], state.document.layers[1].preview)
        val marked = row()
        assertNotEquals(original.take(12), marked.take(12))
        assertEquals(original.slice(12..23), marked.slice(12..23))
        assertNotEquals(original.drop(24), marked.drop(24))
        assertEquals(history + 1, undoCount())
        edit { command(Command.Undo) }
        assertEquals(original, row())
        edit { layer(LayerEdit.Branches(1, listOf(0, 1), NodeAction.Group, name = "Pair")) }
        edit { layer(LayerEdit.Select(2)) }
        val groupHistory = undoCount()
        warp(cancelled = true)
        assertEquals(original, row())
        assertEquals(groupHistory, undoCount())
        event { state.markedLayerIds = setOf(first, state.document.layers.last().id) }
        warp()
        val grouped = row()
        assertEquals(marked.take(12), grouped.take(12))
        assertNotEquals(original.slice(12..23), grouped.slice(12..23))
        assertEquals(marked.drop(24), grouped.drop(24))
        assertEquals(groupHistory + 1, undoCount())
        edit { command(Command.Undo) }
        assertEquals(original, row())
        edit { command(Command.Redo) }
        assertEquals(grouped, row())
    }

    @Test
    fun queuedLayerSwitchCannotRedirectAMarkedLiquifyStroke() {
        createFilterLayers()
        val history = undoCount()
        edit {
            state.markedLayerIds = setOf(state.document.layers.first().id)
            layer(LayerEdit.Select(1))
            down(18f, 8f, 1f, StudioTool.Liquify)
            move(26f, 8f, 1f)
            up()
        }
        assertEquals(1, state.document.active)
        assertEquals(history, undoCount())
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
    }

    @Test
    fun liquifyUsesOneUndoStepAndDoesNotModifyThePreviousPublishedFrame() {
        edit {
            state.diameter = 14f
            state.color = Color.Red
            down(512f, 230f, 1f, StudioTool.Brush)
            up()
        }
        val before = session.frame
        val original = (470..555).map { pixel(it, 230) }
        edit {
            state.liquify = LiquifyOptions(size = 86f)
            down(512f, 230f, 1f, StudioTool.Liquify)
            move(538f, 230f, 1f)
            up()
        }
        val changed = (470..555).map { pixel(it, 230) }
        assertNotEquals(original, changed)
        assertEquals(Color.Red, before.first().bitmap.toPixelMap()[510, 230])
        edit { command(Command.Undo) }
        assertEquals(original, (470..555).map { pixel(it, 230) })
        edit {
            down(512f, 230f, 1f, StudioTool.Liquify)
            move(496f, 230f, 1f)
            cancel()
        }
        assertEquals(original, (470..555).map { pixel(it, 230) })
        edit { command(Command.Redo) }
        assertEquals(changed, (470..555).map { pixel(it, 230) })
    }

    @Test
    fun galleryCopiesTheFileOnlyAfterValidationAndReportsClipboardFailure() {
        val file = directory.resolve("Artwork.ora").apply { writeText("document") }
        val item = HomeArtwork(file.path, "Artwork", file.lastModified(), fileSize = file.length())
        var copied = 0
        fun copy(unavailable: Boolean = false) {
            event {
                val actions = controller.galleryFileActions(" Copy", {
                    if (unavailable) error("Clipboard busy")
                    clipboard
                }) { message ->
                    assertEquals(Res.string.gallery_files_copied, message)
                    copied++
                }
                assertNotNull(actions.copyFiles).invoke(listOf(item))
            }
            waitForIo()
        }
        event { preferences.rememberProject(file) }
        copy()
        assertNull(session.error)
        assertEquals(1, copied)
        assertEquals(listOf(file), clipboard.getData(DataFlavor.javaFileListFlavor))
        copy(unavailable = true)
        assertEquals(Res.string.shortcut_clipboard_unavailable, session.error?.title)
        event { session.error = null }
        file.appendText("changed")
        copy()
        assertEquals(Res.string.gallery_copy_files_failed, session.error?.description)
        assertEquals(1, copied)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun escapeDefersToNewCanvasPageUnlessBusyEditingOrShowingAnError() {
        event {
            fun escape() = controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown))
            controller.modal = Modal.New
            var calls = 0
            controller.creationBack = { calls++ }
            state.busy = true
            assertTrue(escape())
            state.busy = false
            state.editingText = true
            assertFalse(escape())
            state.editingText = false
            session.error = SessionError(Res.string.file_error)
            assertFalse(escape())
            session.error = null
            assertEquals(0, calls)
            assertTrue(escape())
            assertEquals(1, calls)
            assertEquals(Modal.New, controller.modal)
            controller.modal = null
            assertNull(controller.creationBack)
            controller.modal = Modal.New
            assertTrue(escape())
            assertNull(controller.modal)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun opacityShortcutUsesFillOptionsAndCannotReachThroughAModalOrAnActiveStroke() {
        fun adjust() = controller.key(KeyEvent(Key.LeftBracket, KeyEventType.KeyDown, isCtrlPressed = true))
        event { session.create(32, 32, transparent = true) }
        waitForIo()
        edit {
            state.tool = StudioTool.Fill
            state.color = Color.Red
            state.opacity = .35f
            state.sampling.fill = state.sampling.fill.copy(opacity = .6)
            controller.modal = Modal.New
            assertFalse(adjust())
            assertFalse(controller.key(KeyEvent(Key.PageDown, KeyEventType.KeyDown)))
            controller.modal = null
            assertTrue(adjust())
            controller.key(KeyEvent(Key.LeftBracket, KeyEventType.KeyUp))
            assertEquals(.5, state.sampling.fill.opacity, .00001)
            assertEquals(.35f, state.opacity)
            down(8f, 8f, 1f, state.tool)
            assertFalse(adjust())
            assertFalse(controller.key(KeyEvent(Key.PageDown, KeyEventType.KeyDown)))
            up()
        }
        assertEquals(StudioTool.Fill, state.tool)
        assertEquals(128, pixel(8, 8) ushr 24)
        edit { command(Command.Undo) }
        assertEquals(0, pixel(8, 8))
        assertFalse(state.document.canUndo)
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun gradientPreviewRemainsEditableAndUndoDiscardsOnlyTheDraft() {
        val before = state.document
        event {
            state.tool = StudioTool.LinearGradient
            session.down(100f, 100f, 1f, state.tool)
            session.move(400f, 100f, 1f)
            session.up()
        }
        waitForAlpha(255)
        event {
            assertSame(before, state.document)
            assertTrue(state.available(Command.Undo))
            assertFalse(session.drawing)
            session.down(250f, 100f, 1f, state.tool)
            session.move(130f, 120f, 1f)
            session.up()
            assertEquals(Offset(-20f, 120f), state.gradientDraft.start)
            session.down(280f, 120f, 1f, state.tool)
            session.move(400f, 200f, 1f)
            session.cancel()
            assertEquals(Offset(280f, 120f), state.gradientDraft.end)
            assertTrue(controller.key(KeyEvent(Key.Z, KeyEventType.KeyDown, isCtrlPressed = true)))
            controller.key(KeyEvent(Key.Z, KeyEventType.KeyUp, isCtrlPressed = true))
        }
        edit {}
        assertFalse(state.gradientDraft.active)
        assertFalse(state.document.canUndo)
        assertFalse(state.document.canRedo)
        assertFalse(state.document.modified)
        assertEquals(0, pixel(32, 36))
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun gradientRepeatedEditsAndEnterProduceOneEntryAndEscapePreservesIt() {
        edit {
            state.gradient = state.gradient.copy(dither = false)
            state.tool = StudioTool.LinearGradient
            down(100f, 100f, 1f, state.tool)
            up()
            assertEquals(Offset(250f, 250f), state.gradientDraft.end)
            down(250f, 250f, 1f, state.tool)
            repeat(40) { move(400f + it, 100f, 1f) }
            up()
            down(100f, 100f, 1f, state.tool)
            move(-200f, 100f, 1f)
            up()
            state.secondaryColor = Color.Blue
            state.onGradientStyleChanged()
            assertTrue(controller.key(KeyEvent(Key.Enter, KeyEventType.KeyDown)))
            assertFalse(state.gradientDraft.active)
        }
        val left = pixel(10, 100)
        assertTrue((left and 255) in 83..85)
        assertEquals(Color.Blue.toArgb(), pixel(900, 100))
        edit {
            down(200f, 300f, 1f, state.tool)
            move(250f, 300f, 1f)
            up()
            assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
        }
        assertEquals(left, pixel(10, 100))
        assertTrue(state.document.canUndo)
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        assertEquals(0, pixel(10, 100))
    }

    @Test
    fun gradientOutsideHitCommitsFirstAndChangingToolsCommitsSecondInOrder() {
        edit {
            state.gradient = state.gradient.copy(dither = false)
            state.tool = StudioTool.LinearGradient
            state.color = Color.Red
            down(100f, 100f, 1f, state.tool)
            move(400f, 100f, 1f)
            up()
            down(100f, 400f, 1f, state.tool)
            assertEquals(Offset(100f, 400f), state.gradientDraft.start)
            state.color = Color.Green
            move(400f, 400f, 1f)
            up()
            state.tool = StudioTool.RadialGradient
            assertTrue(state.gradientDraft.active)
            state.tool = StudioTool.Brush
            assertFalse(state.gradientDraft.active)
        }
        assertEquals(0xff01ff01.toInt(), pixel(100, 400))
        assertEquals(Color.White.toArgb(), pixel(900, 400))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(50, 400))
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        assertEquals(0, pixel(50, 400))
    }

    private val autoSaveTime = AtomicLong()

    private fun DesktopSession.advanceAutoSave(ms: Long = 60_000L) {
        autoSaveTime.addAndGet(ms)
        autoSaveTick()
    }

    @Test
    fun autoSaveRetriesAfterPenUpWithoutWaitingForAnotherMinute() {
        event {
            state.autoSaveIntervalMinutes = 1
            session.down(80f, 65f, 1f, StudioTool.Brush)
            session.advanceAutoSave()
            session.up()
        }
        edit {}
        edit { advanceAutoSave(7_999) }
        assertFalse(state.hasCheckpoint)
        edit { advanceAutoSave(1) }
        assertTrue(state.hasCheckpoint)
        assertTrue(state.document.modified)
        edit { advanceAutoSave() }
        assertEquals(1, recoveryRoot.walkTopDown().count { it.extension == "ora" })
    }

    @Test
    fun autoSaveIgnoresLayerSelectionButBacksUpLayerEditsBeforeThePeriodicInterval() {
        edit {
            state.autoSaveIntervalMinutes = 5
            down(80f, 65f, 1f, StudioTool.Brush)
            up()
        }
        edit { layer(LayerEdit.Select(1)) }
        edit { advanceAutoSave() }
        assertFalse(state.hasCheckpoint)
        edit { layer(LayerEdit.Rename(0, "Renamed")) }
        edit { advanceAutoSave(1_000) }
        assertTrue(state.hasCheckpoint)
        edit { layer(LayerEdit.Rename(0, "Next")) }
        edit {
            state.autoSaveEnabled = false
            advanceAutoSave(300_000)
        }
        assertFalse(state.hasCheckpoint)
        edit {
            state.autoSaveEnabled = true
            advanceAutoSave()
        }
        assertFalse(state.hasCheckpoint)
        edit { advanceAutoSave(240_000) }
        assertTrue(state.hasCheckpoint)
    }

    @Test
    fun historyCapacityRefreshesTheCurrentListAndPersistsWithoutClosingTheCanvas() {
        event {
            state.autoSaveEnabled = true
            state.autoSaveIntervalMinutes = 1
            state.autoSaveMaxSnapshots = 8
        }
        repeat(5) { index ->
            edit {
                down(80f + index * 40f, 65f, 1f, StudioTool.Brush)
                up()
            }
            edit { advanceAutoSave() }
        }
        event { controller.recoveryCopies() }
        waitForIo()
        val before = (controller.modal as Modal.Recovery).snapshots
        assertEquals(5, before.size)
        val ink = pixel(240, 65)
        edit { controller.updateSnapshotLimit(3) }
        assertEquals(before.take(3), (controller.modal as Modal.Recovery).snapshots)
        assertEquals(3, state.autoSaveMaxSnapshots)
        assertEquals(3, recoveryRoot.walkTopDown().count { it.extension == "ora" })
        assertTrue(state.hasCheckpoint)
        assertEquals(ink, pixel(240, 65))
        edit {
            controller.updateSnapshotLimit(12)
            controller.modal = null
        }
        assertNull(controller.modal)
        assertEquals(12, state.autoSaveMaxSnapshots)
        preferences.save(state)
        val reloaded = StudioState()
        DesktopPreferences(directory).restore(reloaded)
        assertEquals(12, reloaded.autoSaveMaxSnapshots)
    }

    private fun openRecoveryHistoryWithInk(): Modal.Recovery {
        event {
            state.autoSaveEnabled = true
            state.autoSaveIntervalMinutes = 1
            state.autoSaveMaxSnapshots = 3
            state.color = Color.Red
        }
        repeat(2) { index ->
            edit {
                down(80f + index * 40f, 65f, 1f, StudioTool.Brush)
                up()
            }
            edit { advanceAutoSave() }
        }
        event { controller.recoveryCopies() }
        waitForIo()
        assertNull(session.error)
        assertTrue(state.hasCheckpoint)
        assertTrue(state.document.modified)
        return assertIs<Modal.Recovery>(controller.modal).also { assertEquals(2, it.snapshots.size) }
    }

    private fun restoreHistoryStrokeCount(): Int {
        var strokes: Int? = null
        event { session.properties { strokes = it.strokeCount } }
        waitForIo()
        assertNull(session.error)
        return assertNotNull(strokes)
    }

    @Test
    fun restoreHistoryRewindsInkAndStrokesWithoutOverwritingTheProjectOrConsumingHistory() {
        val original = directory.resolve("project.ora")
        event { session.save(original) }
        waitForIo()
        assertNull(session.error)
        val initial = original.readBytes()
        val dialog = openRecoveryHistoryWithInk()
        val firstInk = pixel(80, 65)
        assertNotEquals(0, firstInk ushr 24)
        assertNotEquals(0, pixel(120, 65) ushr 24)
        assertEquals(2, restoreHistoryStrokeCount())

        // The dialog dispatches this operation only after the user confirms replacement.
        event { controller.restoreHistory(dialog, dialog.snapshots.last()) }
        waitForIo()
        assertNull(session.error)
        assertNull(controller.modal)
        assertEquals(original, session.source)
        assertEquals(original, session.target)
        assertFalse(session.recovered)
        assertTrue(state.document.modified)
        assertEquals(firstInk, pixel(80, 65))
        assertEquals(0, pixel(120, 65) ushr 24)
        assertEquals(1, restoreHistoryStrokeCount())
        assertContentEquals(initial, original.readBytes())
        event { controller.recoveryCopies() }
        waitForIo()
        assertEquals(dialog.snapshots, assertIs<Modal.Recovery>(controller.modal).snapshots)
        dialog.snapshots.forEach { it.checkCurrent() }

        event {
            controller.modal = null
            controller.execute(Command.Save)
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.modified)
        event { session.open(original) }
        waitForIo()
        assertNull(session.error)
        assertEquals(firstInk, pixel(80, 65))
        assertEquals(0, pixel(120, 65) ushr 24)
        assertEquals(1, restoreHistoryStrokeCount())
    }

    @Test
    fun restoreHistoryNextAutosavePromotesTheRestoredInkWithoutLosingTheOtherVersions() {
        val dialog = openRecoveryHistoryWithInk()
        val firstInk = pixel(80, 65)
        event { controller.restoreHistory(dialog, dialog.snapshots.last()) }
        waitForIo()
        assertNull(session.error)
        edit { advanceAutoSave() }
        assertTrue(state.hasCheckpoint)
        event { controller.recoveryCopies() }
        waitForIo()
        val retained = assertIs<Modal.Recovery>(controller.modal).snapshots
        assertEquals(dialog.snapshots, retained.drop(1))
        java.util.zip.ZipFile(retained.first().path.toFile()).use { project ->
            val image = project.getInputStream(project.getEntry("mergedimage.png")).use { ImageIO.read(it) }
            assertEquals(firstInk, image.getRGB(80, 65))
            assertEquals(0, image.getRGB(120, 65) ushr 24)
        }
    }

    @Test
    fun restoreHistoryDoesNotCarryVersionsIntoAnotherCanvasBeforeTheNextAutosave() {
        val dialog = openRecoveryHistoryWithInk()
        event { controller.restoreHistory(dialog, dialog.snapshots.last()) }
        waitForIo()
        assertNull(session.error)
        dialog.snapshots.forEach { it.checkCurrent() }
        event { session.create(48, 36, transparent = true) }
        waitForIo()
        assertNull(session.error)
        event { controller.recoveryCopies() }
        waitForIo()
        val fresh = assertIs<Modal.Recovery>(controller.modal)
        assertTrue(fresh.snapshots.isEmpty())
        assertTrue(fresh.files.isEmpty())
    }

    @Test
    fun restoreHistoryRejectsAnOldDialogAndAnUnlistedHandleEvenForTheSamePath() {
        val old = openRecoveryHistoryWithInk()
        val version = old.snapshots.last()
        val foreign = FileVersion.observe(version.path.toFile())
        val copy = directory.resolve("unlisted.ora")
        val destination = FileVersion.observe(copy)
        val before = state.document
        event {
            controller.modal = null
            controller.recoveryCopies()
        }
        waitForIo()
        val current = assertIs<Modal.Recovery>(controller.modal)
        assertNotSame(old, current)
        assertEquals(old, current)
        for ((dialog, entry) in listOf(old to version, current to foreign)) {
            event { controller.restoreHistory(dialog, entry) }
            waitForIo()
            assertSame(current, controller.modal)
            event { controller.copyHistoryTo(dialog, entry, destination) }
            waitForIo()
            assertSame(current, controller.modal)
            assertNull(session.error)
            assertFalse(copy.exists())
            assertEquals(before, state.document)
            assertNotEquals(0, pixel(120, 65) ushr 24)
        }
    }

    @Test
    fun restoreHistoryRejectsARotatedVersionWithoutDisturbingNewerInk() {
        val dialog = openRecoveryHistoryWithInk()
        val expired = dialog.snapshots.last()
        for (x in listOf(160f, 200f)) {
            edit { down(x, 65f, 1f, StudioTool.Brush); up() }
            edit { advanceAutoSave() }
        }
        assertFalse(expired.path.toFile().exists())
        val before = state.document
        val ink = pixel(200, 65)
        assertNotEquals(0, ink ushr 24)
        event { controller.restoreHistory(dialog, expired) }
        waitForIo()
        assertEquals(Res.string.file_issue_changed, session.error?.description)
        assertNull(session.pendingCanvas)
        assertEquals(before, state.document)
        assertEquals(ink, pixel(200, 65))
        assertTrue(state.hasCheckpoint)
        assertEquals(3, recoveryRoot.walkTopDown().count { it.extension == "ora" })
    }

    @Test
    fun restoreHistoryCopyKeepsAnUnsavedCanvasAndPublishesOnlyTheChosenVersion() {
        val dialog = openRecoveryHistoryWithInk()
        val chosen = dialog.snapshots.last()
        val before = state.document
        val latestInk = pixel(120, 65)
        val copy = directory.resolve("new.ora")
        val destination = FileVersion.observe(copy)
        event { controller.copyHistoryTo(dialog, chosen, destination) }
        waitForIo()
        assertNull(session.error)
        assertEquals(Modal.SnapshotSaved(copy), controller.modal)
        assertContentEquals(chosen.path.toFile().readBytes(), copy.readBytes())
        assertNull(session.source)
        assertNull(session.target)
        assertEquals(before, state.document)
        assertTrue(state.document.modified)
        assertNotEquals(0, latestInk ushr 24)
        assertEquals(latestInk, pixel(120, 65))
        assertEquals(2, restoreHistoryStrokeCount())
        dialog.snapshots.forEach { it.checkCurrent() }
    }

    @Test
    fun restoreHistoryCopyNeverReplacesAnExistingFileEvenWhenItAppearsAfterPicking() {
        val dialog = openRecoveryHistoryWithInk()
        val before = state.document
        val copy = directory.resolve("occupied.ora")
        val absent = FileVersion.observe(copy)
        val existing = dialog.snapshots.first().path.toFile().readBytes()
        copy.writeBytes(existing)
        for (destination in listOf(FileVersion.observe(copy), absent)) {
            event {
                session.error = null
                controller.modal = dialog
                controller.copyHistoryTo(dialog, dialog.snapshots.last(), destination)
            }
            waitForIo()
            assertNotNull(session.error)
            assertFalse(controller.modal is Modal.Replace)
            assertContentEquals(existing, copy.readBytes())
            assertEquals(before, state.document)
            dialog.snapshots.forEach { it.checkCurrent() }
        }
    }

    private fun restoreHistoryFromAbandonedSession(): Modal.Recovery {
        edit { down(80f, 65f, 1f, StudioTool.Brush); up() }
        val original = directory.resolve("saved.ora")
        event { session.save(original) }
        waitForIo()
        assertNull(session.error)
        val abandoned = recoveryRoot.resolve("session-legacy").apply { mkdirs() }
        abandoned.resolve("session.lock").writeBytes(byteArrayOf(1))
        original.copyTo(abandoned.resolve("work.ora"))
        event { session.create(48, 36, transparent = true) }
        waitForIo()
        assertFalse(state.document.modified)
        event { controller.recoveryCopies() }
        waitForIo()
        assertNull(session.error)
        return assertIs<Modal.Recovery>(controller.modal).also { assertTrue(it.snapshots.isEmpty()) }
    }

    @Test
    fun restoreHistoryLoadsALegacyDraftAsUnsavedWithoutBindingItsPath() {
        val dialog = restoreHistoryFromAbandonedSession()
        val draft = dialog.files.single()
        event { controller.restoreHistory(dialog, draft) }
        waitForIo()
        assertNull(session.error)
        assertNull(controller.modal)
        assertTrue(session.recovered)
        assertTrue(state.document.modified)
        assertNull(session.source)
        assertNull(session.target)
        assertNotEquals(0, pixel(80, 65) ushr 24)
        assertEquals(1, restoreHistoryStrokeCount())
        draft.checkCurrent()
    }

    @Test
    fun restoreHistoryCopyOpensTheIndependentFileWhenTheCanvasIsClean() {
        val dialog = restoreHistoryFromAbandonedSession()
        val draft = dialog.files.single()
        val copy = directory.resolve("independent.ora")
        val destination = FileVersion.observe(copy)
        event { controller.copyHistoryTo(dialog, draft, destination) }
        waitForIo()
        assertNull(session.error)
        assertNull(controller.modal)
        assertFalse(session.recovered)
        assertFalse(state.document.modified)
        assertEquals(copy, session.source)
        assertEquals(copy, session.target)
        assertNotEquals(0, pixel(80, 65) ushr 24)
        assertEquals(1, restoreHistoryStrokeCount())
        draft.checkCurrent()
        assertContentEquals(draft.path.toFile().readBytes(), copy.readBytes())
    }

    @Test
    fun clearRecoveryHistoryKeepsTheCanvasAndAllowsTheSameVersionToCheckpointAgain() {
        val history = openRecoveryHistoryWithInk()
        val before = state.document
        val ink = pixel(120, 65)
        assertNotEquals(0, ink ushr 24)

        event { controller.clearRecoveryHistory(history) }
        waitForIo()
        assertNull(session.error)
        val empty = assertIs<Modal.Recovery>(controller.modal)
        assertTrue(empty.files.isEmpty())
        assertTrue(empty.snapshots.isEmpty())
        assertTrue(recoveryRoot.walkTopDown().none { it.extension == "ora" })
        assertFalse(state.hasCheckpoint)
        assertEquals(before, state.document)
        assertEquals(ink, pixel(120, 65))

        // No intervening edit. The next timer tick must replace the removed checkpoint.
        edit { advanceAutoSave() }
        assertTrue(state.hasCheckpoint)
        assertTrue(state.document.modified)
        val copy = recoveryRoot.walkTopDown().single { it.extension == "ora" }
        java.util.zip.ZipFile(copy).use { project ->
            val image = project.getInputStream(project.getEntry("mergedimage.png")).use { ImageIO.read(it) }
            assertEquals(ink, image.getRGB(120, 65))
        }
    }

    @Test
    fun clearRecoveryHistoryRefreshesAfterAnAutosaveArrivesDuringConfirmation() {
        val seen = openRecoveryHistoryWithInk()
        edit {
            down(160f, 65f, 1f, StudioTool.Brush)
            up()
        }
        edit { advanceAutoSave() }
        event { controller.clearRecoveryHistory(seen) }
        waitForIo()
        assertNotNull(session.error)
        val refreshed = assertIs<Modal.Recovery>(controller.modal)
        assertEquals(3, refreshed.snapshots.size)
        assertEquals(seen.snapshots, refreshed.snapshots.drop(1))
        refreshed.snapshots.forEach { it.checkCurrent() }
        assertTrue(state.hasCheckpoint)
        event {
            session.error = null
            controller.clearRecoveryHistory(refreshed)
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(assertIs<Modal.Recovery>(controller.modal).snapshots.isEmpty())
    }

    @Test
    fun clearRecoveryHistoryIgnoresAStaleDialogEvenWhenTheReopenedListIsEqual() {
        val stale = openRecoveryHistoryWithInk()
        event {
            controller.modal = null
            controller.recoveryCopies()
        }
        waitForIo()
        val current = assertIs<Modal.Recovery>(controller.modal)
        assertNotSame(stale, current)
        assertEquals(stale, current)

        event { controller.clearRecoveryHistory(stale) }
        waitForIo()
        edit {}
        assertSame(current, controller.modal)
        assertTrue(state.hasCheckpoint)
        current.snapshots.forEach { it.checkCurrent() }
    }

    @Test
    fun gradientPreviewAllowsRecoveryOfCommittedLayersWithoutWritingTheDraft() {
        edit {
            state.autoSaveEnabled = true
            state.autoSaveIntervalMinutes = 1
            state.autoSaveMaxSnapshots = 1
            state.color = Color.Red
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        val original = pixel(32, 36)
        assertTrue((original ushr 24) > 0)
        event {
            state.tool = StudioTool.LinearGradient
            state.color = Color.Blue
            session.down(180f, 100f, 1f, state.tool)
            session.move(400f, 100f, 1f)
            session.up()
            session.advanceAutoSave()
        }
        waitForPreview { state.hasCheckpoint && pixel(32, 36) == Color.Blue.toArgb() }
        assertTrue(state.gradientDraft.active)
        val copy = recoveryRoot.walkTopDown().single { it.extension == "ora" }
        java.util.zip.ZipFile(copy).use { project ->
            val image = project.getInputStream(project.getEntry("mergedimage.png")).use { ImageIO.read(it) }
            assertEquals(original, image.getRGB(32, 36))
            assertEquals(0, image.getRGB(600, 36))
        }
        edit {
            down(400f, 100f, 1f, state.tool)
            move(500f, 100f, 1f)
            up()
            state.commitGradient()
        }
        assertEquals(0xff0000fd.toInt(), pixel(32, 36)) // Bayer (0, 0) applies only at confirmation.
        assertFalse(state.hasCheckpoint)
        edit { command(Command.Undo) }
        assertEquals(original, pixel(32, 36))
        assertTrue(state.hasCheckpoint)
    }

    @Test
    fun gradientCloseDrainsTheLatestHandlesBeforeCheckingForUnsavedChanges() {
        event {
            state.tool = StudioTool.LinearGradient
            session.down(200f, 100f, 1f, state.tool)
            session.move(500f, 100f, 1f)
            session.up()
            state.secondaryColor = Color.Magenta
            controller.execute(Command.Close)
        }
        waitForIo()
        assertNull(session.error)
        assertIs<Modal.Unsaved>(controller.modal)
        assertTrue(state.document.modified)
        assertEquals(0xfffd00fd.toInt(), pixel(800, 100))
    }

    @Test
    fun gradientBlendAndOpacityRecomposeTheSameDraftAndDitherOnlyAtCommit() {
        val base = Color(0xff808080)
        edit {
            state.color = base
            down(4f, 4f, 1f, StudioTool.Fill)
            up()
        }
        assertEquals(base.toArgb(), pixel(32, 36))
        val gray = Color(0xffc0c0c0)
        event {
            assertTrue(state.gradient.dither)
            assertEquals(LayerMode.Normal, state.gradient.blendMode)
            state.tool = StudioTool.LinearGradient
            state.color = gray
            state.secondaryColor = gray
            session.down(120f, 100f, 1f, state.tool)
            session.move(420f, 100f, 1f)
            session.up()
        }
        waitForPreview { pixel(32, 36) == gray.toArgb() }
        event {
            state.gradient = state.gradient.copy(blendMode = LayerMode.Multiply)
            state.onGradientStyleChanged()
        }
        waitForPreview { pixel(32, 36) == 0xff606060.toInt() }
        event {
            state.gradient = state.gradient.copy(opacity = .5f)
            state.onGradientStyleChanged()
        }
        waitForPreview { pixel(32, 36) == 0xff707070.toInt() }
        edit {
            state.gradient = state.gradient.copy(blendMode = LayerMode.Normal, opacity = 1f)
            state.commitGradient()
        }
        assertEquals(0xffbebebe.toInt(), pixel(32, 36))
        assertEquals(gray.toArgb(), pixel(33, 36))
        assertEquals(0xffc1c1c1.toInt(), pixel(32, 37))
        edit { command(Command.Undo) }
        assertEquals(base.toArgb(), pixel(32, 36))
        edit {
            down(120f, 100f, 1f, state.tool)
            move(420f, 100f, 1f)
            up()
            state.gradient = state.gradient.copy(dither = false, blendMode = LayerMode.Multiply)
            state.commitGradient()
        }
        for (y in 36..39) for (x in 32..35) assertEquals(0xff606060.toInt(), pixel(x, y))
        edit { command(Command.Undo) }
        assertEquals(base.toArgb(), pixel(32, 36))
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
    }

    @Test
    fun gradientReadsShapeSpreadRampAndOpacityAtConfirmation() {
        edit {
            state.tool = StudioTool.LinearGradient
            down(100.5f, 100.5f, 1f, state.tool)
            move(300.5f, 100.5f, 1f)
            up()
            assertTrue(state.gradientDraft.active)
            state.gradient = StudioGradient(
                kind = 4, repeat = 2, reverse = true, opacity = .5f, dither = false,
                stops = listOf(
                    GradientColorStop(0f, Color.Red.toArgb()),
                    GradientColorStop(.75f, Color.Green.toArgb()),
                    GradientColorStop(1f, 0x800000ff.toInt()),
                ),
            )
            state.opacity = .25f
            state.commitGradient()
        }
        assertEquals(0x400000ff, pixel(100, 100))
        assertEquals(0x8000ff00.toInt(), pixel(125, 125))
        assertEquals(0x80ff0000.toInt(), pixel(100, 300))
        assertEquals(0x8000ff00.toInt(), pixel(100, 450))
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
    }

    @Test
    fun doubleTapRetractsOnlyTheUpperDotBeforePickingEvenWhenPublicationIsPending() {
        edit {
            state.color = Color.Red
            state.diameter = 16f
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        edit { command(Command.AddLayer) }
        val picked = CountDownLatch(1)
        val anchor = Offset(80f, 72f)
        var calls = 0
        var onEdt = false
        // Both presses occur in the same EDT turn. No worker frame can have been published yet.
        event {
            state.color = Color.Blue
            session.down(32f, 36f, 1f, StudioTool.Brush)
            val first = session.upForDoubleTap()
            first.consume {
                calls++
                onEdt = EventQueue.isDispatchThread()
                session.selectLayerAtPoint(anchor, 32f, 36f)
                picked.countDown()
            }
            first.consume { calls++ }
        }
        assertTrue(picked.await(5, TimeUnit.SECONDS))
        edit {} // Drain the hit query submitted from the callback.
        assertTrue(onEdt)
        assertEquals(1, calls)
        assertEquals(anchor, state.layerHit.anchor)
        assertEquals(listOf(0), state.layerHit.indices)
        assertEquals(Color.Red.toArgb(), pixel(32, 36))
        assertTrue(state.document.canRedo)
        assertFalse(state.history.session.visible)
        edit { command(Command.Redo) }
        assertEquals(Color.Blue.toArgb(), pixel(32, 36))
    }

    @Test
    fun doubleTapWithoutNewInkDoesNotUndoEarlierEdits() {
        edit {
            state.color = Color.Red
            state.diameter = 16f
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        fun tap(tool: StudioTool) {
            val done = CountDownLatch(1)
            event {
                session.down(150f, 150f, 1f, tool)
                session.upForDoubleTap().consume { done.countDown() }
            }
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertNull(session.error)
            assertEquals(Color.Red.toArgb(), pixel(32, 36))
            assertEquals(0, pixel(150, 150))
            assertFalse(state.document.canRedo)
        }
        tap(StudioTool.Eraser) // Native stroke on transparent pixels, no revision change.
        edit { layer(LayerEdit.Lock(0, true)) }
        tap(StudioTool.Brush) // Read-only target, no native stroke.
        assertTrue(state.document.layers[0].locked)
    }

    @Test
    fun doubleTapCannotUndoInterveningEditsOrTheNextDocument() {
        lateinit var first: CanvasTap
        fun dot(color: Color) = edit {
            state.color = color
            state.diameter = 16f
            down(32f, 36f, 1f, StudioTool.Brush)
            first = upForDoubleTap()
        }
        var calls = 0
        dot(Color.Red)
        assertEquals(Color.Red.toArgb(), pixel(32, 36))
        edit {
            command(Command.AddLayer)
            first.consume { calls++ }
        }
        assertEquals(2, state.document.layers.size)
        assertFalse(state.document.canRedo)
        dot(Color.Blue)
        val stale = first
        event { session.create(1050, 580, transparent = true) }
        waitForIo()
        dot(Color.Red)
        edit { stale.consume { calls++ } }
        assertEquals(Color.Red.toArgb(), pixel(32, 36))
        assertFalse(state.document.canRedo)
        assertEquals(0, calls)
    }

    @Test
    fun layerAtPointListsTheStackOutsideTheSelectionWithoutEditingInkOrHistory() {
        fun paint(color: Color) = edit {
            state.color = color
            state.diameter = 16f
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        paint(Color.Red)
        edit { command(Command.AddLayer) }
        paint(Color.Blue)
        edit {
            down(150f, 150f, 1f, StudioTool.Select)
            move(200f, 200f, 1f)
            up()
        }
        val original = state.document
        val selection = assertNotNull(original.selection)
        val anchor = Offset(821.5f, 260.25f)
        edit { selectLayerAtPoint(anchor, 32.5f, 36.5f) }
        assertTrue(state.layerHit.visible)
        assertEquals(anchor, state.layerHit.anchor)
        assertEquals(listOf(1, 0), state.layerHit.indices)
        state.layerHit.indices.forEach { assertNotNull(state.document.layers[it].preview) }
        assertSame(original, state.document)
        assertEquals(Color.Blue.toArgb(), pixel(32, 36))
        assertFalse(session.drawing)
        edit {
            val lower = state.layerHit.indices.last()
            state.layerHit.dismiss()
            layer(LayerEdit.Select(lower))
        }
        assertEquals(0, state.document.active)
        assertEquals(selection, state.document.selection)
        assertEquals(Color.Blue.toArgb(), pixel(32, 36))
        edit { command(Command.Undo) }
        assertNull(state.document.selection)
        assertEquals(Color.Blue.toArgb(), pixel(32, 36))
    }

    @Test
    fun layerAtPointIgnoresDismissedSupersededAndStaleRequestsIncludingMisses() {
        val anchor = Offset(301f, 202f)
        edit {
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        // The EDT cannot publish either worker result until both requests have been made.
        edit {
            selectLayerAtPoint(Offset.Zero, 800f, 450f)
            selectLayerAtPoint(anchor, 32f, 36f)
        }
        assertEquals(listOf(0), state.layerHit.indices)
        assertEquals(anchor, state.layerHit.anchor)
        assertTrue(state.layerHit.visible)
        assertNotEquals(Res.string.canvas_toast_no_layer_content, state.actions.message)
        edit {
            selectLayerAtPoint(anchor, 32f, 36f)
            state.layerHit.dismiss()
        }
        assertFalse(state.layerHit.visible)
        edit {
            layer(LayerEdit.Rename(0, "Replaced"))
            selectLayerAtPoint(anchor, 32f, 36f)
        }
        assertFalse(state.layerHit.visible)
        event {
            session.selectLayerAtPoint(anchor, 800f, 450f)
            session.create(1050, 580, transparent = true)
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.layerHit.visible)
        assertNotEquals(Res.string.canvas_toast_no_layer_content, state.actions.message)
        val blank = state.document
        edit { selectLayerAtPoint(anchor, 32f, 36f) }
        assertFalse(state.layerHit.visible)
        assertEquals(Res.string.canvas_toast_no_layer_content, state.actions.message)
        assertSame(blank, state.document)
        assertFalse(state.document.canUndo)
    }

    @Test
    fun penHoldCancelsInkBeforeReadingTheUnderlyingColorAndAddsNoUndoStep() {
        edit {
            state.color = Color.Red
            state.diameter = 32f
            down(120f, 100f, 1f, StudioTool.Brush)
            up()
        }
        val painted = state.document
        edit {
            state.color = Color.Blue
            state.penModeStylusEyedropperEnabled = true
            down(120f, 100f, 1f, StudioTool.Brush, 100L, isStylus = true)
            move(121f, 100f, .65f, 117L, isStylus = true)
            cancel()
            longPressPick(120f, 100f)
            up()
        }
        assertEquals(Color.Red, state.color)
        assertEquals(Color.Red.toArgb(), pixel(120, 100))
        assertEquals(painted, state.document)
        assertFalse(session.drawing)
        edit { command(Command.Undo) }
        assertFalse(state.document.canUndo)
        assertEquals(0, pixel(120, 100))
    }

    @Test
    fun heldPickerCommitsOnlyOnAnOpaqueReleaseAndRestoresBrushWithoutEditingPixels() {
        edit {
            state.color = Color.Red
            down(32f, 36f, 1f, StudioTool.Brush)
            up()
        }
        val original = state.document
        edit {
            state.tool = StudioTool.Eraser
            state.sampling.after = PickerAfterAction.PREVIOUS
            state.color = Color.Blue
            longPressPick(32f, 36f)
            cancel()
            longPressPick(32f, 36f)
            move(900f, 400f, 1f)
            up()
        }
        assertEquals(Color.Blue, state.color)
        assertEquals(StudioTool.Eraser, state.tool)
        assertNull(state.sampling.picked)
        edit {
            longPressPick(900f, 400f)
            move(32f, 36f, 1f)
            assertEquals(Color.Blue, state.color)
            up()
        }
        assertEquals(Color.Red, state.color)
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(original, state.document)
        assertEquals(Color.Red.toArgb(), pixel(32, 36))
        assertFalse(session.drawing)
    }

    @Test
    fun pickerRestoresTheGradientShapeAndTheNextStrokeUsesIt() {
        event { session.create(64, 64, transparent = true) }
        waitForIo()
        edit {
            state.color = Color.Red
            down(2f, 2f, 1f, StudioTool.Fill)
            up()
        }
        val diamond = StudioGradient(
            kind = 4, dither = false,
            stops = listOf(GradientColorStop(0f, Color.Red.toArgb()), GradientColorStop(1f, Color.Blue.toArgb())),
        )
        edit {
            state.tool = StudioTool.LinearGradient
            state.gradient = diamond
            state.color = Color.Green
            down(3f, 3f, 1f, StudioTool.Picker)
            cancel()
            down(-2f, -2f, 1f, StudioTool.Picker)
            up()
        }
        assertEquals(Color.Green, state.color)
        assertEquals(diamond, state.gradient)
        edit {
            down(3f, 3f, 1f, StudioTool.Picker)
            up()
        }
        assertEquals(Color.Red, state.color)
        assertEquals(diamond, state.gradient)
        edit {
            state.tool = StudioTool.Picker
            state.sampling.after = PickerAfterAction.PREVIOUS
            down(3f, 3f, 1f, StudioTool.Picker)
            up()
        }
        assertEquals(StudioTool.LinearGradient, state.tool)
        assertEquals(diamond, state.gradient)
        edit {
            down(10.5f, 10.5f, 1f, state.tool)
            move(30.5f, 10.5f, 1f)
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(Color.Blue.toArgb(), pixel(10, 30)) // perpendicular to the drag, red for linear
    }

    @Test
    fun gradientFollowsBothColorsUntilCommitAndCancelsWithoutPainting() {
        edit {
            state.gradient = state.gradient.copy(dither = false)
            state.secondaryColor = Color.Blue
            state.selectColor(Color.Yellow)
            state.selectColor(Color.Red)
            assertEquals(Color.Yellow, state.previousColor)
            down(200f, 20f, 1f, StudioTool.LinearGradient)
            move(400f, 20f, 1f)
            up()
            assertTrue(state.gradientDraft.active)
            state.secondaryColor = Color.Green
            state.selectColor(Color.Magenta)
            state.commitGradient()
        }
        assertFalse(state.gradientDraft.active)
        assertEquals(Color.Magenta.toArgb(), pixel(100, 20))
        assertEquals(Color.Green.toArgb(), pixel(501, 20))
        edit {
            command(Command.Undo)
            state.selectColor(Color.Red)
            state.fadeToTransparent = true
            down(100f, 100f, 1f, StudioTool.RadialGradient)
            move(220f, 100f, 1f)
            cancel()
        }
        assertFalse(state.gradientDraft.active)
        assertEquals(0, pixel(100, 100))
        assertFalse(state.document.modified)
        edit {
            down(100.5f, 100.5f, 1f, StudioTool.RadialGradient)
            move(220.5f, 100.5f, 1f)
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(100, 100))
        assertEquals(0, pixel(400, 100))
        assertTrue((pixel(160, 100) ushr 24) in 126..129)
    }

    @Test
    fun tileMeterTracksRenderedInkOnlyWhileAttached() {
        val meter = DesktopTileMeter()
        edit {
            monitorTiles(meter)
            state.color = Color.Blue
            down(30f, 30f, 1f, StudioTool.Brush)
            up()
        }
        val visible = meter.sample()
        assertTrue(visible.frames > 0)
        assertTrue(visible.lastRenderNs > 0)
        assertEquals(Color.Blue.toArgb(), pixel(30, 30))
        edit {
            monitorTiles(null)
            command(Command.Undo)
        }
        assertEquals(0, pixel(30, 30))
        assertEquals(visible.frames, meter.sample().frames)
    }

    private fun awaitPixel(x: Int, y: Int, expected: Int, message: String) {
        val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        var visible = false
        while (!visible && System.nanoTime() < limit) {
            event { visible = pixel(x, y) == expected }
            if (!visible) Thread.sleep(5)
        }
        assertTrue(visible, message)
    }

    @Test
    fun tabletPressureChangesTheRealBrushFootprintWithoutCreatingADuplicateStroke() {
        lateinit var scene: DesktopCanvasTouchScene
        var sample: Float? = .5f
        event {
            state.diameter = 80f
            state.quickShapeOptions = QuickShapeOptions(enabled = false)
            scene = DesktopCanvasTouchScene(session, tablet = TabletPressureSource { sample })
        }
        try {
            edit { scene.mouseDab(400f) }
            assertTrue(pixel(416, 290) ushr 24 > 80)
            assertEquals(0, pixel(428, 290))
            edit {
                sample = null
                scene.mouseDab(550f)
            }
            assertTrue(pixel(578, 290) ushr 24 > 80)
            edit { command(Command.Undo) }
            assertEquals(0, pixel(550, 290))
            assertNotEquals(0, pixel(400, 290))
            edit { command(Command.Undo) }
            assertFalse(state.document.canUndo)
            assertFalse(state.document.modified)
            assertEquals(0, pixel(400, 290))
        } finally {
            event { scene.close() }
        }
    }

    @Test
    fun multiFingerHoldRepeatsHistoryStopsOnLiftAndNeverCommitsTheFirstFinger() {
        edit {
            state.sampling.longPressEnabled = false
            state.quickShapeOptions = QuickShapeOptions(enabled = false)
            state.history.barEnabled = true
            state.color = Color.Red
        }
        repeat(4) { index ->
            edit {
                down(120f + index * 50f, 150f, 1f, StudioTool.Brush)
                up()
            }
        }
        lateinit var scene: DesktopCanvasTouchScene
        event { scene = DesktopCanvasTouchScene(session, controller::executeGesture) }
        try {
            edit { scene.hold(2) }
            waitForHistoryPosition(3)
            event { assertTrue(state.history.session.visible) }
            waitForHistoryPosition(2)
            edit { scene.lift(2) }
            Thread.sleep(350)
            event { assertEquals(2, state.history.session.position) }
            assertEquals(Color.Red.toArgb(), pixel(170, 150))
            assertEquals(0, pixel(220, 150))
            edit { scene.hold(3) }
            waitForHistoryPosition(4)
            edit { scene.lift(3) }
            assertFalse(state.document.canRedo)
            assertEquals(Color.Red.toArgb(), pixel(270, 150))
            assertEquals(0, pixel(340, 290))
        } finally {
            event { scene.close() }
        }
    }

    @Test
    fun multiFingerTapCancelsTentativeInkBeforeUndoAndRedoAndLeavesTheRedoStackIntact() {
        edit {
            state.sampling.longPressEnabled = false
            state.quickShapeOptions = QuickShapeOptions(enabled = false)
            state.color = Color.Red
            down(120f, 150f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(120, 150))
        lateinit var scene: DesktopCanvasTouchScene
        event { scene = DesktopCanvasTouchScene(session, controller::executeGesture) }
        try {
            edit { scene.tap(2) }
            assertFalse(state.document.modified)
            assertTrue(state.document.canRedo)
            assertEquals(0, pixel(120, 150))
            assertEquals(0, pixel(340, 290))
            edit { scene.tap(3) }
            assertFalse(state.document.canRedo)
            assertEquals(Color.Red.toArgb(), pixel(120, 150))
            assertEquals(0, pixel(340, 290))
            edit { scene.tap(4) }
            assertTrue(state.zenMode)
            edit { scene.tap(4) }
            assertFalse(state.zenMode)
            edit { scene.tap(2) }
            assertFalse(state.document.canUndo)
            assertEquals(0, pixel(120, 150))
        } finally {
            event { scene.close() }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun zenModeIsSeparateFromWindowFullscreenAndExitsBeforeClosingTheWorkspace() {
        event {
            val layout = state.workspace
            fun press(key: Key) {
                assertTrue(controller.key(KeyEvent(key, KeyEventType.KeyDown)))
                controller.key(KeyEvent(key, KeyEventType.KeyUp))
            }
            press(Key.F11)
            assertFalse(state.zenMode)
            press(Key.Tab)
            assertTrue(state.zenMode)
            press(Key.Escape)
            assertFalse(state.zenMode)
            press(Key.Escape) // F11 window fullscreen still active
            assertFalse(controller.key(KeyEvent(Key.Tab, KeyEventType.KeyDown, isShiftPressed = true)))
            assertFalse(state.zenMode)
            assertEquals(layout, state.workspace)
        }
    }

    @Test
    fun pinchDiscardsTheOpenSelectionPreviewWithoutReplacingThePreviousMask() {
        edit {
            down(100f, 100f, 1f, StudioTool.Select)
            move(150f, 150f, 1f)
            up()
        }
        val previous = assertNotNull(state.document.selection)
        lateinit var scene: DesktopCanvasTouchScene
        event {
            state.tool = StudioTool.Select
            scene = DesktopCanvasTouchScene(session)
        }
        try {
            event { scene.beginStroke(endY = 330f) }
            assertNotNull(state.selectionPreview)
            edit { scene.pinchAndLift() }
            assertNull(state.selectionPreview)
            assertEquals(previous, state.document.selection)
        } finally {
            event { scene.close() }
        }
    }

    @Test
    fun pinchRollsBackVisibleInkAndMapsNewStrokesAndSelectionsOnTheMirroredCanvas() {
        lateinit var scene: DesktopCanvasTouchScene
        event {
            state.tool = StudioTool.Brush
            state.color = Color.Red
            state.diameter = 10f
            state.sampling.longPressEnabled = false
            state.quickShapeOptions = QuickShapeOptions(enabled = false)
            state.appearance.gestures = CanvasGestureOptions(snapDegrees = 0f)
            scene = DesktopCanvasTouchScene(session)
        }
        try {
            event { scene.beginStroke() }
            awaitPixel(645, 290, Color.Red.toArgb(), "First contact must publish ink before takeover")
            edit { scene.pinchAndLift() }
            assertEquals(0, pixel(645, 290))
            assertFalse(state.document.canUndo)
            assertFalse(state.document.modified)
            assertTrue(state.viewport.mirrored)
            assertEquals(1.21655f, state.viewport.scale, .001f)
            assertEquals(9.462f, state.viewport.view.rotation, .001f)

            edit { scene.dragAfterPinch(3, Offset(400f, 220f), Offset(440f, 220f)) }
            assertEquals(Color.Red.toArgb(), pixel(420, 220))
            assertEquals(0, pixel(630, 220))
            edit {
                state.tool = StudioTool.Select
                scene.dragAfterPinch(4, Offset(390.5f, 200.5f), Offset(450.5f, 260.5f))
            }
            assertEquals(CanvasArea(390, 200, 60, 60), state.document.selection)
            edit {
                state.tool = StudioTool.Brush
                state.color = Color.Blue
                scene.dragAfterPinch(5, Offset(370f, 240f), Offset(470f, 240f))
            }
            assertEquals(0, pixel(380, 240))
            assertEquals(Color.Blue.toArgb(), pixel(420, 240))
            assertEquals(0, pixel(460, 240))
        } finally {
            event { scene.close() }
        }
    }

    @Test
    fun throttledStrokesShowStationaryInkRollBackOnCancelAndCommitFastTails() {
        event { session.create(96, 64, transparent = true) }
        waitForIo()
        val red = Color.Red.toArgb()
        for (mode in listOf(RenderScheduleMode.BALANCED, RenderScheduleMode.POWER_SAVER)) {
            event {
                state.renderScheduleMode = mode
                state.color = Color.Red
                session.down(12f, 16f, 1f, StudioTool.Brush)
                session.move(54f, 16f, 1f)
            }
            awaitPixel(50, 16, red, mode.name)
            edit {
                move(80f, 16f, 1f)
                cancel()
                cancel() // Window focus loss and gesture disposal can both cancel the same stroke.
            }
            assertEquals(0, pixel(50, 16))
            assertEquals(0, pixel(80, 16))
            assertFalse(state.document.canUndo)
            edit {
                down(12f, 16f, 1f, StudioTool.Brush)
                move(12f, 46f, 1f)
                move(80f, 46f, 1f)
                up()
            }
            assertEquals(red, pixel(12, 46))
            assertEquals(red, pixel(80, 46))
            assertEquals(0, pixel(50, 16))
            edit { command(Command.Undo) }
            assertFalse(state.document.modified)
            assertEquals(0, pixel(80, 46))
        }
    }

    @Test
    fun tailIsPaintedAcrossTilesAndPublishedBitmapsAreNeverOverwritten() {
        val before = session.frame
        val color = Color(0xff18437c)
        edit {
            state.color = color
            down(480f, 40f, 1f, StudioTool.Brush)
            repeat(680) { move(480f + it * .2f, 40f, 1f) }
            move(800f, 40f, 1f)
            up()
        }
        assertTrue(state.document.modified)
        for (x in listOf(480, 511, 512, 513, 800)) assertEquals(color.toArgb(), pixel(x, 40))
        assertEquals(0, before.first().bitmap.toPixelMap()[480, 40].toArgb())
        assertSame(before.last(), session.frame.last())
        edit { command(Command.Undo) }
        assertEquals(0, pixel(512, 40))
        assertFalse(state.document.modified)
        edit { command(Command.Redo) }
        assertEquals(color.toArgb(), pixel(512, 40))
        edit {
            down(40f, 500f, 1f, StudioTool.Line)
            move(800f, 500f, 1f)
            cancel()
        }
        assertEquals(0, pixel(40, 500))
        assertEquals(0, pixel(800, 500))
    }

    @Test
    fun colorSelectionCommitsTheLastToleranceAndCancellationPreservesTheOriginal() {
        event { session.create(64, 32, transparent = true) }
        waitForIo()
        edit {
            state.color = Color.Red
            down(4f, 2f, 1f, StudioTool.Select)
            move(14f, 10f, 1f)
            up()
        }
        val block = state.document.selection
        edit {
            down(6f, 3f, 1f, StudioTool.Fill)
            up()
        }
        edit { command(Command.Deselect) }
        edit {
            state.selectionOptions = SelectionOptions(closeGap = 0, sampleLayers = 0)
            down(7f, 5f, 1f, StudioTool.MagicWand)
            repeat(40) {
                state.selectionOptions = state.selectionOptions.copy(tolerance = 60 - it)
                move(8f + it, 5f, 1f)
            }
            up()
        }
        assertEquals(block, state.document.selection)
        assertFalse(state.colorPreviewVisible)
        edit {
            down(31f, 12f, 1f, StudioTool.SelectSimilar)
            cancel()
        }
        assertEquals(block, state.document.selection)
        assertNull(state.selectionPreview)
        event { session.applySelectionModifiers(state.selectionOptions.copy(expand = 1)) }
        waitForIo()
        assertNull(session.error)
        assertEquals(assertNotNull(block).width + 2, state.document.selection?.width)
        event { session.applySelectionModifiers(state.selectionOptions) }
        waitForIo()
        assertNull(session.error)
        assertEquals(block, state.document.selection)
        edit {
            down(31f, 12f, 1f, StudioTool.SelectSimilar)
            up()
        }
        assertIs<SelectionShape.Compound>(state.document.selection?.shape)
        edit { command(Command.EraseSelection) }
        assertEquals(Color.Red.toArgb(), pixel(7, 5))
    }

    @Test
    fun shapeSelectionDragsClipPixelsAndCancelOrReplaceWithoutLeavingStaleTools() {
        event { session.create(64, 32, transparent = true) }
        waitForIo()
        edit {
            down(5f, 4f, 1f, StudioTool.SelectEllipse)
            move(25f, 24f, 1f)
            up()
        }
        val ellipse = CanvasArea(5, 4, 20, 20, SelectionShape.Ellipse)
        assertEquals(ellipse, state.document.selection)
        edit {
            state.color = Color.Red
            down(14f, 15f, 1f, StudioTool.Fill)
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(14, 15))
        assertEquals(0, pixel(5, 4))
        edit {
            down(6f, 3f, 1f, StudioTool.Lasso)
            move(20f, 3f, 1f)
            move(20f, 16f, 1f)
            cancel()
        }
        assertNull(state.selectionPreview)
        assertEquals(ellipse, state.document.selection)
        edit {
            down(6f, 3f, 1f, StudioTool.Lasso)
            move(20f, 3f, 1f)
            move(20f, 16f, 1f)
            up()
        }
        val lasso = CanvasArea(6, 3, 14, 13, SelectionShape.Lasso(listOf(0, 0, 14, 0, 14, 13)))
        assertEquals(lasso, state.document.selection)
        confirmTransform(openTransform(listOf(0)), StudioTransform(tx = 30f))
        assertNull(state.document.selection)
        switchToolAndWait(StudioTool.Lasso)
        assertEquals(lasso.copy(x = 36), state.document.selection)
        assertEquals(0, pixel(17, 9))
        assertEquals(Color.Red.toArgb(), pixel(47, 9))
        assertEquals(Color.Red.toArgb(), pixel(14, 15))
        edit { command(Command.Undo) }
        assertEquals(lasso, state.document.selection)
        edit { command(Command.EraseSelection) }
        assertEquals(0, pixel(17, 9))
        assertEquals(Color.Red.toArgb(), pixel(14, 15))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(17, 9))
        assertEquals(lasso, state.document.selection)
        event { session.create(64, 32, transparent = true) }
        waitForIo()
        assertNull(state.document.selection)
        assertNull(state.selectionPreview)
        assertTrue(state.available(Command.Transform))
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun selectionToolbarPreviewsCopyOrCutInPlaceAndCommitsOnlyOnConfirmation() {
        event { session.create(64, 32, transparent = true) }
        waitForIo()
        edit {
            down(2f, 2f, 1f, StudioTool.Select)
            move(11f, 11f, 1f)
            up()
        }
        edit {
            state.selectionMode = 2
            down(4f, 4f, 1f, StudioTool.Select)
            move(8f, 8f, 1f)
            up()
            state.selectionMode = 0
        }
        val ring = assertNotNull(state.document.selection)
        assertIs<SelectionShape.Compound>(ring.shape)
        edit {
            state.color = Color.Red
            down(3f, 3f, 1f, StudioTool.Fill)
            up()
        }
        val red = Color.Red.toArgb()
        assertEquals(red, pixel(3, 3))
        assertEquals(0, pixel(6, 6))
        event { state.tool = StudioTool.Lasso }
        val regular = openTransform(listOf(0))
        event { regular.editor.dismiss() }
        assertEquals(StudioTool.Brush, state.tool)
        assertEquals(ring, state.document.selection)
        val plan = StudioTransform(tx = 20f)
        for (operation in listOf(Command.CopySelectionHere, Command.CutSelectionHere)) {
            event { state.tool = StudioTool.Lasso }
            val source = if (operation == Command.CopySelectionHere) red else 0
            val cancelled = openTransform(listOf(0), operation)
            assertEquals(operation != Command.CopySelectionHere, cancelled.editor.allowAdvanced)
            event { cancelled.editor.requestPreview(plan) }
            waitForEditPreview(cancelled.preview)
            val preview = assertNotNull(cancelled.preview.image).toPixelMap()
            assertEquals(source, preview[3, 3].toArgb())
            assertEquals(red, preview[23, 3].toArgb())
            assertEquals(0, preview[26, 6].toArgb())
            assertEquals(red, pixel(3, 3))
            assertEquals(0, pixel(23, 3))
            event {
                assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
                controller.key(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            }
            assertNull(controller.modal)
            assertNull(cancelled.preview.image)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals(ring, state.document.selection)
            assertEquals(red, pixel(3, 3))
            assertEquals(0, pixel(23, 3))

            event { state.tool = StudioTool.Select }
            val active = openTransform(listOf(0), operation)
            event {
                cancelled.editor.apply(plan)
                cancelled.editor.dismiss()
                assertSame(active, controller.modal)
                assertEquals(StudioTool.Select, state.tool)
                repeat(2) {
                    val down = KeyEvent(Key.DirectionRight, KeyEventType.KeyDown, isShiftPressed = true)
                    assertTrue(controller.key(down))
                    controller.key(KeyEvent(Key.DirectionRight, KeyEventType.KeyUp, isShiftPressed = true))
                }
                assertTrue(controller.key(KeyEvent(Key.Enter, KeyEventType.KeyDown)))
                controller.key(KeyEvent(Key.Enter, KeyEventType.KeyUp))
            }
            waitForIo()
            assertNull(session.error)
            assertNull(controller.modal)
            assertNull(state.document.selection)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals(source, pixel(3, 3))
            assertEquals(red, pixel(23, 3))
            assertEquals(0, pixel(26, 6))
            edit { command(Command.Undo) }
            assertEquals(ring, state.document.selection)
            assertEquals(red, pixel(3, 3))
            assertEquals(0, pixel(23, 3))
        }
    }

    @Test
    fun emptySelectionPixelsNeverOpenATransformOrInsertALayer() {
        event { session.create(32, 16, transparent = true) }
        waitForIo()
        edit {
            state.color = Color.Red
            state.diameter = 4f
            down(4f, 8f, 1f, StudioTool.Brush)
            up()
        }
        edit {
            state.tool = StudioTool.Select
            down(16f, 4f, 1f, StudioTool.Select)
            move(28f, 12f, 1f)
            up()
        }
        val before = state.document
        assertNotNull(before.selection)
        for (operation in listOf(
            Command.CopySelectionHere, Command.CutSelectionHere, Command.CopySelectionNew, Command.CutSelectionNew,
        )) {
            assertTrue(state.available(operation))
            event { controller.execute(operation) }
            waitForIo()
            assertNull(session.error)
            assertNull(controller.modal)
            assertEquals(StudioTool.Select, state.tool)
            assertEquals(before.selection, state.document.selection)
            assertEquals(before.layers.map { it.id }, state.document.layers.map { it.id })
            assertEquals(before.active, state.document.active)
            assertEquals(Color.Red.toArgb(), pixel(4, 8))
        }
    }

    @Test
    fun copyingSelectionFromAlphaLockStartsTransformOnTheNewLayerOnly() {
        copySelectionFromProtectedLayer(LayerEdit.AlphaLock(1, true))
    }

    @Test
    fun copyingSelectionFromLockedPaintStartsTransformOnTheNewLayerOnly() {
        copySelectionFromProtectedLayer(LayerEdit.Lock(1, true))
    }

    private fun copySelectionFromProtectedLayer(lock: LayerEdit) {
        selectFirstTwoDots()
        edit { layer(lock) }
        fun checkSource() {
            val layer = state.document.layers[1]
            assertEquals(lock is LayerEdit.Lock, layer.locked)
            assertEquals(lock is LayerEdit.AlphaLock, layer.alphaLocked)
        }
        checkSource()
        edit {
            down(1f, 2f, 1f, StudioTool.Select)
            move(23f, 14f, 1f)
            up()
        }
        val selection = assertNotNull(state.document.selection)
        event { state.tool = StudioTool.Select }
        for (command in listOf(
            Command.CutSelectionNew, Command.CopySelectionHere, Command.CutSelectionHere, Command.EraseSelection,
        )) assertFalse(state.available(command), command.name)
        val history = undoCount()
        val modal = openTransform(listOf(2), Command.CopySelectionNew)
        checkSource()
        assertFalse(state.document.layers[2].locked)
        assertFalse(state.document.layers[2].alphaLocked)
        assertNull(state.document.selection)
        event { modal.editor.dismiss() }
        waitForIo()
        assertNull(controller.modal)
        assertEquals(history + 1, undoCount())
        edit { command(Command.Undo) }
        assertEquals(selection, state.document.selection)
        assertEquals(1, state.document.active)
        checkSource()
        assertFilterDots(Color.Red, Color.Green, Color.Blue)
    }

    @Test
    fun selectionToNewLayerTransformsOnlyTheInsertedLayerAndPreservesSeparateUndoSteps() {
        selectFirstTwoDots()
        edit {
            down(1f, 2f, 1f, StudioTool.Select)
            move(23f, 14f, 1f)
            up()
        }
        val selection = assertNotNull(state.document.selection)
        for (operation in listOf(Command.CopySelectionNew, Command.CutSelectionNew)) {
            event {
                state.tool = StudioTool.Select
                state.markedLayerIds = setOf(state.document.layers.first().id)
            }
            val modal = openTransform(listOf(2), operation)
            assertTrue(state.markedLayerIds.isEmpty())
            assertNull(state.document.selection)
            assertEquals(2, state.document.active)
            assertEquals(4, state.document.layers.size)
            assertFilterDots(Color.Red, Color.Green, Color.Blue)
            event { modal.editor.apply(StudioTransform(tx = 6f)) }
            waitForIo()
            assertNull(session.error)
            assertNull(controller.modal)
            assertEquals(StudioTool.Brush, state.tool)
            val source = if (operation == Command.CopySelectionNew) Color.Green else Color.Transparent
            assertFilterDots(Color.Red, source, Color.Blue)
            assertEquals(Color.Green.toArgb(), pixel(24, 8))
            edit { command(Command.Undo) }
            assertNull(state.document.selection)
            assertEquals(4, state.document.layers.size)
            assertFilterDots(Color.Red, Color.Green, Color.Blue)
            edit { command(Command.Undo) }
            assertEquals(selection, state.document.selection)
            assertEquals(1, state.document.active)
            assertEquals(3, state.document.layers.size)
            assertFilterDots(Color.Red, Color.Green, Color.Blue)
        }
    }

    @Test
    fun polygonCoordinatesAreSnapshottedAndQuickNewLayerActionsRestoreTheMaskOnUndo() {
        event { session.create(32, 32, transparent = true) }
        waitForIo()
        val initial = state.document
        edit {
            val points = intArrayOf(1, 1, 8, 1, 8, 8, 1, 8)
            selectLasso(points, initial)
            points.fill(0)
        }
        assertIs<SelectionShape.Lasso>(state.document.selection?.shape)
        event { controller.execute(Command.InvertSelection) }
        waitForIo()
        assertNull(session.error)
        val mask = assertNotNull(state.document.selection)
        assertIs<SelectionShape.Compound>(mask.shape)
        edit {
            state.color = Color.Red
            down(20f, 20f, 1f, StudioTool.Fill)
            up()
        }
        assertEquals(0, pixel(5, 5))
        assertEquals(Color.Red.toArgb(), pixel(20, 20))
        for (operation in listOf(Command.CopySelectionNew, Command.CutSelectionNew)) {
            event { state.tool = StudioTool.SelectPolygon }
            val modal = openTransform(listOf(1), operation)
            assertNull(state.document.selection)
            assertEquals(1, state.document.active)
            assertEquals(2, state.document.layers.size)
            val inserted = state.document
            event { modal.editor.dismiss() }
            assertNull(controller.modal)
            assertEquals(StudioTool.Brush, state.tool)
            assertEquals(inserted, state.document)
            assertEquals(0, pixel(5, 5))
            assertEquals(Color.Red.toArgb(), pixel(20, 20))
            edit { command(Command.Undo) }
            assertEquals(mask, state.document.selection)
            assertEquals(0, state.document.active)
            assertEquals(1, state.document.layers.size)
        }
        event { session.create(32, 32, transparent = true) }
        waitForIo()
        edit { selectLasso(intArrayOf(1, 1, 8, 1, 8, 8), initial) }
        assertNull(state.document.selection)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun ctrlAReplacesWithLayerAlphaWhileOtherShortcutsCombineSelectCanvasAndSave() {
        event { session.create(64, 32, transparent = true) }
        waitForIo()
        fun press(key: Key, ctrl: Boolean = false) {
            event {
                assertTrue(controller.key(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl)))
                controller.key(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
            }
            // Saving a slot runs exclusively. Wait for it before queuing a barrier for ordinary commands.
            waitForIo()
            edit {}
        }
        edit {
            state.shortcuts = StudioShortcuts.decode("select_all_canvas\tF6\nlayer_to_selection\tF7\nselection_save\tF8")
            down(5f, 4f, 1f, StudioTool.Select)
            move(25f, 24f, 1f)
            up()
        }
        edit {
            state.color = Color.Red
            down(14f, 15f, 1f, StudioTool.Fill)
            up()
        }
        assertEquals(Color.Red.toArgb(), pixel(14, 15))
        assertEquals(0, pixel(4, 4))
        press(Key.F6)
        assertEquals(CanvasArea(0, 0, 64, 32), state.document.selection)
        event { state.selectionMode = 2 } // subtract
        press(Key.A, ctrl = true)
        val content = assertNotNull(state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(24, 23))
        assertEquals(0, pixel(25, 24))
        assertEquals(listOf(5, 4, 20, 20), listOf(content.x, content.y, content.width, content.height))
        event { controller.nextSelectionName = "Selection 1" }
        press(Key.F8)
        val saved = state.savedSelections.items.single()
        assertEquals("Selection 1", saved.name)
        press(Key.F7)
        assertNull(state.document.selection)
        assertFalse(state.available(Command.SaveSelection))
        press(Key.F8)
        assertNull(session.error)
        assertNull(state.document.selection)
        assertEquals(listOf(saved), state.savedSelections.items)
        event { session.editSavedSelection(SavedSelectionEdit.Load(saved.id, 0)) }
        waitForIo()
        assertNull(session.error)
        assertEquals(content, state.document.selection)
        edit { command(Command.Clear) }
        press(Key.A, ctrl = true)
        assertNull(state.document.selection)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun selectionModeShortcutsChangeTheNextRectangleAndCycleOnlySelectionSampling() {
        event {
            state.shortcuts = StudioShortcuts.decode(
                "selection_replace\tF4\nselection_add\tF5\nselection_sub\tF6\n" +
                    "selection_intersect\tF7\nselection_sample\tF8",
            )
        }
        fun press(key: Key) = event {
            assertTrue(controller.key(KeyEvent(key, KeyEventType.KeyDown)))
            controller.key(KeyEvent(key, KeyEventType.KeyUp))
        }
        fun rectangle(left: Float, right: Float) {
            edit {
                down(left, 30f, 1f, StudioTool.Select)
                move(right, 60f, 1f)
                up()
            }
        }
        rectangle(20f, 50f)
        val first = assertNotNull(state.document.selection)
        press(Key.F5)
        rectangle(80f, 110f)
        assertEquals(first.width + 60, state.document.selection?.width)
        press(Key.F6)
        rectangle(70f, 120f)
        assertEquals(first, state.document.selection)
        press(Key.F7)
        rectangle(80f, 110f)
        assertNull(state.document.selection)
        press(Key.F4)
        rectangle(20f, 50f)
        assertEquals(first, state.document.selection)
        val before = state.sampling.fill
        press(Key.F8)
        assertEquals(LayerSampling.CURRENT, state.selectionOptions.sampleLayers)
        press(Key.F8)
        assertEquals(LayerSampling.ALL, state.selectionOptions.sampleLayers)
        assertEquals(before, state.sampling.fill)
        assertEquals(first, state.document.selection)
        assertFalse(state.document.modified)
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun shapeSelectionUsesTheLastModeKeyBeforeReleaseAndEscapeKeepsThePreviousMask() {
        fun press(key: Key) {
            assertTrue(controller.key(KeyEvent(key, KeyEventType.KeyDown)))
            controller.key(KeyEvent(key, KeyEventType.KeyUp))
        }
        edit {
            state.shortcuts = StudioShortcuts.decode("selection_add\tF5\nselection_intersect\tF7")
            state.tool = StudioTool.Select
            down(20f, 30f, 1f, state.tool)
            move(50f, 60f, 1f)
            up()
        }
        val first = assertNotNull(state.document.selection)
        val history = undoCount()
        for (tool in listOf(StudioTool.Select, StudioTool.SelectEllipse)) {
            edit {
                state.tool = tool
                state.selectionMode = 0
                down(80f, 30f, 1f, tool)
                move(110f, 60f, 1f)
                val preview = assertNotNull(state.selectionPreview)
                press(Key.F7)
                press(Key.F5)
                assertEquals(1, state.selectionMode)
                assertEquals(preview, state.selectionPreview)
                assertEquals(first, state.document.selection)
                up()
                state.selectionMode = 0 // The worker must use the mode captured on release.
            }
            val combined = assertNotNull(state.document.selection)
            assertEquals(20, combined.x)
            assertEquals(90, combined.width)
            assertEquals(history + 1, undoCount())
            edit {
                down(220f, 30f, 1f, tool)
                move(250f, 60f, 1f)
                press(Key.F7)
                press(Key.Escape)
                assertNull(state.selectionPreview)
                assertFalse(drawing)
            }
            assertEquals(combined, state.document.selection)
            assertEquals(history + 1, undoCount())
            edit { command(Command.Undo) }
            assertEquals(first, state.document.selection)
            assertEquals(history, undoCount())
        }
    }

    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    @Test
    fun selectionKeysAccumulateWithoutChangingSliderValuesOrDirtyingTheProject() {
        event { session.create(96, 96, transparent = true) }
        waitForIo()
        val options = SelectionOptions(expand = 2, smooth = 3, feather = 1)
        edit {
            state.shortcuts = StudioShortcuts.decode(
                "selection_expand\tF6\nselection_contract\tF7\nselection_smooth\tF8\nselection_feather\tF9",
            )
            state.selectionOptions = options
            down(28f, 28f, 1f, StudioTool.Select)
            move(64f, 64f, 1f)
            up()
        }
        val original = assertNotNull(state.document.selection)
        fun press(key: Key) {
            event {
                assertTrue(controller.key(KeyEvent(key, KeyEventType.KeyDown)))
                controller.key(KeyEvent(key, KeyEventType.KeyUp))
            }
            waitForIo()
            assertNull(session.error)
            assertEquals(options, state.selectionOptions)
            assertFalse(state.document.modified)
        }
        press(Key.F6)
        val grown = assertNotNull(state.document.selection)
        assertEquals(original.width + 8, grown.width)
        press(Key.F6)
        assertEquals(original.width + 16, state.document.selection?.width)
        press(Key.F7)
        assertEquals(grown.width, state.document.selection?.width)
        val shrunk = state.document.selection
        press(Key.F8)
        val smoothed = assertNotNull(state.document.selection)
        press(Key.F9)
        assertEquals(smoothed.width + 16, state.document.selection?.width)
        edit { command(Command.Undo) }
        assertEquals(smoothed, state.document.selection)
        edit { command(Command.Undo) }
        assertEquals(shrunk, state.document.selection)
        edit { command(Command.Redo) }
        assertEquals(smoothed, state.document.selection)
        assertFalse(state.document.modified)
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun escapeClosesSelectionHistoryBeforeDiscardingPolygonVertices() {
        event {
            val original = state.document
            session.startSelectionDraft()
            assertTrue(state.savedSelections.open)
            state.guidePanelOpen = true
            assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            assertFalse(state.guidePanelOpen)
            assertTrue(state.savedSelections.open)
            assertEquals(3, state.lasso.count)
            assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            assertFalse(state.savedSelections.open)
            assertEquals(3, state.lasso.count)
            assertTrue(state.lasso.canFinish)
            controller.key(KeyEvent(Key.Escape, KeyEventType.KeyUp))
            assertTrue(state.lasso.canFinish)
            assertTrue(controller.key(KeyEvent(Key.Escape, KeyEventType.KeyDown)))
            assertFalse(state.lasso.active)
            assertSame(original, state.document)
        }
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun editingSavedSelectionsKeepsAnUnfinishedPolygonAndUsesTheLoadedMask() {
        val library = state.savedSelections
        edit {
            state.tool = StudioTool.Select
            down(20f, 30f, 1f, StudioTool.Select)
            move(70f, 60f, 1f)
            up()
        }
        val region = assertNotNull(state.document.selection)
        event { session.editSavedSelection(SavedSelectionEdit.Save("Corner")) }
        waitForIo()
        val id = library.items.single().id
        edit { command(Command.Deselect) }
        event {
            session.startSelectionDraft()
            session.editSavedSelection(SavedSelectionEdit.Rename(id, "Keep"))
            assertTrue(state.busy)
            assertTrue(controller.key(KeyEvent(Key.Enter, KeyEventType.KeyDown)))
            assertEquals(3, state.lasso.count)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals("Keep", library.items.single().name)
        event { session.editSavedSelection(SavedSelectionEdit.Load(id, 0)) }
        waitForIo()
        assertNull(session.error)
        assertEquals(region, state.document.selection)
        event { session.editSavedSelection(SavedSelectionEdit.Delete("unknown")) }
        waitForIo()
        assertNotNull(session.error)
        assertEquals(region, state.document.selection)
        assertEquals(3, state.lasso.count)
        event {
            session.error = null
            session.editSavedSelection(SavedSelectionEdit.Delete(id))
        }
        waitForIo()
        assertNull(session.error)
        assertTrue(library.items.isEmpty())
        edit {
            state.selectionMode = 1
            controller.execute(Command.FinishLasso)
        }
        assertFalse(state.lasso.active)
        val combined = assertNotNull(state.document.selection)
        assertEquals(region.x, combined.x)
        assertEquals(region.y, combined.y)
        assertTrue(combined.width > 200 && combined.height > 150)
    }

    @Test
    fun storedSelectionFollowsProjectHistoryAndRemainsUsableAfterReopen() {
        val library = state.savedSelections
        val file = File(directory, "selection.revp")
        fun apply(action: SavedSelectionEdit) {
            event { session.editSavedSelection(action) }
            waitForIo()
            assertNull(session.error)
        }
        edit {
            state.tool = StudioTool.Select
            down(140f, 80f, 1f, StudioTool.Select)
            move(580f, 410f, 1f)
            up()
        }
        val region = assertNotNull(state.document.selection)
        event {
            session.error = SessionError(Res.string.file_error)
            session.editSavedSelection(SavedSelectionEdit.Save("Blocked"))
            assertFalse(state.busy)
            session.error = null
        }
        apply(SavedSelectionEdit.Save("Window"))
        val first = library.items.single()
        assertTrue(state.document.modified)
        assertEquals(64, first.thumbnail?.width)
        apply(SavedSelectionEdit.Rename(first.id, "Window 🖋"))
        edit { command(Command.Undo) }
        assertEquals("Window", library.items.single().name)
        edit { command(Command.Redo) }
        assertEquals("Window 🖋", library.items.single().name)
        event { session.save(file) }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.modified)
        edit { command(Command.Deselect) }
        apply(SavedSelectionEdit.Load(first.id, 0))
        assertEquals(region, state.document.selection)
        assertFalse(state.document.modified)
        event {
            library.open = true
            session.create(32, 32, transparent = true)
        }
        waitForIo()
        assertFalse(library.open)
        assertTrue(library.items.isEmpty())
        event { session.open(file) }
        waitForIo()
        assertNull(session.error)
        assertEquals(first.id, library.items.single().id)
        assertEquals("Window 🖋", library.items.single().name)
        assertNull(state.document.selection)
        apply(SavedSelectionEdit.Load(first.id, 0))
        assertEquals(region, state.document.selection)
        val preview = library.items.single().thumbnail
        edit {
            state.color = Color.Red
            down(200f, 200f, 1f, StudioTool.Fill)
            up()
        }
        assertSame(preview, library.items.single().thumbnail)
        assertEquals(Color.Red.toArgb(), pixel(200, 200))
        assertEquals(0, pixel(10, 10))
        apply(SavedSelectionEdit.Delete(first.id))
        assertTrue(library.items.isEmpty())
        event { session.editSavedSelection(SavedSelectionEdit.Rename(first.id, "stale")) }
        waitForIo()
        assertNotNull(session.error)
        assertTrue(library.items.isEmpty())
        event { session.error = null }
        edit { command(Command.Undo) }
        assertEquals("Window 🖋", library.items.single().name)
    }

    @Test
    fun flipLayerKeysUseInkBoundsAndNeverMirrorTheCanvasSelection() {
        val file = File(directory, "corners.png")
        val image = BufferedImage(32, 24, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(3, 4, Color.Red.toArgb())
        image.setRGB(13, 4, Color.Blue.toArgb())
        image.setRGB(3, 18, Color.Green.toArgb())
        assertTrue(ImageIO.write(image, "png", file))
        event { session.open(file) }
        waitForIo()
        edit {
            state.shortcuts = StudioShortcuts.decode("layer_flip_h\tF5\nlayer_flip_v\tF6")
            down(1f, 2f, 1f, StudioTool.Select)
            move(8f, 9f, 1f)
            up()
        }
        val area = assertNotNull(state.document.selection)
        val id = state.document.current!!.id
        pressEditorKey(Key.F5)
        edit {}
        assertEquals(area, state.document.selection)
        assertEquals(Color.Blue.toArgb(), pixel(3, 4))
        assertEquals(Color.Red.toArgb(), pixel(13, 4))
        assertEquals(Color.Green.toArgb(), pixel(13, 18))
        edit { command(Command.Undo) }
        assertEquals(Color.Green.toArgb(), pixel(3, 18))
        pressEditorKey(Key.F6)
        edit {}
        assertEquals(area, state.document.selection)
        assertEquals(id, state.document.current!!.id)
        assertEquals(Color.Green.toArgb(), pixel(3, 4))
        assertEquals(Color.Red.toArgb(), pixel(3, 18))
        assertEquals(Color.Blue.toArgb(), pixel(13, 18))
        edit { command(Command.Undo) }
        assertEquals(Color.Blue.toArgb(), pixel(13, 4))
        edit { command(Command.Redo) }
        assertEquals(Color.Blue.toArgb(), pixel(13, 18))
        assertEquals(area, state.document.selection)
        edit { command(Command.AddLayer) }
        edit {
            layer(LayerEdit.Select(0))
            controller.execute(Command.FlipLayerH)
        }
        assertEquals(Color.Blue.toArgb(), pixel(13, 18))
    }

    @Test
    fun layerOpacityShortcutsAccumulateOnTheWorkerAndRespectTheSelectionAndHistory() {
        prepareSelectionErase()
        val area = state.document.selection
        val history = undoCount()
        val brush = state.brushOpacity
        event { state.shortcuts = StudioShortcuts.decode("layer_opacity_inc\tF5\nlayer_opacity_dec\tF6") }
        fun checkOpacity(value: Int) {
            assertEquals(value, state.document.current!!.opacity)
            assertEquals(value, pixel(2, 2) ushr 24)
            assertEquals(value, pixel(10, 10) ushr 24)
            assertEquals(area, state.document.selection)
            assertEquals(brush, state.brushOpacity)
        }
        pressEditorKey(Key.F5)
        edit {}
        assertEquals(history, undoCount())
        pressEditorKey(Key.F6)
        edit {}
        checkOpacity(229)
        edit {
            // The event thread cannot see either worker update until this block returns.
            repeat(2) { controller.execute(Command.DecreaseLayerOpacity) }
        }
        checkOpacity(177)
        assertEquals(history + 3, undoCount())
        edit { command(Command.Undo) }
        checkOpacity(203)
        edit { command(Command.Redo) }
        checkOpacity(177)
        pressEditorKey(Key.F5)
        edit {}
        checkOpacity(202)
        edit { layer(LayerEdit.Opacity(0, 1)) }
        val almostClear = undoCount()
        edit { repeat(2) { command(Command.DecreaseLayerOpacity) } }
        checkOpacity(0)
        assertEquals(almostClear + 1, undoCount())
        edit { command(Command.Undo) }
        checkOpacity(1)
    }

    @Test
    fun maskOpacityShortcutsAndSlidersNeverWriteOrPreviewHostOpacity() {
        prepareSelectionErase()
        edit { layer(LayerEdit.Opacity(0, 127)) }
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        val original = pixel(2, 2)
        val history = undoCount()
        fun checkMask(value: Int) {
            val layer = state.document.current!!
            assertEquals(127, layer.opacity)
            assertTrue(layer.node.maskSelected)
            assertEquals(value, layer.targetOpacity)
            assertEquals(original, pixel(2, 2))
        }
        edit { repeat(2) { controller.execute(Command.DecreaseLayerOpacity) } }
        checkMask(203)
        edit { command(Command.Undo) }
        checkMask(229)
        edit { command(Command.Redo) }
        checkMask(203)
        edit {
            val drag = state.layerOpacity.begin(0, state.document.current!!.id)
            assertEquals(203, drag.value)
            drag.change(30)
            drag.change(50)
            drag.finish(::layer)
        }
        checkMask(50)
        assertEquals(history + 3, undoCount())
        edit {
            layer(LayerEdit.Select(0))
            layer(LayerEdit.Opacity(0, 98, mask = true))
            controller.execute(Command.DecreaseLayerOpacity)
        }
        val host = state.document.current!!
        assertEquals(127, host.targetOpacity)
        assertEquals(50, host.node.maskOpacity)
        assertEquals(history + 3, undoCount())
    }

    @Test
    fun layerOpacityShortcutsRejectQueuedSwitchesBetweenRowsAndMaskTargets() {
        edit { command(Command.AddLayer) }
        edit { layer(LayerEdit.Node(1, NodeAction.AddMask)) }
        edit { layer(LayerEdit.Select(1)) }
        val history = undoCount()
        edit {
            layer(LayerEdit.Node(1, NodeAction.SelectMask))
            controller.execute(Command.DecreaseLayerOpacity)
        }
        assertTrue(state.document.current!!.node.maskSelected)
        assertEquals(history, undoCount())
        edit { layer(LayerEdit.Select(1)) }
        edit {
            layer(LayerEdit.Select(0))
            controller.execute(Command.DecreaseLayerOpacity)
        }
        assertEquals(0, state.document.active)
        assertEquals(listOf(255, 255), state.document.layers.map { it.opacity })
        assertEquals(history, undoCount())
    }

    @Test
    fun layerPropertyKeysSwitchExclusiveAlphaModesInOneHistoryStep() {
        event {
            state.shortcuts = StudioShortcuts.decode("layer_clip\tF5\nlayer_inherit\tF6")
            session.create(24, 16, transparent = true)
        }
        waitForIo()
        assertFalse(state.available(Command.ClipLayer))
        assertFalse(state.available(Command.InheritAlpha))
        edit { command(Command.AddLayer) }
        val id = state.document.current!!.id
        val history = undoCount()
        fun checkMode(mode: LayerAlpha) {
            assertEquals(id, state.document.current!!.id)
            assertEquals(mode, state.document.current!!.node.alpha)
        }
        pressEditorKey(Key.F5)
        edit {}
        checkMode(LayerAlpha.Clip)
        pressEditorKey(Key.F6)
        edit {}
        checkMode(LayerAlpha.Inherit)
        assertEquals(history + 2, undoCount())
        edit { command(Command.Undo) }
        checkMode(LayerAlpha.Clip)
        edit { command(Command.Redo) }
        checkMode(LayerAlpha.Inherit)
        pressEditorKey(Key.F6)
        edit {}
        checkMode(LayerAlpha.Normal)
    }

    @Test
    fun localSelectionMaskShortcutKeepsItsSourceThroughSwitchesUndoAndReload() {
        prepareSelectionErase()
        val host = state.document.current!!.id
        val original = state.document.selection
        val library = state.savedSelections
        event { state.shortcuts = checkNotNull(StudioShortcuts.decodeOrNull("layer_add_selection_mask\tF5")) }
        assertTrue(state.available(Command.AddSelectionMask))
        pressEditorKey(Key.F5)
        edit {}
        val item = library.items.single()
        assertEquals(host, item.hostId)
        assertTrue(library.open)
        assertFalse(state.document.current!!.node.hasMask)
        assertEquals(original, state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        event { library.open = false }
        edit { command(Command.Deselect) }
        assertFalse(state.available(Command.AddSelectionMask))
        event { session.editSavedSelection(SavedSelectionEdit.Load(item.id, 0)) }
        waitForIo()
        assertNull(session.error)
        assertEquals(original, state.document.selection)
        edit { command(Command.AddLayer) }
        assertEquals(listOf("ora", "revp"), state.pickerExtensions(Command.SaveAs))
        event {
            session.layer(LayerEdit.Select(0))
            controller.execute(Command.AddSelectionMask)
        }
        waitForIo()
        assertNull(session.error)
        assertEquals(host, state.document.current!!.id)
        assertEquals(listOf(item), library.items)
        event { session.editSavedSelection(SavedSelectionEdit.Delete(item.id)) }
        waitForIo()
        assertNull(session.error)
        assertTrue(library.items.isEmpty())
        assertTrue("revp" in state.pickerExtensions(Command.SaveAs))
        edit { command(Command.Undo) }
        assertEquals(host, library.items.single().hostId)
        assertEquals(original, state.document.selection)
    }

    @Test
    fun groupSelectionShortcutKeepsTheHostAcrossFlattenAndUndo() {
        prepareSelectionErase()
        val original = state.document.selection
        edit { layer(LayerEdit.Node(0, NodeAction.Group, name = "Group")) }
        val group = state.document.current!!
        assertTrue(group.node.group)
        event { state.shortcuts = checkNotNull(StudioShortcuts.decodeOrNull("layer_add_selection_mask\tF5")) }
        pressEditorKey(Key.F5)
        edit {}
        val item = state.savedSelections.items.single()
        assertEquals(group.id, item.hostId)
        assertEquals(group.name, item.name)
        assertEquals(original, state.document.selection)
        event { state.savedSelections.open = false }
        edit { command(Command.Deselect) }
        edit { command(Command.FlattenGroup) }
        assertTrue(state.document.current!!.node.paint)
        assertEquals(item.hostId, state.document.current!!.id)
        edit { command(Command.Undo) }
        assertTrue(state.document.current!!.node.group)
        event { session.editSavedSelection(SavedSelectionEdit.Load(item.id, 0)) }
        waitForIo()
        assertNull(session.error)
        assertEquals(original, state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    @Test
    fun layerStackKeysKeepPixelsAndSelectionWhenGroupingMovingAndFlattening() {
        prepareSelectionErase()
        val selection = state.document.selection
        val ink = state.document.current!!.id
        edit {
            groupLabel = "Team"
            state.shortcuts = checkNotNull(StudioShortcuts.decodeOrNull(
                "layer_new_group\tF5\nlayer_prev\tF6\nlayer_next\tF7\nlayer_move_up\tF8\n" +
                    "layer_move_down\tF9\nlayer_move_out\tF10\nlayer_flatten_group\tF4",
            ))
            command(Command.AddLayer)
        }
        val other = state.document.current!!.id
        fun press(key: Key) {
            pressEditorKey(key)
            edit {}
        }
        press(Key.F9)
        assertEquals(listOf(other, ink), state.document.layers.map { it.id })
        press(Key.F8)
        assertEquals(listOf(ink, other), state.document.layers.map { it.id })
        event { state.markedLayerIds = setOf(ink, other) }
        press(Key.F5)
        val group = state.document.current!!
        assertTrue(group.node.group)
        assertEquals("Team", group.name)
        assertEquals(listOf(1, 1, 0), state.document.layers.map { it.node.depth })
        assertTrue(state.markedLayerIds.isEmpty())
        val history = undoCount()
        press(Key.F6)
        assertEquals(other, state.document.current!!.id)
        assertEquals(history, undoCount())
        press(Key.F10)
        assertEquals(listOf(ink, group.id, other), state.document.layers.map { it.id })
        assertEquals(listOf(1, 0, 0), state.document.layers.map { it.node.depth })
        edit { command(Command.Undo) }
        assertEquals(other, state.document.current!!.id)
        press(Key.F7)
        assertEquals(group.id, state.document.current!!.id)
        press(Key.F4)
        assertEquals(1, state.document.layers.size)
        assertTrue(state.document.current!!.node.paint)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertEquals(selection, state.document.selection)
        edit { command(Command.Undo) }
        assertEquals(listOf(ink, other, group.id), state.document.layers.map { it.id })
        assertTrue(state.document.current!!.node.group)
        assertEquals(selection, state.document.selection)
        edit {
            layer(LayerEdit.Select(0))
            controller.execute(Command.FlattenGroup)
        }
        assertEquals(ink, state.document.current!!.id)
        assertEquals(3, state.document.layers.size)
    }

    @Test
    fun layerPropertyMaskKeysKeepTheHostAndSelectionThroughRemovalAndUndo() {
        prepareSelectionErase()
        val selection = state.document.selection
        val host = state.document.current!!.id
        event {
            state.shortcuts = StudioShortcuts.decode(
                "layer_add_mask\tF5\nlayer_invert_mask\tF6\nlayer_lock\tF7\nlayer_toggle_vis\tF8\nlayer_remove_mask\tF9",
            )
        }
        fun press(key: Key) {
            pressEditorKey(key)
            edit {}
        }
        press(Key.F5)
        assertTrue(state.document.current!!.node.maskSelected)
        press(Key.F6)
        assertEquals(0, pixel(2, 2))
        assertEquals(0, pixel(10, 10))
        press(Key.F7)
        assertTrue(state.document.current!!.node.maskLocked)
        assertFalse(state.document.current!!.locked)
        val lockedHistory = undoCount()
        press(Key.F9)
        assertEquals(lockedHistory, undoCount())
        press(Key.F8)
        assertEquals(false, state.document.current!!.node.maskEnabled)
        assertTrue(state.document.current!!.visible)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        press(Key.F8)
        press(Key.F7)
        edit { layer(LayerEdit.Select(0)) }
        val history = undoCount()
        press(Key.F5)
        assertTrue(state.document.current!!.node.maskSelected)
        assertEquals(history, undoCount())
        assertEquals(0, pixel(10, 10))
        press(Key.F9)
        assertFalse(state.document.current!!.node.hasMask)
        assertEquals(host, state.document.current!!.id)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        edit { command(Command.Undo) }
        assertTrue(state.document.current!!.node.maskSelected)
        assertEquals(0, pixel(10, 10))
        assertEquals(selection, state.document.selection)
    }

    @Test
    fun layerPropertyStampAndSoloShortcutsKeepSourceRowsAndNeverFollowAQueuedSwitch() {
        prepareSelectionErase()
        edit {
            state.shortcuts = StudioShortcuts.decode("layer_stamp\tF6\nlayer_solo\tF7\nlayer_alpha_lock\tF8")
            stampLabel = "Projected"
            command(Command.AddLayer)
        }
        val sources = state.document.layers
        pressEditorKey(Key.F7)
        edit {}
        assertEquals(FrameMode.CURRENT, state.flipbook.display.mode)
        assertEquals(0, pixel(2, 2))
        pressEditorKey(Key.F7)
        edit {}
        assertEquals(FrameMode.ALL, state.flipbook.display.mode)
        assertEquals(sources, state.document.layers)
        pressEditorKey(Key.F6)
        edit {}
        // The projection edit regenerates thumbnails, even for unchanged source layers.
        assertEquals(sources.map { it.copy(preview = null) },
            state.document.layers.dropLast(1).map { it.copy(preview = null) })
        assertEquals("Projected", state.document.current!!.name)
        edit { layer(LayerEdit.Show(0, false)) }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        pressEditorKey(Key.F8)
        edit {}
        assertTrue(state.document.current!!.alphaLocked)
        val history = undoCount()
        edit {
            layer(LayerEdit.Select(1))
            controller.execute(Command.ToggleLayerLock)
            controller.execute(Command.ToggleLayerVisibility)
            controller.execute(Command.StampVisible)
        }
        assertEquals(1, state.document.active)
        assertEquals(history, undoCount())
        assertEquals(3, state.document.layers.size)
        assertTrue(state.document.layers.all { !it.locked })
        assertTrue(state.document.layers.last().visible)
    }

    @Test
    fun layerPropertyApplyMaskKeyBakesOnlyTheFocusedMaskAndUndoRestoresIt() {
        prepareSelectionErase()
        val area = state.document.selection
        val host = state.document.current!!.id
        edit {
            state.shortcuts = StudioShortcuts.decode("layer_mask_apply\tF7")
            layer(LayerEdit.Node(0, NodeAction.AddMask))
        }
        edit { layer(LayerEdit.Node(0, NodeAction.InvertMask)) }
        edit { layer(LayerEdit.Select(0)) }
        val history = undoCount()
        pressEditorKey(Key.F7)
        edit {}
        assertEquals(Res.string.shortcut_unavailable, state.actions.message)
        assertTrue(state.document.current!!.node.hasMask)
        assertEquals(history, undoCount())
        edit { layer(LayerEdit.Node(0, NodeAction.SelectMask)) }
        pressEditorKey(Key.F7)
        edit {}
        assertEquals(history + 1, undoCount())
        assertEquals(host, state.document.layers.single().id)
        assertFalse(state.document.current!!.node.hasMask)
        assertEquals(area, state.document.selection)
        assertEquals(0, pixel(2, 2))
        assertEquals(0, pixel(10, 10))
        edit { command(Command.Undo) }
        assertTrue(state.document.current!!.node.maskSelected)
        edit { layer(LayerEdit.Node(0, NodeAction.EnableMask, 0)) }
        assertFalse(state.available(Command.ApplyMask))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
    }

    @Test
    fun layerPropertyKeysRejectQueuedLayerAndMaskFocusChanges() {
        event { session.create(24, 16, transparent = true) }
        waitForIo()
        edit { command(Command.AddLayer) }
        edit { layer(LayerEdit.Node(1, NodeAction.AddMask)) }
        val history = undoCount()
        assertTrue(state.available(Command.ApplyMask))
        assertFalse(state.available(Command.ClipLayer))
        assertFalse(state.available(Command.InheritAlpha))
        edit {
            layer(LayerEdit.Select(0))
            controller.execute(Command.ApplyMask)
        }
        assertEquals(0, state.document.active)
        assertTrue(state.document.layers[1].node.hasMask)
        edit { layer(LayerEdit.Select(1)) }
        assertTrue(state.available(Command.ClipLayer))
        edit {
            layer(LayerEdit.Node(1, NodeAction.SelectMask))
            controller.execute(Command.ClipLayer)
        }
        assertTrue(state.document.current!!.node.maskSelected)
        assertEquals(LayerAlpha.Normal, state.document.current!!.node.alpha)
        assertEquals(history, undoCount())
    }

    @Test
    fun deleteLayerKeysRespectMaskFocusSelectionAndHistory() {
        prepareSelectionErase()
        val area = state.document.selection
        val host = state.document.current!!.id
        assertFalse(state.available(Command.DeleteLayer))
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        edit { layer(LayerEdit.Node(0, NodeAction.InvertMask)) }
        assertEquals(0, pixel(2, 2))
        assertFalse(state.available(Command.EraseSelection))
        edit { controller.execute(Command.EraseSelection) }
        assertEquals(0, pixel(10, 10))
        edit { controller.execute(Command.Clear) }
        assertEquals(Res.string.layer_mask_toast_cleared, state.actions.message)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(area, state.document.selection)
        edit { command(Command.Undo) }
        assertEquals(0, pixel(2, 2))
        assertTrue(state.available(Command.DeleteLayer))
        pressEditorKey(Key.Delete)
        edit {} // Removing a layer or its mask runs on the serial worker without a busy overlay.
        assertEquals(host, state.document.layers.single().id)
        assertFalse(state.document.current!!.node.hasMask)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Undo) }
        assertTrue(state.document.current!!.node.maskSelected)
        assertEquals(0, pixel(2, 2))
        edit { command(Command.AddLayer) }
        val upper = state.document.current!!.id
        pressEditorKey(Key.Backspace)
        edit {}
        assertEquals(host, state.document.layers.single().id)
        assertEquals(area, state.document.selection)
        edit { command(Command.Undo) }
        assertEquals(upper, state.document.current!!.id)
        assertEquals(2, state.document.layers.size)
    }

    @Test
    fun deleteLayerRejectsQueuedSwitchesAndNeverFallsThroughToTheHost() {
        prepareSelectionErase()
        edit { command(Command.AddLayer) }
        val before = state.document.layers
        edit {
            layer(LayerEdit.Select(0))
            controller.execute(Command.DeleteLayer)
        }
        assertEquals(before, state.document.layers)
        assertEquals(0, state.document.active)
        edit { layer(LayerEdit.Node(0, NodeAction.AddMask)) }
        edit {
            layer(LayerEdit.Select(0))
            controller.execute(Command.DeleteLayer)
        }
        assertEquals(2, state.document.layers.size)
        assertTrue(state.document.current!!.node.hasMask)
        assertFalse(state.document.current!!.node.maskSelected)
        edit { layer(LayerEdit.Node(0, NodeAction.SelectMask)) }
        edit { layer(LayerEdit.Node(0, NodeAction.LockMask, 1)) }
        assertFalse(state.available(Command.DeleteLayer))
        pressEditorKey(Key.Delete)
        assertEquals(Res.string.toast_layer_delete_locked, state.actions.message)
        assertEquals(before.map { it.id }, state.document.layers.map { it.id })
    }

    @Test
    fun foregroundFillSnapshotsTheBrushAndLeavesPixelsOutsideTheSelectionUntouched() {
        prepareSelectionErase()
        val before = undoCount()
        val region = assertNotNull(state.document.selection)
        edit {
            state.color = Color.Blue
            state.brushOpacity = .5f
            controller.execute(Command.FillLayerForeground)
            state.color = Color.Green
            state.brushOpacity = 1f
        }
        assertEquals(region, state.document.selection)
        assertEquals(before + 1, undoCount())
        val mixed = pixel(10, 10)
        assertTrue((mixed and 255) in 127..128)
        assertTrue((mixed ushr 16 and 255) in 127..128)
        assertEquals(0, mixed and 0xff00)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        edit { command(Command.Redo) }
        assertEquals(mixed, pixel(10, 10))
    }

    @Test
    fun staleForegroundFillCannotFollowAChangedSelectionLayerOrMask() {
        prepareSelectionErase()
        edit {
            state.color = Color.Black
            command(Command.Deselect)
            controller.execute(Command.FillLayerForeground)
        }
        assertNull(state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        edit { command(Command.AddLayer) }
        edit {
            layer(LayerEdit.Select(0))
            controller.execute(Command.FillLayerForeground)
        }
        assertEquals(0, state.document.active)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit {
            layer(LayerEdit.Node(0, NodeAction.AddMask))
            controller.execute(Command.FillLayerForeground)
        }
        assertTrue(state.document.current!!.node.maskSelected)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { controller.execute(Command.FillLayerForeground) }
        assertEquals(0, pixel(2, 2))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    private fun prepareSelectionErase() {
        event { session.create(32, 24, transparent = true) }
        waitForIo()
        edit {
            state.color = Color.Red
            down(2f, 2f, 1f, StudioTool.Fill)
            up()
        }
        edit {
            down(6f, 4f, 1f, StudioTool.Select)
            move(20f, 18f, 1f)
            up()
        }
        assertEquals(CanvasArea(6, 4, 14, 14), state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    private fun eraseSelectionInSameEvent(before: DesktopSession.() -> Unit = {}) {
        event {
            // Both clicks see the original UI snapshot. The serial worker executes the first edit before selection erasure.
            session.before()
            controller.execute(Command.EraseSelection)
        }
        waitForIo()
        edit {} // Drain non-exclusive edits as well.
    }

    @Test
    fun eraseSelectionRejectsSolidAndPaintedFillsWithoutChangingPixelsOrHistory() {
        prepareSelectionErase()
        val region = assertNotNull(state.document.selection)
        assertTrue(state.available(Command.EraseSelection))
        event { state.shortcuts = StudioShortcuts.decode("selection_erase\tF5") }
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, Color.Blue.toArgb(), "Sky")) }

        fun checkProtected(kind: LayerKind, color: Color) {
            val history = undoCount()
            assertEquals(kind, state.document.current!!.node.kind)
            assertEquals(region, state.document.selection)
            assertFalse(state.available(Command.EraseSelection))
            pressEditorKey(Key.F5)
            assertEquals(Res.string.shortcut_unavailable, state.actions.message)
            edit { command(Command.EraseSelection) }
            assertEquals(history, undoCount())
            assertEquals(region, state.document.selection)
            assertEquals(kind, state.document.current!!.node.kind)
            assertEquals(color.toArgb(), pixel(10, 10))
            assertEquals(Color.Blue.toArgb(), pixel(2, 2))
        }
        checkProtected(LayerKind.Fill, Color.Blue)
        edit {
            state.color = Color.Green
            state.diameter = 6f
            down(10f, 10f, 1f, StudioTool.Brush)
            up()
        }
        checkProtected(LayerKind.PaintedFill, Color.Green)
    }

    @Test
    fun queuedUndoOfRasterizationCannotEraseASelectionOnTheRestoredFill() {
        prepareSelectionErase()
        val region = assertNotNull(state.document.selection)
        edit { layer(LayerEdit.Node(0, NodeAction.AddFill, Color.Blue.toArgb(), "Sky")) }
        val id = state.document.current!!.id
        edit { command(Command.Rasterize) }
        assertEquals(id, state.document.current!!.id)
        assertTrue(state.available(Command.EraseSelection))
        eraseSelectionInSameEvent { command(Command.Undo) }
        assertEquals(id, state.document.current!!.id)
        assertEquals(LayerKind.Fill, state.document.current!!.node.kind)
        assertEquals(region, state.document.selection)
        assertEquals(Color.Blue.toArgb(), pixel(10, 10))
        assertTrue(state.document.canRedo)
        edit { command(Command.Redo) }
        eraseSelectionInSameEvent()
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(Color.Blue.toArgb(), pixel(2, 2))
    }

    @Test
    fun eraseSelectionReportsEmptyInkWithoutChangingHistoryOrClearingTheLayer() {
        prepareSelectionErase()
        val region = assertNotNull(state.document.selection)
        edit { controller.execute(Command.EraseSelection) }
        assertEquals(0, pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertNotEquals(Res.string.toast_selection_empty_pixels, state.actions.message)
        edit { controller.execute(Command.EraseSelection) }
        assertEquals(Res.string.toast_selection_empty_pixels, state.actions.message)
        assertEquals(Res.drawable.ic_erase, state.actions.icon)
        assertEquals(region, state.document.selection)
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        edit { command(Command.Deselect) }
        assertFalse(state.available(Command.EraseSelection))
        edit { command(Command.EraseSelection) }
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Clear) }
        assertEquals(0, pixel(2, 2))
    }

    @Test
    fun queuedDeselectCannotTurnSelectionEraseIntoWholeLayerClear() {
        prepareSelectionErase()
        val region = assertNotNull(state.document.selection)
        eraseSelectionInSameEvent { controller.execute(Command.Deselect) }
        assertNull(state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Undo) }
        assertEquals(region, state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        edit { command(Command.Redo) }
        assertNull(state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    @Test
    fun queuedLayerSwitchCannotRetargetSelectionErase() {
        prepareSelectionErase()
        val painted = state.document.active
        val region = assertNotNull(state.document.selection)
        edit { command(Command.AddLayer) }
        assertNotEquals(painted, state.document.active)
        assertEquals(region, state.document.selection)
        eraseSelectionInSameEvent { layer(LayerEdit.Select(painted)) }
        assertEquals(painted, state.document.active)
        assertEquals(region, state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        eraseSelectionInSameEvent()
        assertEquals(0, pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    private fun prepareSoftSelection() {
        event { session.create(16, 16, transparent = true) }
        waitForIo()
        val file = File(directory, "soft-mask.png")
        val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        for (y in 2..13) for (x in 2..13) image.setRGB(x, y, 0x80ff0000.toInt())
        assertTrue(ImageIO.write(image, "png", file))
        event { session.importLayer(file, fit = false) }
        waitForIo()
        assertNull(session.error)
        val source = state.document.active
        edit { layer(LayerEdit.FromLayer(source, mode = 0)) }
        val region = assertNotNull(state.document.selection)
        assertIs<SelectionShape.Compound>(region.shape)
        assertEquals(128, pixel(8, 8) ushr 24)
    }

    @Test
    fun sameLayerStrokeDoesNotInvalidateAQueuedSelectionErase() {
        prepareSelectionErase()
        val region = state.document.selection
        eraseSelectionInSameEvent {
            state.color = Color.Blue
            state.diameter = 6f
            down(10f, 10f, 1f, StudioTool.Brush)
            up()
        }
        assertEquals(region, state.document.selection)
        assertEquals(0, pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Undo) }
        assertEquals(Color.Blue.toArgb(), pixel(10, 10))
    }

    @Test
    fun explicitLayerSelectionReportsTheFinalResultWhileSelectAllStaysSilent() {
        prepareSoftSelection()
        assertEquals(Res.string.toast_selection_from_layer_success, state.actions.message)
        assertEquals(Res.drawable.ic_select, state.actions.icon)
        for ((mode, label) in listOf(
            1 to Res.string.selection_toast_added,
            3 to Res.string.selection_toast_intersected,
            2 to Res.string.selection_toast_subtracted,
        )) {
            edit {
                state.selectionMode = mode
                command(Command.LayerToSelection)
            }
            assertNotNull(state.document.selection)
            assertEquals(label, state.actions.message)
            assertEquals(Res.drawable.ic_select, state.actions.icon)
        }
        edit { command(Command.SelectAll) }
        assertNotNull(state.document.selection)
        assertNull(state.actions.message) // Submitting a new action dismisses the previous notice.

        edit { command(Command.AddLayer) }
        val empty = state.document.active
        edit { layer(LayerEdit.FromLayer(empty, 1)) }
        assertNotNull(state.document.selection)
        assertEquals(Res.string.selection_toast_added, state.actions.message)
        edit { layer(LayerEdit.FromLayer(empty, 3)) }
        assertNull(state.document.selection)
        assertEquals(Res.string.toast_selection_layer_empty, state.actions.message)
        assertEquals(Res.drawable.ic_select, state.actions.icon)
        edit {
            layer(LayerEdit.Node(empty, NodeAction.AddMask))
            layer(LayerEdit.FromLayer(empty))
        }
        assertTrue(state.document.current!!.node.maskSelected)
        assertNull(state.document.selection)
        assertNull(state.actions.message) // The queued row now targets a mask.
    }

    private fun softSelectionAction(firstMode: Int? = null, action: DesktopSession.() -> Unit) {
        event {
            // A queued layer-alpha edit changes coverage without changing the published contour.
            if (firstMode != null) session.layer(LayerEdit.FromLayer(state.document.active, firstMode))
            session.action()
        }
        waitForIo()
        assertNull(session.error)
    }

    @Test
    fun queuedInvertAndExpandCannotRetargetAnUnpublishedSoftSelection() {
        for (operation in listOf(Command.InvertSelection, Command.ExpandSelection)) {
            prepareSoftSelection()
            val region = state.document.selection
            softSelectionAction(firstMode = 2) { controller.execute(operation) }
            assertEquals(region, state.document.selection, operation.name)
            // Invert selects all at alpha 64. A four-pixel expansion also reaches every corner.
            softSelectionAction { controller.execute(operation) }
            assertEquals(CanvasArea(0, 0, 16, 16), state.document.selection, operation.name)
            edit { command(Command.Undo) }
            eraseSelectionInSameEvent()
            assertEquals(96, pixel(8, 8) ushr 24, operation.name)
        }
    }

    @Test
    fun queuedSaveAndUpdateNeverCaptureAnUnpublishedSoftSelection() {
        prepareSoftSelection()
        val library = state.savedSelections
        val save = SavedSelectionEdit.Save("Soft")
        softSelectionAction(firstMode = 2) { editSavedSelection(save) }
        assertTrue(library.items.isEmpty())
        softSelectionAction { editSavedSelection(save) }
        val id = library.items.single().id
        val update = SavedSelectionEdit.Update(id)
        val load = SavedSelectionEdit.Load(id, 0)

        // The saved alpha must remain 64 even as the live mask returns to 128.
        softSelectionAction(firstMode = 0) { editSavedSelection(update) }
        softSelectionAction { editSavedSelection(load) }
        eraseSelectionInSameEvent()
        assertEquals(96, pixel(8, 8) ushr 24)
        edit { command(Command.Undo) } // Erase
        edit { command(Command.Undo) } // Load

        softSelectionAction { editSavedSelection(update) }
        edit { command(Command.Deselect) }
        softSelectionAction { editSavedSelection(load) }
        eraseSelectionInSameEvent()
        assertEquals(64, pixel(8, 8) ushr 24)
    }

    @Test
    fun queuedStoredSelectionMergeNeedsThePublishedMaskButReplacementUsesOnlyTheSavedId() {
        prepareSoftSelection()
        softSelectionAction { editSavedSelection(SavedSelectionEdit.Save("Soft")) }
        val id = state.savedSelections.items.single().id
        softSelectionAction(firstMode = 2) { editSavedSelection(SavedSelectionEdit.Load(id, 1)) }
        eraseSelectionInSameEvent()
        assertEquals(96, pixel(8, 8) ushr 24)
        edit { command(Command.Undo) }
        softSelectionAction(firstMode = 2) { editSavedSelection(SavedSelectionEdit.Load(id, 0)) }
        eraseSelectionInSameEvent()
        assertEquals(64, pixel(8, 8) ushr 24)
    }

    @Test
    fun queuedSoftMaskReplacementCannotRetargetCutToNewLayer() {
        prepareSoftSelection()
        val before = state.document
        var startedTransform = false
        event {
            session.layer(LayerEdit.FromLayer(before.active, mode = 2))
            session.selectionToLayer(cut = true, name = "Cut") { startedTransform = true }
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(startedTransform)
        assertEquals(before, state.document)
        assertEquals(128, pixel(8, 8) ushr 24)
        event { session.selectionToLayer(cut = true, name = "Cut") { startedTransform = true } }
        waitForIo()
        assertNull(session.error)
        assertTrue(startedTransform)
        assertEquals(before.layers.size + 1, state.document.layers.size)
    }

    @Test
    fun queuedSoftMaskReplacementCannotRetargetEraseEvenWithAnIdenticalOutline() {
        prepareSoftSelection()
        val source = state.document.active
        val region = assertNotNull(state.document.selection)
        // Subtracting the same layer changes coverage from 128 to 64 without changing any contour point.
        eraseSelectionInSameEvent { layer(LayerEdit.FromLayer(source, mode = 2)) }
        assertEquals(region, state.document.selection)
        assertEquals(128, pixel(8, 8) ushr 24)
        eraseSelectionInSameEvent()
        assertEquals(96, pixel(8, 8) ushr 24)
        edit { command(Command.Undo) }
        assertEquals(128, pixel(8, 8) ushr 24)
        edit { command(Command.Undo) }
        assertEquals(region, state.document.selection)
        eraseSelectionInSameEvent()
        assertEquals(64, pixel(8, 8) ushr 24)
    }

    @Test
    fun clearLayerIgnoresTheSelectionWhileSelectionEraseClipsToIt() {
        prepareSelectionErase()
        val region = assertNotNull(state.document.selection)
        eraseSelectionInSameEvent()
        assertEquals(region, state.document.selection)
        assertEquals(0, pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Undo) }
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        edit { controller.executeGesture(Command.Clear) }
        assertEquals(region, state.document.selection)
        assertEquals(0, pixel(10, 10))
        assertEquals(0, pixel(2, 2))
        edit { command(Command.Undo) }
        assertEquals(region, state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        edit { command(Command.Deselect) }
        assertNull(state.document.selection)
        edit { controller.execute(Command.Clear) }
        assertEquals(0, pixel(10, 10))
        assertEquals(0, pixel(2, 2))
        edit { command(Command.Undo) }
        assertNull(state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
    }

    @Test
    fun canvasEditCapabilitiesReturnOnTheEventThreadWithoutChangingInkOrHistory() {
        fun query(): Pair<Boolean, Int> {
            val ready = CountDownLatch(1)
            var flags: Pair<Boolean, Int>? = null
            var onEdt = false
            event {
                session.canvasEditCapabilities { available, value ->
                    onEdt = EventQueue.isDispatchThread()
                    flags = available to value
                    ready.countDown()
                }
                assertNull(flags)
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            assertTrue(onEdt)
            return assertNotNull(flags)
        }
        assertEquals(true to 0, query())
        prepareSelectionErase()
        val before = state.document
        assertEquals(true to 3, query())
        assertSame(before, state.document)
        assertNull(clipboard.getContents(null))
        event { session.transfer(Command.Copy) }
        waitForIo()
        assertEquals(true to 7, query())
        val clip = clipboard.getContents(null)
        edit { layer(LayerEdit.Lock(0, true)) }
        assertEquals(true to 5, query())
        assertSame(clip, clipboard.getContents(null))
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertEquals(before.selection, state.document.selection)
    }

    @Test
    fun queuedDeselectCannotCutTheWholeLayerOrReplaceClipboardContents() {
        prepareSelectionErase()
        val region = assertNotNull(state.document.selection)
        assertNull(clipboard.getContents(null))
        event {
            controller.execute(Command.Deselect)
            controller.execute(Command.Cut)
        }
        waitForIo()
        edit {}
        assertNull(state.document.selection)
        assertEquals(Color.Red.toArgb(), pixel(2, 2))
        assertEquals(Color.Red.toArgb(), pixel(10, 10))
        assertNull(clipboard.getContents(null))
        edit { command(Command.Undo) }
        assertEquals(region, state.document.selection)
    }

    @Test
    fun selectionMoveCutAndPasteRoundTripWithAnIsolatedClipboard() {
        val ink = state.ink
        edit {
            down(42f, 28f, 1f, StudioTool.Brush)
            up()
        }
        edit {
            down(28f, 14f, 1f, StudioTool.Select)
            move(55f, 41f, 1f)
            up()
        }
        assertEquals(CanvasArea(28, 14, 27, 27), state.document.selection)
        edit {
            down(35f, 20f, 1f, StudioTool.Move)
            move(135f, 20f, 1f)
            up()
        }
        assertEquals(0, pixel(42, 28))
        assertEquals(ink, pixel(142, 28))
        event { session.transfer(Command.Cut) }
        waitForIo()
        assertNull(session.error)
        assertEquals(0, pixel(142, 28))
        val paste = openTransform(listOf(0), Command.Paste)
        assertTrue(paste.editor.clipboard)
        assertEquals(0, pixel(142, 28))
        event { paste.editor.apply(StudioTransform()) }
        waitForIo()
        assertNull(session.error)
        assertEquals(ink, pixel(142, 28))
        assertNull(state.document.selection)
    }

    @Test fun featheredClipboardHasOnlyOneCoveragePassAndCancelDoesNotTouchTheStack() {
        event { session.create(72, 56, transparent = true) }
        waitForIo()
        edit {
            state.diameter = 46f
            state.color = Color.Red
            down(36f, 28f, 1f, StudioTool.Brush)
            up()
        }
        edit {
            down(25f, 17f, 1f, StudioTool.Select)
            move(47f, 39f, 1f)
            up()
        }
        event { controller.execute(Command.FeatherSelection) }
        waitForIo()
        assertNull(session.error)
        val feather = assertNotNull(state.document.selection)
        event { controller.execute(Command.Copy) }
        waitForIo()
        assertNull(session.error)
        val clip = assertIs<BufferedImage>(clipboard.getData(DataFlavor.imageFlavor))
        val pixels = clip.getRGB(0, 0, clip.width, clip.height, null, 0, clip.width)
        val index = pixels.indexOfFirst { (it ushr 24) in 48..207 }
        assertTrue(index >= 0)
        val expected = pixels[index] ushr 24
        edit { command(Command.AddLayer) }
        edit { layer(LayerEdit.Show(0, false)) }
        assertEquals(feather, state.document.selection)
        val before = state.document
        val test = openTransform(listOf(1), Command.Paste)
        assertTrue(test.editor.clipboard)
        val x = test.bounds.x + index % clip.width
        val y = test.bounds.y + index / clip.width
        event { test.editor.requestPreview(StudioTransform()) }
        waitForEditPreview(test.preview)
        assertEquals(expected, assertNotNull(test.preview.image).toPixelMap()[x, y].toArgb() ushr 24)
        event { test.editor.dismiss() }
        assertEquals(before, state.document)
        assertEquals(0, pixel(x, y))
        val retry = openTransform(listOf(1), Command.Paste)
        event { retry.editor.apply(StudioTransform()) }
        waitForIo()
        assertNull(session.error)
        assertNull(state.document.selection)
        assertEquals(expected, pixel(x, y) ushr 24)
        edit { command(Command.Undo) }
        assertEquals(feather, state.document.selection)
        assertEquals(0, pixel(x, y))
        edit { command(Command.Redo) }
        assertEquals(expected, pixel(x, y) ushr 24)
    }

    @Test fun lockedPasteUsesANewRootAndCancellingOnlyTheTransformKeepsTheNewLayer() {
        edit {
            state.color = Color.Red
            state.diameter = 10f
            down(31f, 32f, 1f, StudioTool.Brush)
            up()
        }
        event { controller.execute(Command.Copy) }
        waitForIo()
        edit { layer(LayerEdit.Lock(0, true)) }
        val before = state.document.layers.single().copy(preview = null)
        val ink = pixel(31, 32)
        event {
            state.markedLayerIds = setOf(before.id)
            controller.pastedLayerName = "Pasted"
        }
        val paste = openTransform(listOf(1), Command.Paste)
        assertFalse(paste.editor.clipboard)
        assertEquals(before, state.document.layers.first().copy(preview = null))
        assertTrue(state.markedLayerIds.isEmpty())
        assertEquals("Pasted", state.document.current?.name)
        event { paste.editor.dismiss() }
        assertNull(controller.modal)
        assertEquals(2, state.document.layers.size)
        edit { command(Command.Undo) }
        assertEquals(before, state.document.layers.single().copy(preview = null))
        assertEquals(ink, pixel(31, 32))
    }

    @Test
    fun clipboardKeepsStraightColorChannelsAtLowAlpha() {
        val image = BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB)
        val original = intArrayOf(0x01020380, 0x030759e0, 0x7f77abde)
        image.setRGB(0, 0, 3, 1, original, 0, 3)
        val file = File(directory, "alpha.png")
        assertTrue(ImageIO.write(image, "PNG", file))
        event { session.open(file) }
        waitForIo()
        event { controller.execute(Command.Cut) }
        waitForIo()
        assertNull(session.error)
        val paste = openTransform(listOf(state.document.active), Command.Paste)
        event { paste.editor.apply(StudioTransform()) }
        waitForIo()
        assertNull(session.error)
        event { controller.execute(Command.Copy) }
        waitForIo()
        assertNull(session.error)
        val copy = assertIs<BufferedImage>(clipboard.getData(DataFlavor.imageFlavor))
        assertContentEquals(original, copy.getRGB(0, 0, 3, 1, null, 0, 3))
    }

    @Test
    fun recoveredWorkMustUseANewDestinationAndOnlyCleansUpAfterSuccess() {
        val file = File(recoveryRoot, "session-1234").apply { mkdirs() }
        val saved = File(directory, "recovered.ora")
        edit {
            down(80f, 65f, 1f, StudioTool.Brush)
            up()
        }
        event { session.save(saved) }
        waitForIo()
        val recovery = File(file, "work.ora")
        File(file, "session.lock").writeBytes(byteArrayOf(1))
        saved.copyTo(recovery)
        var startup: RecoveryStore.Draft? = null
        event { session.checkStartupDraft { startup = it } }
        waitForIo()
        assertEquals(recovery, assertNotNull(startup).file)
        assertEquals(saved.length(), assertNotNull(startup).sizeBytes)
        var offered = emptyList<File>()
        event { session.recoveryCopies { files, _ -> offered = files.map { it.path.toFile() } } }
        waitForIo()
        assertEquals(listOf(recovery), offered)
        event {
            session.open(recovery, restore = true)
            assertEquals(PendingCanvas(CanvasEntrance.DirectOpen), session.pendingCanvas)
        }
        waitForIo()
        assertEquals(CanvasEntrance.DirectOpen, session.canvasEntrance)
        assertNull(session.canvasCard)
        assertTrue(state.document.modified)
        assertNull(session.source)
        assertNull(session.target)
        assertEquals(state.ink, pixel(80, 65))
        event { session.recoveryCopies { files, _ -> offered = files.map { it.path.toFile() } } }
        waitForIo()
        assertTrue(offered.isEmpty())
        event { session.save(recovery) }
        waitForIo()
        assertNotNull(session.error)
        assertTrue(session.recovered)
        event {
            session.error = null
            session.save(File(directory, "nonexistent/copy.ora"))
        }
        waitForIo()
        assertNotNull(session.error)
        assertTrue(recovery.isFile)
        event {
            session.error = null
            session.save(File(directory, "copy.ora"))
        }
        waitForIo()
        assertNull(session.error)
        assertFalse(state.document.modified)
        assertFalse(recovery.exists())
    }

    @Test
    fun savingOnlyMarksTheWrittenRevisionCleanAndFailedOpenPreservesWork() {
        val file = File(directory, "canvas-🎨.ora")
        edit { command(Command.AddLayer) }
        event { session.save(file) }
        waitForIo()
        assertEquals(file, session.target)
        assertFalse(state.document.modified)
        edit {
            down(100f, 100f, 1f, StudioTool.Brush)
            up()
        }
        assertTrue(state.document.modified)
        val edited = state.document
        event { session.open(File(directory, "missing.revp")) }
        waitForIo()
        assertNotNull(session.error)
        assertEquals(file, session.target)
        assertEquals(edited, state.document)
        event { session.error = null }
        edit { command(Command.Undo) }
        assertFalse(state.document.modified)
        edit { command(Command.Redo) }
        assertTrue(state.document.modified)
        event { session.open(file) }
        waitForIo()
        assertFalse(state.document.modified)
        assertEquals(0, pixel(100, 100))
    }

    @Test
    fun savingRejectsExternalChangesButASeparateCopyCanStillBeSaved() {
        fun save(file: File) {
            event { session.save(file) }
            waitForIo()
            assertNull(session.error)
        }
        val original = File(directory, "工作.ora")
        val external = File(directory, "other.ora")
        val copy = File(directory, "copy.ora")
        save(original)
        save(original)
        edit { command(Command.AddLayer) }
        save(external)
        event { session.open(original) }
        waitForIo()
        assertNull(session.error)
        edit {
            down(77f, 89f, 1f, StudioTool.Brush)
            up()
        }
        external.copyTo(original, overwrite = true)
        var completed = false
        event { session.save(original) { completed = true } }
        waitForIo()
        assertNotNull(session.error)
        assertFalse(completed)
        assertTrue(state.document.modified)
        assertEquals(original, session.target)
        assertContentEquals(external.readBytes(), original.readBytes())
        event { session.error = null }
        save(copy)
        assertContentEquals(external.readBytes(), original.readBytes())
        assertFalse(state.document.modified)
        event { session.open(copy) }
        waitForIo()
        assertEquals(state.ink, pixel(77, 89))
    }

    @Test
    fun saveAsAndExportKeepTheExactDestinationChosenBeforeConfirmationOrDispatch() {
        val project = directory.resolve("valid.ora")
        event { session.save(project) }
        waitForIo()
        assertNull(session.error)
        edit { command(Command.AddLayer) }
        for (export in listOf(true, false)) {
            val edited = state.document
            assertTrue(edited.modified)
            val path = directory.resolve(if (export) "image.png" else "copy.ora")
            var completed = false
            fun checkConflict() {
                waitForIo()
                assertEquals(Res.string.file_issue_changed, session.error?.description)
                assertContentEquals(project.readBytes(), path.readBytes())
                assertEquals(edited, state.document)
                assertEquals(project, session.target)
                assertFalse(completed)
                event { session.error = null }
            }
            // The picker saw a free name. Someone else creates a valid project before our worker starts.
            val missing = FileVersion.observe(path)
            project.copyTo(path)
            event { controller.saveTo(missing, export) { completed = true } }
            checkConflict()

            // The user agreed to replace an empty file, not the project that took its place.
            path.writeBytes(byteArrayOf())
            val empty = FileVersion.observe(path)
            event { controller.saveTo(empty, export) { completed = true } }
            val prompt = assertIs<Modal.Replace>(controller.modal)
            assertEquals(path, prompt.file)
            project.copyTo(path, overwrite = true)
            event {
                controller.modal = null
                prompt.write()
            }
            checkConflict()

            // With no intervening edit the same confirmation succeeds.
            val current = FileVersion.observe(path)
            event { controller.saveTo(current, export) { completed = true } }
            val approved = assertIs<Modal.Replace>(controller.modal)
            event {
                controller.modal = null
                approved.write()
            }
            waitForIo()
            assertNull(session.error)
            assertTrue(completed)
            assertEquals(if (export) project else path, session.target)
            assertEquals(export, state.document.modified)
        }
    }

    @Test
    fun flatExportsOpenAsIndependentWorksAndImportAsUndoableLayers() {
        for (extension in listOf("tif", "webp")) {
            event { session.create(120, 80, transparent = true, dpi = 600) }
            waitForIo()
            edit { down(33f, 31f, 1f, StudioTool.Brush); up() }
            val color = pixel(33, 31)
            assertNotEquals(0, color)
            val file = directory.resolve("source.$extension")
            event { session.save(file, export = true) }
            waitForIo()
            assertNull(session.error)
            val bytes = file.readBytes()
            for (independent in listOf(false, true)) {
                event { session.open(file, asTemplate = independent) }
                waitForIo()
                assertNull(session.error)
                assertEquals(file.takeUnless { independent }, session.source)
                assertNull(session.target)
                assertEquals(independent, state.document.modified)
                assertFalse(state.document.canUndo)
                assertEquals(color, pixel(33, 31))
                event { controller.execute(Command.Properties) }
                waitForIo()
                val metadata = assertIs<Modal.Properties>(controller.modal).metadata
                assertEquals(if (extension == "tif") 600 else 300, metadata.dpi)
                event {
                    controller.modal = null
                    session.save(file, export = true)
                }
                waitForIo()
                assertNotNull(session.error)
                assertContentEquals(bytes, file.readBytes())
                event { session.error = null }
            }
            event { session.create(120, 80, transparent = true) }
            waitForIo()
            val project = directory.resolve("layers-$extension.ora")
            event { session.save(project) }
            waitForIo()
            event { session.importLayer(file, fit = true) }
            waitForIo()
            assertNull(session.error)
            assertEquals(project, session.target)
            assertEquals("source", state.document.current?.name)
            assertEquals(color, pixel(33, 31))
            edit { controller.execute(Command.Undo) }
            assertFalse(state.document.modified)
            assertEquals(0, pixel(33, 31))
        }
    }

    @Test
    fun importedImageDoesNotBecomeASaveOrExportDestination() {
        val png = File(directory, "source.png")
        event { session.save(png, export = true) }
        waitForIo()
        val original = png.readBytes()
        event { session.open(png) }
        waitForIo()
        assertNull(session.error)
        assertNull(session.target)
        edit { command(Command.AddLayer) }
        var completed = false
        event { session.save(png, export = true) { completed = true } }
        waitForIo()
        assertNotNull(session.error)
        assertFalse(completed)
        assertTrue(state.document.modified)
        assertContentEquals(original, png.readBytes())
    }
}
