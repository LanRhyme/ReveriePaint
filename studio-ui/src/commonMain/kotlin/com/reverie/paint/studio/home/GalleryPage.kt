// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import com.reverie.paint.studio.StudioTimelapseState
import com.reverie.paint.studio.paintingPlural
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Stable
class GalleryPreferences(sort: String = "MODIFIED", cardSize: String = "STANDARD", showMeta: Boolean = true) {
    var sort by mutableStateOf(sort.takeIf { it == "NAME" || it == "STROKES" } ?: "MODIFIED")
    var cardSize by mutableStateOf(cardSize.takeIf { it == "COMPACT" || it == "LARGE" } ?: "STANDARD")
    var showMeta by mutableStateOf(showMeta)
}

internal fun galleryEntries(artworks: List<HomeArtwork>, query: String, sort: String): List<HomeArtwork> {
    val text = query.trim()
    val compare = when (sort) {
        "NAME" -> compareBy<HomeArtwork> { it.name.lowercase() }
        "STROKES" -> compareByDescending<HomeArtwork> { it.strokes }
        else -> compareByDescending<HomeArtwork> { it.modified }
    }
    return artworks.asSequence()
        .filter { text.isEmpty() || it.name.contains(text, true) || it.folder.contains(text, true) }
        .distinctBy { it.key }
        .sortedWith(compare.thenByDescending { it.modified }.thenBy { it.key })
        .toList()
}

/** Keep the range anchor by key. The order can change as artworks arrive or the gallery is sorted. */
internal data class GallerySelection(
    val keys: Set<String> = emptySet(),
    private val anchor: String? = null,
) {
    fun visibleIn(visible: Set<String>): GallerySelection {
        if (visible.containsAll(keys)) return this
        return GallerySelection(keys.intersect(visible), anchor?.takeIf { it in visible })
    }

    fun toggle(key: String): GallerySelection = if (key in keys) {
        GallerySelection(keys - key, anchor?.takeUnless { it == key })
    } else {
        GallerySelection(keys + key, key)
    }

    fun range(entries: List<GalleryEntry>, target: String, additive: Boolean): GallerySelection {
        val end = entries.indexOfFirst { it.artwork.key == target }
        if (end < 0) return this
        val start = entries.indexOfFirst { it.artwork.key == anchor }.takeIf { it >= 0 } ?: end
        val range = entries.subList(minOf(start, end), maxOf(start, end) + 1)
        val result = if (additive) keys.toMutableSet() else mutableSetOf()
        range.mapTo(result) { it.artwork.key }
        return GallerySelection(result, entries[start].artwork.key)
    }
}

/** Keep both scroll positions outside the animated tabs. Entering a different folder starts at its top. */
@Composable
fun rememberGalleryGridState(current: String): LazyGridState {
    val root = rememberLazyGridState()
    val folder = remember(current) { LazyGridState() }
    return if (current.isEmpty()) root else folder
}

// Content keys use only the path. Sorting, searching and thumbnail batches update the same grid in place.
private data class GalleryFrame(
    val listing: GalleryListing<GalleryEntry>,
    val drag: GalleryDrag,
    val filtered: Boolean,
)

// A refresh must never turn a batch move into a partial move or a standalone folder creation.
private class GalleryFolderRequest(val keys: Set<String> = emptySet(), val creating: Boolean = false)

@Composable
fun HomeGallery(
    artworks: List<HomeArtwork>,
    thumbnail: @Composable (HomeArtwork) -> ImageBitmap?,
    onOpen: (HomeArtwork, Rect?) -> Unit,
    onNew: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: (() -> Unit)? = null,
    onRecovery: (() -> Unit)? = null,
    onForget: ((Set<String>) -> Unit)? = null,
    onOverlayChange: (Boolean) -> Unit = {},
    registerBack: ((() -> Unit)?) -> Unit = {},
    preferences: GalleryPreferences = remember { GalleryPreferences() },
    folders: GalleryFolders = remember { GalleryFolders() },
    files: GalleryFileActions? = null,
    onMessage: (String) -> Unit = {},
    grid: LazyGridState = rememberGalleryGridState(folders.current),
    hasCustomBg: Boolean = false,
    onSelectionModeChange: (Boolean) -> Unit = {},
    skipEntrance: Boolean = false,
    gridMotion: Modifier = Modifier,
    headerMotion: Modifier = Modifier,
    onOpenAt: ((HomeArtwork, Rect?, Offset) -> Unit)? = null,
    menuWaveEnabled: Boolean = false,
    isGalleryActive: () -> Boolean = { true },
    headerGlass: GalleryHeaderGlass = rememberGalleryHeaderGlass(),
    timelapse: StudioTimelapseState? = null,
) {
    val colors = homePalette()
    val current = folders.current
    val drag = key(current) {
        val targets = rememberGalleryDropTargets()
        remember { GalleryDrag(current, targets) }
    }
    val scope = rememberCoroutineScope()
    fun notify(message: GalleryNotice) {
        scope.launch { onMessage(message.text()) }
    }
    fun setCover(folder: String, item: HomeArtwork?) {
        if (!folders.setCover(folder, item?.key)) return
        notify(
            if (item == null) GalleryNotice(Res.string.gallery_toast_cover_cleared)
            else GalleryNotice(Res.string.gallery_toast_cover_set, item.name),
        )
    }
    var folderOrigin by remember { mutableStateOf(TransformOrigin.Center) }
    var showMore by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember(current) { mutableStateOf(GallerySelection()) }
    var confirm by remember { mutableStateOf(false) }
    var menu by remember(current) { mutableStateOf<String?>(null) }
    var dialog by remember(current) { mutableStateOf<GalleryItemDialog?>(null) }
    var folderRequest by remember(folders, current) { mutableStateOf<GalleryFolderRequest?>(null) }
    val request = folderRequest
    val creating = request?.creating == true
    val moving = request != null && request.keys.isNotEmpty()
    val entries = remember(
        artworks, query, preferences.sort, current, folders.folders, folders.membership, folders.covers,
    ) {
        folders.entries(artworks, query, preferences.sort)
    }
    val listing = remember(entries, grid, current, folders.covers) {
        val cover = if (current.isEmpty()) null else folders.covers[current]
            ?: entries.asSequence().filter { it.folder == null }.maxByOrNull { it.artwork.modified }?.artwork?.key
        GalleryListing(current, entries, grid, cover)
    }
    val keys = remember(entries) { entries.mapTo(mutableSetOf()) { it.artwork.key } }
    // Animated tabs retain the outgoing gallery. Cancel its pending menu action on navigation,
    // independently of individual tiles being recycled or moved by the next thumbnail batch.
    val galleryActive = isGalleryActive()
    val menuScope = key(folders, current, galleryActive) { rememberCoroutineScope() }
    val delayMenuOpen = menuWaveEnabled && RevoTheme.motion != RevoMotion.Off
    val latestKeys by rememberUpdatedState(keys)
    val latestOpen by rememberUpdatedState(onOpen)
    var opening by remember { mutableStateOf<Job?>(null) }
    fun openAfterDismissal(item: HomeArtwork, bounds: Rect?) {
        if (opening?.isActive == true) return
        // Match Android's two dismissal frames before starting the gallery wave.
        opening = menuScope.launch(start = CoroutineStart.UNDISPATCHED) {
            repeat(2) {
                withFrameNanos { }
                if (!isGalleryActive() || current != folders.current || item.key !in latestKeys) return@launch
            }
            latestOpen(item, bounds)
        }
    }

    val selection = remember(selected, keys) { selected.visibleIn(keys).keys }
    LaunchedEffect(query) {
        if (query.isNotEmpty()) grid.scrollToItem(0)
    }

    fun stopSelecting() {
        selecting = false
        selected = GallerySelection()
        confirm = false
        folderRequest = null
    }

    fun dismissFolderDialog() {
        if (folderRequest !== request) return
        folderRequest = if (request != null && creating && moving) GalleryFolderRequest(request.keys) else null
    }

    fun requestActive() = folderRequest === request && menuScope.isActive &&
        current == folders.current && isGalleryActive()

    fun moveFailed() {
        stopSelecting()
        notify(GalleryNotice(Res.string.gallery_move_failed))
    }

    fun stopSearching() {
        searching = false
        query = ""
    }

    LaunchedEffect(keys, galleryActive) {
        if (!isGalleryActive()) {
            folderRequest = null
        } else if (folderRequest?.keys?.any { it !in keys } == true) {
            moveFailed()
        }
        selected = selected.visibleIn(keys)
        if (selection.isEmpty()) confirm = false
        if (menu?.let(keys::contains) == false) menu = null
        if (dialog?.key?.let(keys::contains) == false) dialog = null
    }
    val selectionMode by rememberUpdatedState(onSelectionModeChange)
    DisposableEffect(selecting) {
        selectionMode(selecting)
        onDispose { selectionMode(false) }
    }
    val overlay by rememberUpdatedState(onOverlayChange)
    val back by rememberUpdatedState(registerBack)
    val dragging = drag.source != null
    DisposableEffect(selecting, searching, confirm, showMore, current, request, menu, dialog, dragging) {
        overlay(selecting || searching || dragging)
        back(when {
            dragging -> drag::cancel
            menu != null -> { { menu = null } }
            dialog != null -> { { dialog = null } }
            request != null -> ::dismissFolderDialog
            confirm -> { { confirm = false } }
            showMore -> { { showMore = false } }
            selecting -> ::stopSelecting
            searching -> ::stopSearching
            current.isNotEmpty() -> folders::up
            else -> null
        })
        onDispose {
            back(null)
            overlay(false)
        }
    }

    val capsule: @Composable () -> Modifier = { headerGlass.capsule(colors) }

    val proposed = if (creating || drag.targets.artwork != null) nextFolderName(folders) else ""
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { drag.origin = it.positionInRoot() }) {
        val layout = remember(preferences.cardSize, maxWidth) { GalleryLayout(preferences.cardSize, maxWidth) }
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val page = GalleryFrame(listing, drag, query.isNotEmpty())
        val renderGrid: @Composable RevoFlightScope.(GalleryFrame, Boolean) -> Unit = { frame, changing ->
            val flights = this
            val entrance = remember { GalleryEntranceTracker() }
            val active = frame.drag === drag
            GalleryGrid(layout, frame.listing.grid) {
                itemsIndexed(
                    frame.listing.entries,
                    key = { _, entry -> entry.artwork.key },
                    contentType = { _, entry -> if (entry.folder == null) "artwork" else "stack" },
                ) { index, entry ->
                    val item = entry.artwork
                    fun select(range: Boolean = false, additive: Boolean = false) {
                        if (!active) return
                        val before = if (selecting) selected.visibleIn(keys) else GallerySelection()
                        selected = if (range) before.range(entries, item.key, additive) else before.toggle(item.key)
                        selecting = true
                    }
                    fun openEntry(focus: Offset? = null, fromMenu: Boolean = false) {
                        if (!active || !isGalleryActive()) return
                        if (fromMenu && entry.folder == null && delayMenuOpen) {
                            openAfterDismissal(item, frame.drag.cards[item.key])
                            return
                        }
                        opening?.cancel()
                        if (entry.folder != null) {
                            folderOrigin = galleryFolderOrigin(
                                drag.folders[entry.folder], width, height, drag.origin,
                            )
                            folders.enter(entry.folder)
                        } else {
                            val bounds = frame.drag.cards[item.key]
                            if (onOpenAt != null && focus != null) onOpenAt(item, bounds, focus)
                            else onOpen(item, bounds)
                        }
                    }
                    fun openCard() = openEntry(frame.drag.release?.takeIf { it.first == item.key }?.second)
                    val isCover = folders.covers[frame.drag.parent] == item.key
                    val canRename = entry.folder != null || files != null
                    val longClick = if (selecting) null else ({ menu = item.key })
                    val press = remember(item.key) { GalleryCardPress() }
                    Box(
                        Modifier.animateItem(
                            fadeInSpec = null, placementSpec = RevoTheme.motion.enterSpring(),
                            fadeOutSpec = RevoTheme.motion.exitTween(140),
                        ).galleryDragItem(
                            frame.drag, entry, active && menu == null && dialog == null, selecting,
                            item.key in selection, press, onTap = { openEntry(it) }, onHold = longClick,
                            onModifiedClick = if (onForget != null) ::select else null,
                            onSwipe = { key, add ->
                                if (key in keys && (key in selected.keys) != add) selected = selected.toggle(key)
                            },
                            onDrop = { drag.finish(folders, keys, proposed)?.let(::notify) },
                        ).pointerInput(item.key, selecting, active) {
                            if (!active || selecting) return@pointerInput
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                        event.changes.forEach { it.consume() }
                                        menu = item.key
                                    }
                                }
                            }
                        },
                    ) {
                        GalleryTile(
                            entry, colors, thumbnail, preferences.showMeta, layout.denseCard, selecting,
                            item.key in selection,
                            rememberGalleryEntrance(
                                entrance, item.key, index, skipAnimation = skipEntrance || changing,
                            ),
                            cover = flights.galleryCover(
                                frame.listing, listing, item.key, entry.folder != null,
                                entry.children.firstOrNull()?.key,
                            ),
                            onClick = { if (selecting) select() else openCard() },
                            onTitleClick = {
                                when {
                                    selecting -> select()
                                    canRename -> dialog = GalleryItemDialog.Rename(item.key)
                                    else -> openCard()
                                }
                            },
                            onLongClick = longClick, isCover = isCover, drag = frame.drag, press = press,
                        )
                        GalleryItemMenu(
                            active && menu == item.key, colors, entry.folder != null, isCover,
                            onDismiss = { menu = null }, onOpen = { openEntry(fromMenu = true) },
                            onMove = {
                                selected = GallerySelection(setOf(item.key))
                                folderRequest = GalleryFolderRequest(selected.keys)
                            },
                            onDetails = { dialog = GalleryItemDialog.Info(item.key) },
                            onReplay = if (active && !selecting && menu == item.key) {
                                timelapse?.replay(item, entry.folder != null)
                            } else null,
                            onRename = if (canRename) ({ dialog = GalleryItemDialog.Rename(item.key) }) else null,
                            onCover = when {
                                entry.folder != null -> ({ dialog = GalleryItemDialog.Cover(item.key) })
                                current.isEmpty() -> null
                                else -> ({ setCover(current, if (isCover) null else item) })
                            },
                            onDuplicate = if (files != null && entry.folder == null) ({
                                files.duplicate(listOf(item))
                            }) else null,
                            onRemove = if (onForget == null) null else ({
                                selected = GallerySelection(setOf(item.key))
                                confirm = true
                            }),
                            removeFromIndex = true,
                        )
                    }
                }
            }
            RevoTopRightScrollIndicator(
                gridState = frame.listing.grid, topPadding = GALLERY_TOP + 6.dp, endPadding = 6.dp,
            )
        }
        GalleryPages(
            page, folderOrigin, { it.drag.parent }, gridMotion.then(headerGlass.gridSource).gallerySingleTouch(selecting),
        ) { frame, changing ->
            if (frame.listing.entries.isEmpty()) {
                GalleryEmptyState(
                    colors, frame.filtered, frame.drag.parent.isNotEmpty(), onNew, onImport, { query = "" },
                    Modifier.padding(top = GALLERY_TOP, bottom = GALLERY_BOTTOM),
                )
            } else {
                renderGrid(frame, changing)
            }
        }

        val scrolled by rememberGalleryScrolled(grid)
        GalleryHeader(
            modifier = headerMotion,
            isWide = layout.isTabletWidth, cardSize = preferences.cardSize, showMeta = preferences.showMeta,
            sortMode = preferences.sort, colors = colors, capsule = capsule, itemCount = entries.size,
            isSelectMode = selecting, selectedCount = selection.size,
            allSelected = selection.isNotEmpty() && selection == keys,
            isSearchActive = searching, searchQuery = query, isScrolled = scrolled, hasCustomBg = hasCustomBg,
            showMoreMenu = showMore, onSearchQueryChange = { query = it }, onOpenSearch = { searching = true },
            onCloseSearch = ::stopSearching,
            onToggleSelectAll = { selected = GallerySelection(if (selection == keys) emptySet() else keys) },
            onDoneSelect = ::stopSelecting, onToggleMoreMenu = { showMore = it }, onImportClick = onImport,
            onEnterSelectMode = if (onForget != null) ({
                selected = GallerySelection()
                selecting = true
            }) else null,
            onNewStackClick = { folderRequest = GalleryFolderRequest(creating = true) },
            folderTitle = if (current.isEmpty()) null else {
                {
                    GalleryFolderBackPill(
                        current.replace("/", " / "), entries.size, dragging, drag.targets.leaving, colors, capsule,
                        onExitFolder = folders::up, onBounds = { drag.header = it },
                    )
                }
            },
            onAutoSaveHistoryClick = onRecovery, onRefreshClick = onRefresh,
            onSelectSortMode = { preferences.sort = it }, onSelectCardSize = { preferences.cardSize = it },
            onToggleShowCardMeta = { preferences.showMeta = it },
        )

        dialog?.let { active ->
            entries.find { it.artwork.key == active.key }?.let { entry ->
                GalleryItemDialogContent(active, entry, folders, colors, thumbnail, files, ::setCover, timelapse) {
                    if (dialog === active) dialog = null
                }
            }
        }
        if (request != null && creating) {
            var name by remember { mutableStateOf(proposed) }
            GalleryCreateDialog(
                colors, name, { name = it },
                onCreate = { input ->
                    if (!requestActive() || !latestKeys.containsAll(request.keys)) {
                        GalleryFolderError.Failed
                    } else {
                        folders.create(input, request.keys).also { error ->
                            if (error == null) {
                                if (moving) stopSelecting() else folderRequest = null
                                notify(GalleryNotice(Res.string.gallery_toast_stack_created, input))
                            }
                        }
                    }
                },
                onDismiss = ::dismissFolderDialog,
            )
        }
        if (onForget != null || moving) {
            val remove = stringResource(Res.string.gallery_remove_index)
            GalleryBarVisibility(selecting && onForget != null, Modifier.align(Alignment.BottomCenter)) {
                val selectedArt = entries.filter { it.folder == null && it.artwork.key in selection }.map { it.artwork }
                GallerySelectionActions(
                    colors, selection.size, canShareOrDuplicate = selectedArt.isNotEmpty(),
                    surface = capsule, deleteText = remove,
                    onCopyFiles = files?.copyFiles?.let { copy -> { copy(selectedArt) } },
                    onDuplicate = if (files == null) null else ({
                        files.duplicate(selectedArt)
                        stopSelecting()
                    }),
                    onMove = { if (selection.isNotEmpty()) folderRequest = GalleryFolderRequest(selection) },
                    onDelete = { confirm = true },
                )
            }
            if (request != null && !creating) {
                val targets = folders.choices(request.keys)
                val counts = folders.membership.values.groupingBy { it }.eachCount()
                GalleryMoveDialog(
                    colors, targets.filter(String::isNotEmpty).map { it to (counts[it] ?: 0) },
                    hasRootOption = "" in targets,
                    onMove = { destination ->
                        if (requestActive()) {
                            if (latestKeys.containsAll(request.keys) && folders.move(request.keys, destination)) {
                                stopSelecting()
                                notify(
                                    if (destination.isEmpty()) GalleryNotice(Res.string.home_toast_moved_to_root)
                                    else GalleryNotice(Res.string.home_toast_moved_to_folder, destination),
                                )
                            } else moveFailed()
                        }
                    },
                    onDismiss = ::dismissFolderDialog,
                    onNewFolder = {
                        if (requestActive()) folderRequest = GalleryFolderRequest(request.keys, creating = true)
                    },
                )
            }
            if (confirm && onForget != null) {
                RevoConfirmDialog(
                    remove, stringResource(
                        if (folders.selectedFolders(selection).isEmpty()) Res.string.gallery_remove_index_desc
                        else Res.string.gallery_remove_stack_desc,
                    ),
                    remove, stringResource(Res.string.cancel),
                    onConfirm = {
                        if (selection.isNotEmpty()) onForget(folders.forget(selection))
                        stopSelecting()
                    },
                    onDismissRequest = { confirm = false },
                )
            }
        }
        drag.source?.let { item ->
            GalleryDragPreview(item.key, item.preview(thumbnail), drag.position - drag.origin, 1, colors)
        }
    }
}

@Composable
private fun nextFolderName(folders: GalleryFolders): String {
    var proposed = stringResource(Res.string.gallery_new_stack_default)
    var number = 1
    while (folders.hasName(proposed)) {
        proposed = stringResource(Res.string.gallery_new_stack_default_indexed, number++)
    }
    return proposed
}

@Composable
private fun GalleryTile(
    entry: GalleryEntry, colors: HomePalette, thumbnail: @Composable (HomeArtwork) -> ImageBitmap?,
    showDetails: Boolean, dense: Boolean,
    selecting: Boolean, selected: Boolean,
    entrance: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    onClick: () -> Unit, onTitleClick: () -> Unit, onLongClick: (() -> Unit)?, isCover: Boolean,
    drag: GalleryDrag, press: GalleryCardPress,
    cover: GalleryCover?,
) {
    val item = entry.artwork
    val interaction = press.interaction
    val folderHover = entry.folder != null && drag.targets.folder == entry.folder
    val artworkHover = drag.targets.artwork == item.key
    val card = rememberGalleryCardMotion(
        interaction, colors.accent,
        selected = selecting && selected,
        lifted = press.lifted,
        dragging = drag.source != null,
        source = drag.source?.key == item.key,
        folderHover = folderHover,
        artworkHover = artworkHover,
    )
    Column(
        Modifier.fillMaxWidth()
            .galleryCardLayer(item.key, entrance, card)
            .combinedClickable(
                interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick,
            ),
    ) {
        if (entry.folder != null) {
            val count = entry.children.size
            GalleryFolderFrame(
                entry.cover(0, thumbnail), entry.cover(1, thumbnail), entry.cover(2, thumbnail),
                card.fan, card.selectionRing, folderHover, selected, selecting, colors,
                modifier = Modifier.galleryTiltInput(item.key, card.tilt),
                cover = cover,
            )
            GalleryMetadata(
                item.name, colors, null, paintingPlural(Res.plurals.gallery_stack_artworks_count, count, count),
                onTitleClick, onLongClick, showDetails, dense,
            )
            return@Column
        }
        val thumb = thumbnail(item)
        val sized = item.width > 0 && item.height > 0
        val aspect = when {
            sized -> item.width.toFloat() / item.height
            thumb != null -> thumb.width.toFloat() / thumb.height.coerceAtLeast(1)
            else -> 1f
        }
        GalleryArtworkFrame(
            thumb, aspect, card.artworkRing, card.tint, selected, selecting,
            isMergePending = artworkHover && !drag.targets.ready,
            isMergeTarget = artworkHover && drag.targets.ready, colors = colors, thumbnailScale = ContentScale.Crop,
            cover = cover,
            modifier = Modifier.galleryTiltInput(item.key, card.tilt).onGloballyPositioned { press.thumbnail = it },
        ) {
            if (item.animation != null) AnimationBadge(dense)
            if (isCover) GalleryBadge(
                stringResource(Res.string.gallery_cover_badge), painterResource(Res.drawable.ic_image),
                Color(0xFF141418).copy(alpha = .68f), Color.White, Color.White.copy(alpha = .16f), dense,
                Modifier.align(Alignment.BottomStart).padding(6.dp),
            )
        }
        GalleryMetadata(
            item.name, colors,
            if (sized) stringResource(Res.string.gallery_dimensions, item.width, item.height) else null,
            if (showDetails) gallerySubtitle(item.strokes, item.modified) else null,
            onTitleClick, onLongClick, showDetails, dense,
        )
    }
}

@Composable
private fun GalleryEntry.cover(index: Int, thumbnail: @Composable (HomeArtwork) -> ImageBitmap?): FolderPreview {
    val child = children.getOrNull(index) ?: return FolderPreview(null)
    return child.preview(thumbnail)
}

@Composable
private fun HomeArtwork.preview(thumbnail: @Composable (HomeArtwork) -> ImageBitmap?): FolderPreview {
    val image = thumbnail(this)
    val w = width.takeIf { it > 0 } ?: image?.width ?: 1
    val h = height.takeIf { it > 0 } ?: image?.height ?: 1
    return FolderPreview(image, w.toFloat() / h.coerceAtLeast(1), ContentScale.Crop)
}
