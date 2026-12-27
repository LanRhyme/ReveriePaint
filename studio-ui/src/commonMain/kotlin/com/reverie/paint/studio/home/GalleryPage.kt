// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import kotlin.math.abs
import kotlin.time.Clock
import org.jetbrains.compose.resources.pluralStringResource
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

@Composable
fun HomeGallery(
    artworks: List<HomeArtwork>,
    thumbnail: @Composable (HomeArtwork) -> ImageBitmap?,
    onOpen: (HomeArtwork) -> Unit,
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
) {
    val colors = homePalette()
    val current = folders.current
    val rootGrid = rememberLazyGridState()
    val grid = if (current.isEmpty()) rootGrid else key(current) { rememberLazyGridState() }
    val entrance = remember(current) { GalleryEntranceTracker() }
    var showMore by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    val entries = remember(artworks, query, preferences.sort, current, folders.folders, folders.membership) {
        folders.entries(artworks, query, preferences.sort)
    }
    val keys = remember(entries) { entries.mapTo(mutableSetOf()) { it.artwork.key } }
    val selection = remember(selected, keys) { selected.intersect(keys) }
    LaunchedEffect(query, preferences.sort) { grid.scrollToItem(0) }

    fun stopSelecting() {
        selecting = false
        selected = emptySet()
        confirm = false
        moving = false
    }

    fun stopSearching() {
        searching = false
        query = ""
    }

    LaunchedEffect(keys) {
        if (keys.isEmpty()) stopSelecting() else if (selected != selection) selected = selection
    }
    val overlay by rememberUpdatedState(onOverlayChange)
    val back by rememberUpdatedState(registerBack)
    DisposableEffect(selecting, searching, confirm, showMore, current, moving, creating) {
        overlay(selecting || searching)
        back(when {
            creating -> { { creating = false } }
            moving -> { { moving = false } }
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

    val capsule: @Composable () -> Modifier = {
        Modifier.shadow(16.dp, CircleShape).clip(CircleShape)
            .background(colors.panel.copy(alpha = .94f)).border(.75.dp, studioHairlineBrush(colors), CircleShape)
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val layout = remember(preferences.cardSize, maxWidth) { GalleryLayout(preferences.cardSize, maxWidth) }
        if (entries.isEmpty()) {
            GalleryEmptyState(
                colors, query.isNotEmpty(), current.isNotEmpty(), onNew, onImport, { query = "" },
                Modifier.padding(top = GALLERY_TOP, bottom = GALLERY_BOTTOM),
            )
        } else {
            GalleryGrid(layout, grid) {
                itemsIndexed(entries, key = { _, entry -> entry.artwork.key }) { index, entry ->
                    val item = entry.artwork
                    fun toggle() {
                        selecting = true
                        selected = if (item.key in selection) selection - item.key else selection + item.key
                    }
                    GalleryTile(
                        entry, colors, thumbnail, preferences.showMeta, layout.denseCard, selecting,
                        item.key in selection, rememberGalleryEntrance(entrance, item.key, index),
                        onClick = {
                            when {
                                selecting -> toggle()
                                entry.folder != null -> {
                                    stopSearching()
                                    folders.enter(entry.folder)
                                }
                                else -> onOpen(item)
                            }
                        },
                        onLongClick = if (onForget != null) ::toggle else null,
                        modifier = Modifier.animateItem(
                            fadeInSpec = null, placementSpec = RevoTheme.motion.enterSpring(),
                            fadeOutSpec = RevoTheme.motion.exitTween(140),
                        ),
                    )
                }
            }
        }

        val scrolled by remember(grid) {
            derivedStateOf { grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 0 }
        }
        GalleryHeader(
            isWide = layout.isTabletWidth, cardSize = preferences.cardSize, showMeta = preferences.showMeta,
            sortMode = preferences.sort, colors = colors, capsule = capsule, itemCount = entries.size,
            isSelectMode = selecting, selectedCount = selection.size, allSelected = selection == keys,
            isSearchActive = searching, searchQuery = query, isScrolled = scrolled, hasCustomBg = false,
            showMoreMenu = showMore, onSearchQueryChange = { query = it }, onOpenSearch = { searching = true },
            onCloseSearch = ::stopSearching,
            onToggleSelectAll = { selected = if (selection == keys) emptySet() else keys },
            onDoneSelect = ::stopSelecting, onToggleMoreMenu = { showMore = it }, onImportClick = onImport,
            onEnterSelectMode = if (onForget != null && entries.isNotEmpty()) ({ selecting = true }) else null,
            onNewStackClick = { creating = true },
            folderTitle = if (current.isEmpty()) null else {
                {
                    GalleryFolderBackPill(
                        current.replace("/", " / "), entries.size, false, false, colors, capsule,
                        onExitFolder = folders::up, onBounds = {},
                    )
                }
            },
            onAutoSaveHistoryClick = onRecovery, onRefreshClick = onRefresh,
            onSelectSortMode = { preferences.sort = it }, onSelectCardSize = { preferences.cardSize = it },
            onToggleShowCardMeta = { preferences.showMeta = it },
        )

        if (creating) {
            val base = stringResource(Res.string.gallery_new_stack_default)
            var proposed = base
            var number = 1
            while (folders.hasName(proposed)) {
                proposed = stringResource(Res.string.gallery_new_stack_default_indexed, number++)
            }
            var name by remember { mutableStateOf(proposed) }
            GalleryCreateDialog(
                colors, name, { name = it },
                onCreate = { input ->
                    folders.create(input, if (moving) selection else emptySet()).also { error ->
                        if (error == null && moving) stopSelecting()
                    }
                },
                onDismiss = { creating = false },
            )
        }
        if (selecting && onForget != null) {
            val remove = stringResource(Res.string.gallery_remove_index)
            GallerySelectionActions(
                colors, selection.size, canShareOrDuplicate = false, surface = capsule, deleteText = remove,
                onMove = { moving = true }, onDelete = { confirm = true },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            if (moving && !creating) {
                val targets = folders.choices(selection)
                val counts = folders.membership.values.groupingBy { it }.eachCount()
                GalleryMoveDialog(
                    colors, targets.filter(String::isNotEmpty).map { it to (counts[it] ?: 0) },
                    hasRootOption = "" in targets,
                    onMove = { if (folders.move(selection, it)) stopSelecting() },
                    onDismiss = { moving = false },
                    onNewFolder = { creating = true },
                )
            }
            if (confirm) {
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
    }
}

@Composable
private fun GalleryTile(
    entry: GalleryEntry, colors: HomePalette, thumbnail: @Composable (HomeArtwork) -> ImageBitmap?,
    showDetails: Boolean, dense: Boolean,
    selecting: Boolean, selected: Boolean,
    entrance: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    onClick: () -> Unit, onLongClick: (() -> Unit)?, modifier: Modifier,
) {
    val item = entry.artwork
    val interaction = remember { MutableInteractionSource() }
    val motion = RevoTheme.motion
    val ring by animateDpAsState(if (selected) 2.5.dp else 0.dp, motion.enterSpring(), label = "CardBorderWidth")
    val tint by animateColorAsState(
        if (selected) colors.accent.copy(alpha = .16f) else Color.Transparent, motion.colorSpec(), label = "CardTint",
    )
    val selectionScale by animateFloatAsState(if (selected) .96f else 1f, motion.enterSpring(), label = "CardScale")
    val angle = remember(item.key) { (abs(item.key.hashCode() % 5) - 2) * 1.1f }
    Column(
        modifier.graphicsLayer {
            val enter = entrance.value.coerceIn(0f, 1f)
            alpha = (enter * 1.35f).coerceIn(0f, 1f)
            scaleX = (.9f + .1f * enter) * selectionScale
            scaleY = scaleX
            rotationZ = (1f - enter) * angle
            translationY = (1f - enter) * 16.dp.toPx()
        }.pressScale(interaction, pressedScale = .955f)
            .combinedClickable(
                interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick,
            ),
    ) {
        if (entry.folder != null) {
            val pressed by interaction.collectIsPressedAsState()
            val fan by animateFloatAsState(if (pressed) 1f else 0f, motion.enterSpring(), label = "FolderFan")
            val count = entry.children.size
            GalleryFolderFrame(
                entry.cover(0, thumbnail), entry.cover(1, thumbnail), entry.cover(2, thumbnail),
                fan, ring, false, selected, selecting, colors,
            )
            GalleryMetadata(
                item.name, colors, null, pluralStringResource(Res.plurals.gallery_stack_artworks_count, count, count),
                onClick, onLongClick, showDetails, dense,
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
        GalleryArtworkFrame(thumb, aspect, ring, tint, selected, selecting, colors = colors)
        GalleryMetadata(
            item.name, colors,
            if (sized) stringResource(Res.string.gallery_dimensions, item.width, item.height) else null,
            if (showDetails) gallerySubtitle(item) else null, onClick, onLongClick, showDetails, dense,
        )
    }
}

@Composable
private fun GalleryEntry.cover(index: Int, thumbnail: @Composable (HomeArtwork) -> ImageBitmap?): FolderPreview {
    val child = children.getOrNull(index) ?: return FolderPreview(null)
    val image = thumbnail(child)
    val width = child.width.takeIf { it > 0 } ?: image?.width ?: 1
    val height = child.height.takeIf { it > 0 } ?: image?.height ?: 1
    return FolderPreview(image, width.toFloat() / height)
}

@Composable
private fun gallerySubtitle(item: HomeArtwork): String? {
    if (item.strokes > 0) return pluralStringResource(Res.plurals.gallery_stroke_count, item.strokes, item.strokes)
    if (item.modified <= 0L) return null
    val minutes = (Clock.System.now().toEpochMilliseconds() - item.modified).coerceAtLeast(0L) / 60_000L
    return when {
        minutes < 1 -> stringResource(Res.string.gallery_time_just_now)
        minutes < 60 -> stringResource(Res.string.gallery_time_minutes_ago, minutes.toInt())
        minutes < 1440 -> stringResource(Res.string.gallery_time_hours_ago, (minutes / 60).toInt())
        else -> stringResource(Res.string.gallery_time_days_ago, (minutes / 1440).toInt())
    }
}
