// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import com.reverie.paint.model.CachedStudioNewsState
import com.reverie.paint.model.StudioNewsActionType
import com.reverie.paint.model.StudioNewsFeed
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.localStudioNews
import com.reverie.paint.studio.resources.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** Hosts supply storage and image codecs. All four callbacks run off the UI thread. */
class StudioNewsSource(
    val version: String,
    val locale: Locale,
    val changelog: () -> String,
    val cached: () -> CachedStudioNewsState?,
    val refresh: (force: Boolean) -> CachedStudioNewsState?,
    val cover: (String) -> ImageBitmap?,
)

@Composable
fun StudioNews(
    source: StudioNewsSource,
    colors: HomePalette,
    backdrop: Modifier?,
    speed: UiAnimationSpeed,
    editing: Boolean,
    onChangelog: () -> Unit,
    onPlugin: ((String?) -> Unit)? = null,
    onUpdate: (() -> Unit)? = null,
) = key(source) {
    val badge = stringResource(Res.string.home_news_badge_update)
    val title = stringResource(Res.string.home_news_version_title)
    val summary = stringResource(Res.string.home_news_fallback_summary)
    val actionLabel = stringResource(Res.string.home_news_action_changelog)
    val fallback by produceState("", source) {
        value = withContext(Dispatchers.IO) { runCatching { source.changelog() }.getOrDefault("") }
    }
    val local = remember(fallback, badge, title, summary, actionLabel) {
        localStudioNews(fallback, source.version, badge, summary, actionLabel) {
            String.format(source.locale, title, it)
        }
    }
    var data by remember { mutableStateOf<CachedStudioNewsState?>(null) }
    val live = data?.feed?.takeIf { it.enabled && it.items.isNotEmpty() }
    val items = live?.items ?: listOf(local)
    val handler = LocalUriHandler.current
    var selected by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    // Restarting cancels the auto-refresh coroutine, so a late result cannot replace a manual refresh.
    LaunchedEffect(request) {
        val force = request > 0
        if (!force) data = withContext(Dispatchers.IO) { runCatching { source.cached() }.getOrNull() }
        val fresh = withContext(Dispatchers.IO) { runCatching { source.refresh(force) }.getOrNull() }
        if (fresh != null) data = fresh
        failed = force && fresh == null
        refreshing = false
    }
    val covers = remember { mutableStateMapOf<String, ImageBitmap>() }
    val loading = remember { mutableSetOf<String>() }
    val scope = rememberCoroutineScope()
    val images = remember { Dispatchers.IO.limitedParallelism(2) }
    fun requestCover(url: String) {
        if (url in covers || !loading.add(url)) return
        scope.launch {
            try {
                val image = withContext(images) { runCatching { source.cover(url) }.getOrNull() }
                if (image != null) {
                    if (covers.size >= 8) covers.remove(covers.keys.first())
                    covers[url] = image
                }
            } finally {
                loading.remove(url)
            }
        }
    }
    StudioNewsCard(
        colors, backdrop, speed, items, live?.carouselIntervalMs ?: StudioNewsFeed.DEFAULT_CAROUSEL_INTERVAL_MS,
        cover = { covers[it] }, isEditingLayout = editing, onRequestCover = ::requestCover,
        onClickItem = { if (!editing) { selected = it.id; failed = false } },
    )
    if (selected != null) {
        val timestamp = data?.fetchedAtMs?.takeIf { live != null && it > 0L }
        val openNotes = { selected = null; onChangelog() }
        StudioNewsDialog(
            items, selected, source.version, cover = { covers[it] },
            syncedTimeText = timestamp?.let { SimpleDateFormat("MM-dd HH:mm", source.locale).format(Date(it)) },
            isRefreshing = refreshing, refreshFailed = failed,
            onRefresh = {
                if (!refreshing) {
                    refreshing = true
                    failed = false
                    request++
                }
            },
            onRequestCover = ::requestCover,
            onOpenChangelog = openNotes,
            onTriggerAction = { action ->
                when (action.type) {
                    StudioNewsActionType.URL -> action.target?.let { runCatching { handler.openUri(it) } }
                    StudioNewsActionType.PLUGIN_MARKET -> { selected = null; onPlugin?.invoke(action.target) }
                    StudioNewsActionType.CHECK_UPDATE -> { selected = null; onUpdate?.invoke() }
                    StudioNewsActionType.CHANGELOG -> openNotes()
                    StudioNewsActionType.NONE -> Unit
                }
            },
            onDismiss = { selected = null },
        )
    }
}
