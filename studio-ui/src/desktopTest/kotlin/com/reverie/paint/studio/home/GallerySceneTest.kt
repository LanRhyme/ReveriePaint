// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.test.*
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme

@OptIn(ExperimentalComposeUiApi::class)
class GallerySceneTest {
    @Test
    fun aStackOnlyMatchesItsVisibleFrontWorkAndDropsTheLinkWhenThePreviewIsMissing() {
        val folder = GalleryListing(null, listOf("stack"), LazyGridState())
        val page = GalleryListing("stack", listOf("front", "back"), LazyGridState(), coverKey = "front")
        assertNull(folder.flightKey("stack", true, null))
        assertNull(folder.flightKey("stack", true, " "))
        assertEquals("front", folder.flightKey("stack", true, "front"))
        assertNull(page.flightKey("back", false, null))
        assertEquals("front", page.flightKey("front", false, null))
        var loaded by mutableStateOf(false)
        var motion by mutableStateOf(RevoMotion.Smooth)
        Panel(180, 180) {
            RevoTheme(RevoStyle(motion = motion)) {
                RevoFlightHost(Modifier.fillMaxSize()) {
                    val stack = galleryCover(folder, folder, "stack", true, "front")
                    Box(stack.whenLoaded(loaded).fillMaxSize())
                }
            }
        }.use { panel ->
            assertTrue(folder.covers.isEmpty())
            loaded = true
            panel.hover(Offset.Zero)
            assertEquals("stack", folder.covers["front"])
            motion = RevoMotion.Off
            panel.hover(Offset.Zero)
            assertTrue(folder.covers.isEmpty())
            motion = RevoMotion.Fast
            panel.hover(Offset.Zero)
            assertEquals("stack", folder.covers["front"])
            loaded = false
            panel.hover(Offset.Zero)
            assertTrue(folder.covers.isEmpty())
        }
        assertTrue(folder.covers.isEmpty())
    }

    @Test
    fun loadingAnAlbumBlocksThePreviousListingAndReturningBeforeTheScanFinishesRestoresIt() {
        for (motion in RevoMotion.entries) {
            val root = GalleryListing(null, listOf("album"), LazyGridState(7))
            val child = GalleryListing("album", listOf("sketch"), LazyGridState())
            var listing by mutableStateOf(root)
            var requested by mutableStateOf<String?>(null)
            val hits = mutableListOf<String>()
            val mounted = mutableSetOf<GalleryListing<String>>()
            Panel(300, 240) {
                RevoTheme(RevoStyle(motion = motion)) {
                    GalleryPages(
                        listing, TransformOrigin.Center, { it.folderPath }, enabled = listing.folderPath == requested,
                    ) { frame, _ ->
                        DisposableEffect(frame) {
                            mounted += frame
                            onDispose { mounted -= frame }
                        }
                        Box(Modifier.fillMaxSize().clickable { hits += frame.entries.single() })
                    }
                }
            }.use { panel ->
                fun click() {
                    panel.hover(Offset.Zero)
                    panel.click(150f, 120f)
                }
                click()
                requested = "album"
                click()
                assertEquals(listOf("album"), hits)
                assertEquals(setOf(root), mounted)
                requested = null
                click()
                assertEquals(listOf("album", "album"), hits)
                requested = "album"
                listing = child
                panel.hover(Offset.Zero)
                assertTrue(child in mounted)
                assertEquals(motion != RevoMotion.Off, root in mounted)
                click()
                assertEquals(listOf("album", "album", "sketch"), hits)
                requested = null
                listing = root
                panel.settleBrushTab()
                assertEquals(setOf(root), mounted)
                assertEquals(7, root.grid.firstVisibleItemIndex)
                assertEquals(0, child.grid.firstVisibleItemIndex)
                click()
                assertEquals("album", hits.last())
            }
        }
    }

    @Test
    fun bottomBarFinishesOnTheActiveModeEvenWhenTheSelectionIsImmediatelyCancelled() {
        for (motion in listOf(RevoMotion.Smooth, RevoMotion.Fast, RevoMotion.Off)) {
            val mounted = mutableSetOf<Boolean>()
            var select by mutableStateOf(false)
            val scene = ImageComposeScene(400, 300) {
                RevoTheme(RevoStyle(motion = motion)) {
                    for (selectionBar in listOf(false, true)) {
                        GalleryBarVisibility(select == selectionBar, Modifier) {
                            DisposableEffect(selectionBar) {
                                mounted.add(selectionBar)
                                onDispose { mounted.remove(selectionBar) }
                            }
                        }
                    }
                }
            }
            var frame = 0L
            fun advance(count: Int) {
                repeat(count) {
                    Snapshot.sendApplyNotifications()
                    scene.render(++frame * 16_000_000L).close()
                }
            }
            try {
                advance(3)
                assertEquals(setOf(false), mounted)
                select = true
                advance(3)
                assertTrue(true in mounted)
                assertEquals(motion != RevoMotion.Off, false in mounted)
                select = false
                advance(60)
                assertEquals(setOf(false), mounted)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun folderFramesCoexistOnlyDuringMotionAndHandleAnImmediateReturn() {
        for (motion in listOf(RevoMotion.Smooth, RevoMotion.Fast, RevoMotion.Off)) {
            val mounted = mutableSetOf<String>()
            var path by mutableStateOf("")
            val scene = ImageComposeScene(400, 300) {
                RevoTheme(RevoStyle(motion = motion)) {
                    GalleryFolderTransition(path, TransformOrigin(.2f, .3f), { it }) { folder ->
                        DisposableEffect(folder) {
                            mounted.add(folder)
                            onDispose { mounted.remove(folder) }
                        }
                    }
                }
            }
            var time = 0L
            fun render(frames: Int) {
                repeat(frames) {
                    Snapshot.sendApplyNotifications()
                    time += 16_000_000L
                    scene.render(time).close()
                }
            }
            try {
                render(4)
                assertEquals(setOf(""), mounted)
                path = "Sketches"
                render(4)
                assertTrue(path in mounted)
                assertEquals(motion != RevoMotion.Off, "" in mounted)
                path = ""
                render(80)
                assertEquals(setOf(""), mounted)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun returningToGalleryKeepsTheFolderAndIndependentGridPositions() {
        val artworks = List(80) { HomeArtwork("p$it", "Page $it", it.toLong()) }
        val folders = GalleryFolders()
        folders.create("Series", artworks.take(40).map { it.key }.toSet())
        var visible by mutableStateOf(true)
        lateinit var grid: LazyGridState
        val scene = ImageComposeScene(720, 540) {
            grid = rememberGalleryGridState(folders.current)
            if (visible) HomeGallery(
                artworks, { null }, { _, _ -> }, {}, {}, folders = folders, grid = grid,
                skipEntrance = true,
            )
        }
        var time = 0L
        fun render() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                time += 50_000_000L
                scene.render(time).close()
            }
        }
        try {
            render()
            grid.requestScrollToItem(14)
            render()
            val root = grid.firstVisibleItemIndex
            assertTrue(root > 0)
            folders.enter(folders.folders.single())
            render()
            assertEquals(0, grid.firstVisibleItemIndex)
            grid.requestScrollToItem(23)
            render()
            val child = grid.firstVisibleItemIndex
            assertTrue(child > root)
            visible = false
            render()
            visible = true
            render()
            assertEquals(child, grid.firstVisibleItemIndex)
            folders.up()
            render()
            assertEquals(root, grid.firstVisibleItemIndex)
        } finally {
            scene.close()
        }
    }

    @Test
    fun galleryDispatchesCreateImportAndOpenAndExitsSelectionWithoutForgettingFiles() {
        val folders = GalleryFolders()
        var artworks by mutableStateOf(emptyList<HomeArtwork>())
        var result = ""
        var back: (() -> Unit)? = null
        var overlay = false
        var selecting = false
        var create = ""
        var importLabel = ""
        var select = ""
        var none = ""
        var both = ""
        var search = ""
        var copyFiles = ""
        var duplicate = ""
        var copies = emptyList<HomeArtwork>()
        val duplicates = mutableListOf<List<HomeArtwork>>()
        val scene = ImageComposeScene(920, 700) {
            create = stringResource(Res.string.home_new_canvas)
            importLabel = stringResource(Res.string.common_import)
            select = stringResource(Res.string.gallery_select)
            none = stringResource(Res.string.gallery_selected_count, 0)
            both = stringResource(Res.string.gallery_selected_count, 2)
            search = stringResource(Res.string.common_search)
            copyFiles = stringResource(Res.string.gallery_copy_files)
            duplicate = stringResource(Res.string.home_draft_duplicate)
            // Selection uses a manual frame clock. Keep real-time entrance delays out of that clock.
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                HomeGallery(
                    artworks, { null }, { item, bounds ->
                        assertFalse(assertNotNull(bounds).isEmpty)
                        result = item.key
                    }, { result = "create" }, { result = "import" },
                    folders = folders,
                    files = GalleryFileActions(
                        rename = { _, _, _ -> fail("Unexpected rename") },
                        duplicate = { duplicates.add(it) },
                        copyPath = { fail("Copy files must not copy paths") },
                        copyFiles = { copies = it },
                    ),
                    onForget = { fail("Selection mode must not remove an artwork without confirmation") },
                    onOverlayChange = { overlay = it }, registerBack = { back = it },
                    onSelectionModeChange = { selecting = it },
                )
            }
        }
        var clock = 0L
        fun render() {
            repeat(12) {
                Snapshot.sendApplyNotifications()
                clock += 50_000_000
                scene.render(clock).close()
            }
        }
        fun findText(text: String): SemanticsNode {
            fun find(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
                ) return node
                return node.children.firstNotNullOfOrNull(::find)
            }
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, text)
        }
        fun clickable(text: String, card: Boolean = false): SemanticsNode {
            val targets = generateSequence(findText(text)) { it.parent }.filter { SemanticsActions.OnClick in it.config }
            return if (card) targets.last() else targets.first()
        }
        fun click(text: String, card: Boolean = false) {
            val parent = clickable(text, card)
            assertTrue(parent.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }
        fun pointer(
            type: PointerEventType, position: Offset, device: PointerType, keys: PointerKeyboardModifiers,
        ) {
            val mouse = device == PointerType.Mouse
            scene.sendPointerEvent(
                type, position, type = device, timeMillis = clock / 1_000_000L,
                buttons = PointerButtons(isPrimaryPressed = type != PointerEventType.Release),
                button = if (!mouse || type == PointerEventType.Move) null else PointerButton.Primary,
                keyboardModifiers = keys,
            )
            Snapshot.sendApplyNotifications()
            clock += 16_000_000
            scene.render(clock).close()
        }
        fun modifiedClick(name: String, keys: PointerKeyboardModifiers, title: Boolean = false) {
            val point = clickable(name, card = !title).boundsInRoot.center
            pointer(PointerEventType.Press, point, PointerType.Mouse, keys)
            pointer(PointerEventType.Release, point, PointerType.Mouse, keys)
            render()
        }
        val ctrl = PointerKeyboardModifiers(isCtrlPressed = true)
        val shift = PointerKeyboardModifiers(isShiftPressed = true)
        try {
            render()
            click(select)
            assertTrue(selecting)
            assertTrue(overlay)
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            click(create)
            assertEquals("create", result)
            click(importLabel)
            assertEquals("import", result)
            artworks = listOf(HomeArtwork("work", "Artwork", 0, width = 320, height = 180, strokes = 12))
            render()
            click(select)
            assertTrue(selecting)
            assertTrue(overlay)
            click("Artwork", card = true)
            findText(duplicate)
            click(copyFiles)
            assertEquals(artworks, copies)
            assertTrue(overlay)
            copies = emptyList()
            assertEquals("import", result)
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            click("Artwork", card = true)
            assertEquals("work", result)
            click(search)
            assertFalse(selecting)
            assertTrue(overlay)
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            val original = artworks
            artworks = listOf(
                HomeArtwork("a", "First", 3), HomeArtwork("b", "Second", 2), HomeArtwork("c", "Last", 1),
            )
            render()
            modifiedClick("First", ctrl, title = true)
            assertTrue(overlay)
            modifiedClick("Last", shift)
            click(copyFiles)
            assertEquals(artworks, copies)
            modifiedClick("Second", shift)
            click(copyFiles)
            assertEquals(artworks.take(2), copies)
            modifiedClick("Last", ctrl)
            modifiedClick("Second", PointerKeyboardModifiers(isShiftPressed = true, isMetaPressed = true))
            click(copyFiles)
            assertEquals(artworks, copies)
            modifiedClick("First", PointerKeyboardModifiers(isMetaPressed = true))
            click(copyFiles)
            assertEquals(artworks.takeLast(2), copies)
            assertEquals("work", result)
            copies = emptyList()
            assertNotNull(back).invoke()
            render()
            assertFalse(overlay)
            artworks = original
            assertNull(folders.create("Collection"))
            render()
            result = ""
            fun drag(
                device: PointerType = PointerType.Mouse, keys: PointerKeyboardModifiers = PointerKeyboardModifiers(),
            ) {
                val source = clickable("Artwork", card = true).boundsInRoot.center
                val target = clickable("Collection", card = true).boundsInRoot.center
                pointer(PointerEventType.Press, source, device, keys)
                pointer(PointerEventType.Move, target, device, keys)
                pointer(PointerEventType.Release, target, device, keys)
                render()
            }
            drag(PointerType.Touch)
            drag(PointerType.Stylus)
            drag(keys = ctrl)
            assertFalse(overlay)
            assertEquals("", result)
            assertTrue(folders.membership.isEmpty())
            modifiedClick("Collection", shift)
            assertTrue(overlay)
            assertEquals("", folders.current)
            modifiedClick("Artwork", shift)
            findText(both)
            drag(PointerType.Stylus)
            findText(none)
            drag(PointerType.Touch)
            findText(both)
            assertTrue(folders.membership.isEmpty())
            assertNotNull(back).invoke()
            folders.add("inside", "Collection")
            artworks = original + HomeArtwork("inside", "Inside", 1)
            render()
            click(select)
            drag()
            findText(both)
            click(copyFiles)
            assertEquals(original, copies)
            assertTrue(duplicates.isEmpty())
            findText(both)
            drag()
            findText(none)
            click("Collection", card = true)
            for (action in listOf(copyFiles, duplicate)) {
                val nodes = generateSequence(findText(action)) { it.parent }
                assertTrue(nodes.none { SemanticsActions.OnClick in it.config })
            }
            click("Artwork", card = true)
            findText(both)
            click(duplicate)
            assertEquals(listOf(original), duplicates)
            assertEquals(mapOf("inside" to "Collection"), folders.membership)
            assertFalse(selecting)
            assertFalse(overlay)
            drag()
            assertEquals("", result)
            assertEquals("Collection", folders.membership["work"])
            assertFalse(overlay)
            render()
            click("Collection", card = true)
            assertEquals("Collection", folders.current)
            click("Artwork", card = true)
            assertEquals("work", result)
            assertNotNull(back).invoke()
            render()
            assertEquals("", folders.current)
            click("Collection", card = true)
            click("Collection", card = true)
            assertEquals("", folders.current)
        } finally {
            scene.close()
        }
        assertNull(back)
    }
}
