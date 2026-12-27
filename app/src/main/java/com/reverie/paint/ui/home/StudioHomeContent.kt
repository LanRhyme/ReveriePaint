/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import com.reverie.paint.studio.home.*
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.ic_book_3d
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.core.CreationStatsManager
import com.reverie.paint.core.LanguageManager
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.UpdateManager
import com.reverie.paint.core.goCreate
import com.reverie.paint.core.goReplay
import com.reverie.paint.core.home.StudioNewsRepository
import com.reverie.paint.core.openPluginMarket
import com.reverie.paint.core.openProjectFromGallery
import com.reverie.paint.core.pluginHomeWidgets
import com.reverie.paint.core.pluginHomeWidgetKey
import com.reverie.paint.core.pluginUpgradeRevision
import com.reverie.paint.core.refreshPluginHomeWidgets
import com.reverie.paint.core.releasePluginHomeWidgetSurfaces
import com.reverie.paint.core.startPainting
import com.reverie.paint.core.updateHomeCardLayout
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.model.HomeCardId
import com.reverie.paint.model.HomeCardKey
import com.reverie.paint.model.HomeCardLayoutConfig
import com.reverie.paint.model.Project
import com.reverie.paint.model.ReleaseNotesLocalizer
import com.reverie.paint.model.StudioNewsActionType
import com.reverie.paint.model.StudioNewsFeed
import com.reverie.paint.model.StudioNewsItem
import com.reverie.paint.model.WaveRect
import com.reverie.paint.ui.create.MAX_CANVAS_SIZE
import com.reverie.paint.ui.create.MIN_CANVAS_SIZE
import com.reverie.paint.ui.create.getDeviceScreenResolution
import com.reverie.paint.ui.dialog.ChangelogDialog
import com.reverie.paint.ui.dialog.StudioNewsDialog
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.roundToInt

private data class HeroPreviewResult(
    val bitmap: Bitmap,
    val edgeMatColor: Color?,
)

private const val HERO_PREVIEW_MIN_EDGE = 720
private const val HERO_PREVIEW_MAX_EDGE = 1440

private object HeroPreviewCache {
    /** 按字节预算而非张数限制，避免高分辨率预览图常驻几十 MB 内存 */
    private val maxCacheBytes: Int = run {
        val runtimeBudget = Runtime.getRuntime().maxMemory() / 16L
        runtimeBudget.coerceIn(12L * 1024 * 1024, 40L * 1024 * 1024).toInt()
    }
    private val cache = object : LruCache<String, HeroPreviewResult>(maxCacheBytes) {
        override fun sizeOf(key: String, value: HeroPreviewResult): Int =
            value.bitmap.byteCount.coerceAtLeast(1)
    }
    private val zipExts = setOf("revp", "kra")

    private fun cacheKey(project: Project, maxEdge: Int): String =
        "${project.filePath}:${project.lastModified}:$maxEdge"

    fun peek(project: Project, maxEdge: Int): HeroPreviewResult? {
        val key = cacheKey(project, maxEdge)
        val cached = cache.get(key) ?: return null
        return if (!cached.bitmap.isRecycled) cached else null
    }

    fun load(project: Project, maxEdge: Int): HeroPreviewResult? {
        val key = cacheKey(project, maxEdge)
        peek(project, maxEdge)?.let { return it }

        var bmp: Bitmap? = null
        val src = project.filePath.takeIf { it.isNotBlank() }?.let(::File)
        if (src != null && src.isFile && src.extension.lowercase() in zipExts) {
            val bytes = runCatching {
                ZipFile(src).use { zip ->
                    val entry = zip.getEntry("preview.png")
                        ?: zip.getEntry("mergedimage.png")
                        ?: zip.getEntry("thumbnail.png")
                    entry?.let { zip.getInputStream(it).use { stream -> stream.readBytes() } }
                }
            }.getOrNull()
            if (bytes != null) {
                bmp = decodeBytes(bytes, maxEdge)
            }
        }
        if (bmp == null && project.previewPath.isNotBlank()) {
            val thumbFile = File(project.previewPath)
            if (thumbFile.isFile) {
                bmp = decodeFile(thumbFile, maxEdge)
            }
        }
        val finalBmp = bmp ?: return null
        val edgeColor = sampleEdgeMatColor(finalBmp)
        return HeroPreviewResult(finalBmp, edgeColor).also {
            cache.put(key, it)
        }
    }

    private fun sampleSize(w: Int, h: Int, maxEdge: Int): Int {
        if (w <= 0 || h <= 0) return 1
        val longEdge = max(w, h)
        var sample = 1
        while (longEdge / sample > maxEdge) {
            sample *= 2
        }
        return sample
    }

    private fun decodeBytes(bytes: ByteArray, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
    }

    private fun decodeFile(file: File, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
    }

    private fun sampleEdgeMatColor(bmp: Bitmap): Color? {
        val w = bmp.width
        val h = bmp.height
        if (w < 4 || h < 4) return null
        val pts = listOf(
            2 to 2,
            w - 3 to 2,
            2 to h - 3,
            w - 3 to h - 3,
            w / 2 to 2,
            w / 2 to h - 3,
        )
        var r = 0f
        var g = 0f
        var b = 0f
        var count = 0
        for ((x, y) in pts) {
            val px = bmp.getPixel(x, y)
            if (android.graphics.Color.alpha(px) >= 200) {
                r += android.graphics.Color.red(px) / 255f
                g += android.graphics.Color.green(px) / 255f
                b += android.graphics.Color.blue(px) / 255f
                count++
            }
        }
        if (count == 0) return null
        return Color(r / count, g / count, b / count, 1f)
    }
}

@Composable
private fun rememberHeroArtworkPreview(project: Project?, maxEdge: Int): HeroPreviewResult? {
    if (project == null) return null
    val key = "${project.filePath}:${project.lastModified}:$maxEdge"
    val cached = remember(key) { HeroPreviewCache.peek(project, maxEdge) }
    var loaded by remember(key) { mutableStateOf(cached) }
    LaunchedEffect(key) {
        if (loaded == null) {
            loaded = withContext(Dispatchers.IO) { HeroPreviewCache.load(project, maxEdge) }
        }
    }
    return loaded
}

/**
 * 画室主页 (Studio Home)：
 * - 宽屏横版 / 平板竖屏 / 手机竖屏 三段式自适应架构
 * - 自由拖拽重排卡片：长按任意卡片或进入「编辑布局」后可跨列自由拖拽调整位置，支持添加灵感色板、常用笔刷榜、创作里程碑等扩展卡
 * - 实时免费 API「一言」卡片：接入 Hitokoto / 今日诗词 / 英文名言接口，离线自动回退
 */
@Composable
internal fun StudioHomeContent(
    vm: PaintViewModel,
    colors: AppColors,
    todayKey: String,
    scene: HolidayScene?,
    backdropHazeState: HazeState?,
    selectedHeroPath: String?,
    onSelectHeroPath: (String?) -> Unit,
    onOpenStats: () -> Unit,
    onOpenAuthorSettings: () -> Unit,
    onOpenBook3d: (List<Project>) -> Unit,
    onOpenAutoSaveHistory: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiLocale = ConfigurationCompat.getLocales(LocalConfiguration.current).get(0) ?: Locale.US
    val preferChinese = ReleaseNotesLocalizer.shouldPreferChinese(LanguageManager.getLocale(context = context))

    var isEditingLayout by remember { mutableStateOf(false) }
    val holiday = scene.takeUnless { isEditingLayout }
    var showChangelogDialog by remember { mutableStateOf(false) }

    // 自由拖拽状态
    var rootContainerOffset by remember { mutableStateOf(Offset.Zero) }
    var rootContainerSize by remember { mutableStateOf(IntSize.Zero) }
    val cardBoundsMap = remember { mutableStateMapOf<HomeCardKey, Rect>() }
    BackHandler(enabled = isEditingLayout) {
        isEditingLayout = false
    }

    val allArtworks = remember(vm.projects) {
        val flattened = buildList {
            for (item in vm.projects) {
                if (item.isFolder) {
                    addAll(item.items.filter { !it.isFolder })
                } else {
                    add(item)
                }
            }
        }
        flattened
            .distinctBy { it.filePath }
            .sortedByDescending { it.lastModified }
    }

    val recentArtworks = remember(allArtworks) { allArtworks.take(10) }
    val heroProject = remember(recentArtworks, selectedHeroPath) {
        recentArtworks.firstOrNull { it.filePath == selectedHeroPath } ?: recentArtworks.firstOrNull()
    }

    LaunchedEffect(heroProject?.filePath) {
        if (heroProject?.filePath != selectedHeroPath) {
            onSelectHeroPath(heroProject?.filePath)
        }
    }

    val stats by produceState(
        initialValue = CreationStatsManager.peekCachedSummary() ?: CreationStatsSummary(),
        key1 = vm.projects,
    ) {
        val projects = vm.projects
        value = withContext(Dispatchers.IO) {
            CreationStatsManager.getSummary(context, projects)
        }
    }

    val newsBadgeLabel = stringResource(R.string.home_news_badge_update)
    val newsTitleFmt = stringResource(R.string.home_news_version_title)
    val newsFallbackSummary = stringResource(R.string.home_news_fallback_summary)
    val newsChangelogActionLabel = stringResource(R.string.home_news_action_changelog)
    val uriHandler = LocalUriHandler.current
    val appVersionForNews = BuildConfig.VERSION_NAME.substringBefore('-')

    var localFallbackNews by remember {
        mutableStateOf(
            StudioNewsItem(
                id = "release_${BuildConfig.VERSION_NAME}",
                tag = newsBadgeLabel,
                title = String.format(uiLocale, newsTitleFmt, "v${BuildConfig.VERSION_NAME}"),
                summary = newsFallbackSummary,
            ),
        )
    }
    var newsFeedItems by remember { mutableStateOf(listOf(localFallbackNews)) }
    var newsCarouselMs by remember { mutableLongStateOf(StudioNewsFeed.DEFAULT_CAROUSEL_INTERVAL_MS) }
    var newsSyncedAtMs by remember { mutableStateOf<Long?>(null) }
    var showNewsDialog by remember { mutableStateOf(false) }
    var selectedNewsItemId by remember { mutableStateOf<String?>(null) }
    var isRefreshingNews by remember { mutableStateOf(false) }
    var newsRefreshFailed by remember { mutableStateOf(false) }
    val newsCoverBitmaps = remember { mutableStateMapOf<String, Bitmap>() }
    val inflightNewsCovers = remember { HashSet<String>() }

    fun requestNewsCover(url: String) {
        if (newsCoverBitmaps.containsKey(url) || !inflightNewsCovers.add(url)) return
        scope.launch(Dispatchers.IO) {
            val bmp = StudioNewsRepository.fetchCoverBitmap(url)
            withContext(Dispatchers.Main) {
                inflightNewsCovers.remove(url)
                if (bmp != null) {
                    newsCoverBitmaps[url] = bmp
                }
            }
        }
    }

    fun applyRemoteOrFallback(
        feed: StudioNewsFeed?,
        fetchedAtMs: Long?,
        fallback: StudioNewsItem,
    ) {
        if (feed != null && feed.enabled && feed.items.isNotEmpty()) {
            newsFeedItems = feed.items
            newsCarouselMs = feed.carouselIntervalMs
            newsSyncedAtMs = fetchedAtMs
        } else {
            newsFeedItems = listOf(fallback)
            newsCarouselMs = StudioNewsFeed.DEFAULT_CAROUSEL_INTERVAL_MS
            newsSyncedAtMs = null
        }
    }

    LaunchedEffect(
        preferChinese,
        newsBadgeLabel,
        newsTitleFmt,
        newsFallbackSummary,
        newsChangelogActionLabel,
    ) {
        val (fallback, cached, needFetch) = withContext(Dispatchers.IO) {
            val fb = StudioNewsRepository.loadLocalChangelogFallback(
                context = context,
                badge = newsBadgeLabel,
                titleFmt = newsTitleFmt,
                fallbackSummary = newsFallbackSummary,
                changelogActionLabel = newsChangelogActionLabel,
                preferChinese = preferChinese,
                locale = uiLocale,
            )
            val c = StudioNewsRepository.loadCachedFeed(
                context = context,
                preferChinese = preferChinese,
                appVersion = appVersionForNews,
            )
            Triple(fb, c, StudioNewsRepository.shouldAutoRefresh(context))
        }
        localFallbackNews = fallback
        applyRemoteOrFallback(cached?.feed, cached?.fetchedAtMs, fallback)

        if (needFetch) {
            val fetched = withContext(Dispatchers.IO) {
                StudioNewsRepository.fetchAndCacheFeed(
                    context = context,
                    preferChinese = preferChinese,
                    appVersion = appVersionForNews,
                    forceRefresh = false,
                ).getOrNull()
            }
            if (fetched != null) {
                applyRemoteOrFallback(fetched.feed, fetched.fetchedAtMs, fallback)
            }
        }
    }

    // 一言：优先展示上次缓存，按日期判断是否请求公开接口；请求失败保留旧内容
    var currentQuote by remember(preferChinese) {
        mutableStateOf(
            DailyQuoteStore.peekCached(preferChinese)
                ?: DailyQuoteStore.fallbackQuote(preferChinese),
        )
    }
    var quoteLoading by remember { mutableStateOf(false) }

    val refreshLiveQuote: () -> Unit = {
        if (!quoteLoading) {
            quoteLoading = true
            scope.launch {
                val fetched = DailyQuoteStore.fetchAndCache(context, preferChinese)
                if (fetched != null) {
                    currentQuote = fetched
                }
                quoteLoading = false
            }
        }
    }

    LaunchedEffect(preferChinese) {
        val cached = withContext(Dispatchers.IO) {
            DailyQuoteStore.loadCached(context, preferChinese)
        }
        if (cached != null) {
            currentQuote = cached.quote
        }
        if (cached == null || !DailyQuoteStore.isToday(cached.day)) {
            quoteLoading = true
            val fetched = DailyQuoteStore.fetchAndCache(context, preferChinese)
            if (fetched != null) {
                currentQuote = fetched
            }
            quoteLoading = false
        }
    }

    val effectiveHaze = if (vm.blurBackground) backdropHazeState else null
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val pluginWidgetEntries = vm.pluginHomeWidgets
    val availablePluginCards = remember(pluginWidgetEntries) { pluginWidgetEntries.map { it.cardKey } }
    val pluginWidgetByCardKey = remember(pluginWidgetEntries) {
        pluginWidgetEntries.associateBy { it.cardKey }
    }
    val pluginWidgetTitles = remember(pluginWidgetEntries) {
        pluginWidgetEntries.associate { it.cardKey to it.name }
    }
    val layoutConfig = vm.homeCardLayout.normalized()
    val visibleCards = layoutConfig.visibleCards(availablePluginCards)
    val hiddenCards = layoutConfig.hiddenCards(availablePluginCards)
    val heroCardKey = HomeCardKey.Builtin(HomeCardId.CONTINUE_ARTWORK)

    val visiblePluginWidgetKeys = visibleCards
        .filterIsInstance<HomeCardKey.PluginWidget>()
        .mapNotNull { pluginWidgetByCardKey[it]?.key }
    val latestVisiblePluginWidgetKeys by rememberUpdatedState(visiblePluginWidgetKeys)
    val onScreenPluginWidgetKeys by remember {
        derivedStateOf {
            if (rootContainerSize == IntSize.Zero) {
                emptyList()
            } else {
                val viewportTop = rootContainerOffset.y
                val viewportBottom = viewportTop + rootContainerSize.height
                val expected = latestVisiblePluginWidgetKeys.toSet()
                cardBoundsMap.entries
                    .asSequence()
                    .filter { (key, rect) ->
                        key is HomeCardKey.PluginWidget &&
                            rect.bottom > viewportTop &&
                            rect.top < viewportBottom
                    }
                    .mapNotNull { (key, _) ->
                        val widgetKey = key as? HomeCardKey.PluginWidget ?: return@mapNotNull null
                        pluginHomeWidgetKey(widgetKey.pluginId, widgetKey.widgetId)
                            .takeIf { it in expected }
                    }
                    .toList()
            }
        }
    }
    val onScreenPluginWidgetKeySet = remember(onScreenPluginWidgetKeys) {
        onScreenPluginWidgetKeys.toSet()
    }
    LaunchedEffect(visiblePluginWidgetKeys, onScreenPluginWidgetKeys, vm.pluginUpgradeRevision) {
        vm.refreshPluginHomeWidgets(visiblePluginWidgetKeys, onScreenPluginWidgetKeys)
    }
    DisposableEffect(Unit) {
        onDispose { vm.releasePluginHomeWidgetSurfaces() }
    }

    LaunchedEffect(visibleCards) {
        cardBoundsMap.keys.retainAll(visibleCards.toSet())
    }

    val quoteCopiedToast = stringResource(R.string.home_quote_copied)
    val pluginWidgetLimitToast = stringResource(
        R.string.home_plugin_widget_limit,
        HomeCardLayoutConfig.MAX_VISIBLE_PLUGIN_WIDGETS,
    )

    val renderBuiltinCardBody: @Composable (HomeCardId) -> Unit = { cardId ->
        when (cardId) {
            HomeCardId.CONTINUE_ARTWORK -> EaselSpotlightCard(
                colors = colors,
                hazeState = effectiveHaze,
                heroProject = heroProject,
                recentArtworks = recentArtworks,
                isPhone = LocalConfiguration.current.screenWidthDp < 600,
                uiLocale = uiLocale,
                onSelectProject = { if (!isEditingLayout) onSelectHeroPath(it.filePath) },
                onContinueProject = { project, bounds ->
                    if (!isEditingLayout) {
                        vm.openProjectFromGallery(
                            p = project,
                            cardBoundsPx = bounds?.let {
                                WaveRect(it.left, it.top, it.right, it.bottom)
                            },
                        )
                    }
                },
                onReplayProject = { project ->
                    if (!isEditingLayout) {
                        vm.goReplay(project)
                    }
                },
                onStartNew = {
                    if (!isEditingLayout) {
                        vm.createInitialMode = 0
                        vm.goCreate()
                    }
                },
            )

            HomeCardId.DAILY_QUOTE -> DailyQuoteCard(
                colors = colors.homePalette(),
                backdrop = colors.dashboardBackdrop(effectiveHaze),
                quote = HomeQuote(currentQuote.text, currentQuote.author),
                preferChinese = preferChinese,
                isLoading = quoteLoading,
                isEditing = isEditingLayout,
                onRefresh = refreshLiveQuote,
                onCopy = {
                    val dash = if (preferChinese) "——" else "—"
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("quote", "${currentQuote.text} $dash ${currentQuote.author}"))
                    Toast.makeText(context, quoteCopiedToast, Toast.LENGTH_SHORT).show()
                },
            )

            HomeCardId.CREATION_RHYTHM -> DelicateHeatmapCard(
                vm = vm,
                holiday = holiday,
                todayKey = todayKey,
                colors = colors,
                hazeState = effectiveHaze,
                stats = stats,
                isPhone = LocalConfiguration.current.screenWidthDp < 600,
                preferChinese = preferChinese,
                uiLocale = uiLocale,
                onClick = { if (!isEditingLayout) onOpenStats() },
            )

            HomeCardId.STUDIO_NEWS -> StudioNewsCard(
                colors = colors,
                hazeState = effectiveHaze,
                items = newsFeedItems,
                carouselIntervalMs = newsCarouselMs,
                coverBitmaps = newsCoverBitmaps,
                isEditingLayout = isEditingLayout,
                onRequestCover = ::requestNewsCover,
                onClickItem = { item ->
                    if (!isEditingLayout) {
                        selectedNewsItemId = item.id
                        newsRefreshFailed = false
                        showNewsDialog = true
                    }
                },
            )

            HomeCardId.QUICK_CANVAS -> QuickCanvasCard(
                colors = colors.homePalette(),
                backdrop = colors.dashboardBackdrop(effectiveHaze),
                animation = true,
                infinite = remember(LocalConfiguration.current) {
                    val (width, height) = getDeviceScreenResolution(context)
                    IntSize(
                        width.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE),
                        height.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE),
                    )
                },
                onLaunchPreset = { preset ->
                    if (!isEditingLayout) {
                        vm.startPainting(
                            w = preset.width,
                            h = preset.height,
                            dpi = 300,
                            animation = preset.animation,
                            infiniteCanvas = preset.infinite,
                        )
                    }
                },
                onOpenTemplates = {
                    if (!isEditingLayout) {
                        vm.createInitialMode = 1
                        vm.goCreate()
                    }
                },
                onOpenCustomCreate = {
                    if (!isEditingLayout) {
                        vm.createInitialMode = 0
                        vm.goCreate()
                    }
                },
            )

            HomeCardId.STUDIO_SHORTCUTS -> StudioShortcutsRowCard(
                vm = vm,
                colors = colors,
                hazeState = effectiveHaze,
                artworkCount = allArtworks.size,
                onOpenCollab = {
                    if (!isEditingLayout) {
                        if (vm.collab.isActive) {
                            vm.collab.showRoomSheet = true
                        } else {
                            vm.collab.showLobbyDialog = true
                        }
                    }
                },
                onOpenBook3d = {
                    if (!isEditingLayout) onOpenBook3d(allArtworks)
                },
                onOpenAutoSaveHistory = {
                    if (!isEditingLayout) onOpenAutoSaveHistory()
                },
            )

            HomeCardId.COLOR_INSPIRATION -> ColorInspirationCard(
                vm = vm,
                colors = colors,
                hazeState = effectiveHaze,
                heroProject = heroProject,
                preferChinese = preferChinese,
                isEditing = isEditingLayout,
            )

            HomeCardId.TOP_BRUSHES -> TopBrushesCard(
                colors = colors,
                hazeState = effectiveHaze,
                stats = stats,
                uiLocale = uiLocale,
                onClick = { if (!isEditingLayout) onOpenStats() },
            )

            HomeCardId.CREATION_MILESTONES -> CreationMilestonesCard(
                colors = colors,
                hazeState = effectiveHaze,
                stats = stats,
                uiLocale = uiLocale,
                onClick = { if (!isEditingLayout) onOpenStats() },
            )
        }
    }

    val renderCardBody: @Composable (HomeCardKey) -> Unit = { cardKey ->
        when (cardKey) {
            is HomeCardKey.Builtin -> renderBuiltinCardBody(cardKey.id)
            is HomeCardKey.PluginWidget -> {
                val entry = pluginWidgetByCardKey[cardKey]
                if (entry != null) {
                    PluginHomeWidgetCard(
                        vm = vm,
                        colors = colors,
                        hazeState = effectiveHaze,
                        entry = entry,
                        isEditing = isEditingLayout,
                        isOnScreen = entry.key in onScreenPluginWidgetKeySet,
                    )
                }
            }
        }
    }

    HomeDashboardLayout(
        colors = colors.homePalette(),
        visibleCards = visibleCards,
        heroCardKey = heroCardKey,
        isEditingLayout = isEditingLayout,
        onStartEditing = { isEditingLayout = true },
        onMove = { from, to -> vm.updateHomeCardLayout(layoutConfig.moveTo(from, to, availablePluginCards)) },
        onHide = { id -> vm.updateHomeCardLayout(layoutConfig.toggleVisibility(id, availablePluginCards)) },
        onBounds = { id, bounds -> cardBoundsMap[id] = bounds },
        onViewport = { offset, size ->
            rootContainerOffset = offset
            rootContainerSize = size
        },
        statusTop = statusTop,
        navBottom = navBottom,
        renderCardBody = renderCardBody,
        header = { isPhone ->
            StudioGreetingHeader(
                todayKey = todayKey,
                holiday = holiday.takeUnless {
                    HomeCardKey.Builtin(HomeCardId.CREATION_RHYTHM) in visibleCards
                },
                vm = vm,
                colors = colors,
                stats = stats,
                hazeState = effectiveHaze,
                isPhone = isPhone,
                isEditingLayout = isEditingLayout,
                uiLocale = uiLocale,
                onClickAuthor = onOpenAuthorSettings,
                onClickStats = onOpenStats,
                onToggleEdit = {
                    isEditingLayout = !isEditingLayout
                },
                onResetLayout = {
                    vm.updateHomeCardLayout(HomeCardLayoutConfig())
                },
            )

            AnimatedVisibility(visible = isEditingLayout) {
                Text(
                    text = stringResource(R.string.home_edit_drag_hint),
                    color = colors.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

        },
        footer = {
            AnimatedVisibility(
                visible = isEditingLayout && hiddenCards.isNotEmpty(),
                enter = Motion.expandEnter(),
                exit = Motion.collapseExit(),
            ) {
                HiddenCardsTray(
                    hiddenCards = hiddenCards,
                    title = { card ->
                        when (card) {
                            is HomeCardKey.Builtin -> stringResource(cardTitleRes(card.id))
                            is HomeCardKey.PluginWidget -> pluginWidgetTitles[card] ?: card.widgetId
                        }
                    },
                    colors = colors.homePalette(),
                    backdrop = colors.dashboardBackdrop(effectiveHaze),
                    onRestoreCard = { cardKey ->
                        val visiblePluginWidgetCount =
                            visibleCards.count { it is HomeCardKey.PluginWidget }
                        if (cardKey is HomeCardKey.PluginWidget &&
                            visiblePluginWidgetCount >= HomeCardLayoutConfig.MAX_VISIBLE_PLUGIN_WIDGETS
                        ) {
                            Toast.makeText(
                                context,
                                pluginWidgetLimitToast,
                                Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            vm.updateHomeCardLayout(
                                layoutConfig.toggleVisibility(cardKey, availablePluginCards),
                            )
                        }
                    },
                )
            }

        },
        decoration = {
            if (holiday != null && !vm.isDraggingExternal) {
                HolidaySnow(holiday, vm.holidaySnowEnabled, colors.isDarkTheme(), backdropHazeState != null)
            }
        },
    )

    if (showNewsDialog) {
        val syncedTimeText = newsSyncedAtMs?.let { ts ->
            SimpleDateFormat("MM-dd HH:mm", uiLocale).format(Date(ts))
        }
        StudioNewsDialog(
            items = newsFeedItems,
            initialItemId = selectedNewsItemId,
            coverBitmaps = newsCoverBitmaps,
            syncedTimeText = syncedTimeText,
            isRefreshing = isRefreshingNews,
            refreshFailed = newsRefreshFailed,
            onRefresh = {
                if (!isRefreshingNews) {
                    isRefreshingNews = true
                    newsRefreshFailed = false
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            StudioNewsRepository.fetchAndCacheFeed(
                                context = context,
                                preferChinese = preferChinese,
                                appVersion = appVersionForNews,
                                forceRefresh = true,
                            )
                        }
                        isRefreshingNews = false
                        res.onSuccess { fetched ->
                            applyRemoteOrFallback(fetched.feed, fetched.fetchedAtMs, localFallbackNews)
                            selectedNewsItemId = newsFeedItems.firstOrNull()?.id
                        }.onFailure {
                            newsRefreshFailed = true
                        }
                    }
                }
            },
            onRequestCover = ::requestNewsCover,
            onOpenChangelog = {
                showNewsDialog = false
                showChangelogDialog = true
            },
            onTriggerAction = { action ->
                when (action.type) {
                    StudioNewsActionType.URL -> {
                        val target = action.target
                        if (!target.isNullOrBlank()) {
                            runCatching { uriHandler.openUri(target) }
                        }
                    }
                    StudioNewsActionType.PLUGIN_MARKET -> {
                        showNewsDialog = false
                        vm.openPluginMarket(action.target)
                    }
                    StudioNewsActionType.CHANGELOG -> {
                        showNewsDialog = false
                        showChangelogDialog = true
                    }
                    StudioNewsActionType.CHECK_UPDATE -> {
                        showNewsDialog = false
                        if (!UpdateManager.isChecking) {
                            UpdateManager.checkForUpdates(context, isManual = true)
                        }
                    }
                    StudioNewsActionType.NONE -> Unit
                }
            },
            onDismiss = { showNewsDialog = false },
        )
    }

    if (showChangelogDialog) {
        ChangelogDialog(
            onDismiss = { showChangelogDialog = false },
        )
    }
}

@Composable
private fun AppColors.dashboardBackdrop(hazeState: HazeState?): Modifier? {
    if (hazeState == null) return null
    val alpha = if (panel.luminance() < 0.5f) 0.44f else 0.64f
    return Modifier.hazeEffect(state = hazeState, style = Glass.dockStyle(alpha = alpha))
}

@Composable
internal fun StudioGlassSurface(
    colors: AppColors,
    hazeState: HazeState?,
    shape: Shape = PaintCornerShape(Theme.corners.panel),
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    emphasized: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    HomeCardSurface(
        colors.homePalette(), colors.dashboardBackdrop(hazeState), shape,
        modifier, contentPadding, emphasized, onClick, content,
    )
}

@Composable
private fun StudioGreetingHeader(
    todayKey: String,
    holiday: HolidayScene?,
    vm: PaintViewModel,
    colors: AppColors,
    stats: CreationStatsSummary,
    hazeState: HazeState?,
    isPhone: Boolean,
    isEditingLayout: Boolean,
    uiLocale: Locale,
    onClickAuthor: () -> Unit,
    onClickStats: () -> Unit,
    onToggleEdit: () -> Unit,
    onResetLayout: () -> Unit,
) {
    var hour by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) }
    val todaySeconds = stats.dailyActivities[todayKey]?.durationSeconds ?: 0L
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        }
    }

    StudioGreetingHeader(
        hour = hour,
        colors = colors.homePalette(),
        backdrop = colors.dashboardBackdrop(hazeState),
        isPhone = isPhone,
        isEditingLayout = isEditingLayout,
        onClickAuthor = onClickAuthor,
        onToggleEdit = onToggleEdit,
        onResetLayout = onResetLayout,
        artist = vm.authorProfile.nickname.ifBlank { vm.authorProfile.name },
        subtitle = if (holiday != null) {
            { HolidayPalette(vm, colors, holiday, HolidayAnchor.GREETING, isPhone) }
        } else null,
        status = if (stats.currentStreakDays > 0 || todaySeconds >= 60L) {
            { StatusBadgeChip(colors, hazeState, stats, todaySeconds, uiLocale, onClickStats) }
        } else null,
    )
}

@Composable
private fun StatusBadgeChip(
    colors: AppColors,
    hazeState: HazeState?,
    stats: CreationStatsSummary,
    todaySeconds: Long,
    uiLocale: Locale,
    onClick: () -> Unit,
) {
    if (stats.currentStreakDays <= 0 && todaySeconds < 60L) return
    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
        onClick = onClick,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (stats.currentStreakDays > 0) {
                Icon(
                    imageVector = Icons.Rounded.LocalFireDepartment,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(R.string.home_streak_days_chip, stats.currentStreakDays),
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_clock),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(
                        R.string.home_today_duration_chip,
                        formatCompactDuration(todaySeconds, uiLocale),
                    ),
                    color = colors.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun Project.dashboardArt() = HomeArtwork(
    filePath, name, lastModified, width, height, layerCount, elapsedSeconds, folderPath, strokeCount,
)

@Composable
private fun EaselSpotlightCard(
    colors: AppColors,
    hazeState: HazeState?,
    heroProject: Project?,
    recentArtworks: List<Project>,
    isPhone: Boolean,
    uiLocale: Locale,
    onSelectProject: (Project) -> Unit,
    onContinueProject: (Project, Rect?) -> Unit,
    onReplayProject: (Project) -> Unit,
    onStartNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val heroDecodeEdge = remember(
        configuration.screenWidthDp,
        configuration.screenHeightDp,
        density.density,
    ) {
        val shortSidePx = minOf(configuration.screenWidthDp, configuration.screenHeightDp) * density.density
        shortSidePx.roundToInt().coerceIn(HERO_PREVIEW_MIN_EDGE, HERO_PREVIEW_MAX_EDGE)
    }

    val byPath = remember(recentArtworks) { recentArtworks.associateBy { it.filePath } }
    EaselSpotlightCard(
        colors = colors.homePalette(),
        backdrop = colors.dashboardBackdrop(hazeState),
        heroProject = heroProject?.dashboardArt(),
        recentArtworks = remember(recentArtworks) { recentArtworks.map { it.dashboardArt() } },
        isPhone = isPhone,
        modifier = modifier,
        preview = {
            rememberHeroArtworkPreview(heroProject, heroDecodeEdge)?.let {
                HeroImage(it.bitmap.asImageBitmap(), it.edgeMatColor)
            }
        },
        thumbnail = { item -> rememberThumbnail(byPath[item.key]?.previewPath, item.modified)?.asImageBitmap() },
        thumbnailFraction = { byPath.getValue(it.key).thumbnailFraction },
        thumbnailScale = { byPath.getValue(it.key).thumbnailScale },
        formatDuration = { formatCompactDuration(it, uiLocale) },
        onSelectProject = { byPath[it.key]?.let(onSelectProject) },
        onContinueProject = { _, rect -> if (heroProject != null) onContinueProject(heroProject, rect) },
        onStartNew = onStartNew,
        badges = {
            if (heroProject != null) {
                if (heroProject.hasRecording || heroProject.isAnimation || heroProject.isInfiniteCanvas) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (heroProject.hasRecording) {
                            GalleryMicroBadge(
                                text = stringResource(R.string.replay_title),
                                iconRes = R.drawable.ic_play,
                                containerColor = colors.panel.copy(alpha = 0.86f),
                                contentColor = colors.text,
                                borderColor = colors.hairline,
                                dense = false,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onReplayProject(heroProject) },
                            )
                        }
                        if (heroProject.isInfiniteCanvas || heroProject.isAnimation) {
                            val infinite = heroProject.isInfiniteCanvas
                            GalleryMicroBadge(
                                text = stringResource(
                                    if (infinite) R.string.infinite_canvas_name else R.string.gallery_badge_anim,
                                ),
                                iconRes = if (infinite) R.drawable.ic_infinity else null,
                                containerColor = colors.panel.copy(alpha = 0.86f),
                                contentColor = colors.accent,
                                borderColor = colors.hairline,
                                dense = isPhone,
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun DelicateHeatmapCard(
    vm: PaintViewModel,
    holiday: HolidayScene?,
    todayKey: String,
    colors: AppColors,
    hazeState: HazeState?,
    stats: CreationStatsSummary,
    isPhone: Boolean,
    preferChinese: Boolean,
    uiLocale: Locale,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var playing by remember(holiday) { mutableStateOf(false) }
    BackHandler(playing) { playing = false }
    val sdf = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val levels = remember(todayKey, stats.dailyActivities) {
        val cal = Calendar.getInstance()
        val dayOfWeek = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val weeks = 24
        cal.add(Calendar.DAY_OF_YEAR, 7 - dayOfWeek - weeks * 7)
        List(weeks) {
            List(7) {
                val level = stats.dailyActivities[sdf.format(cal.time)]?.level ?: 0
                cal.add(Calendar.DAY_OF_YEAR, 1)
                level
            }
        }
    }
    HomeActivityCard(
        colors.homePalette(), colors.dashboardBackdrop(hazeState), isPhone,
        weekLabels = if (preferChinese) {
            listOf("一", "", "三", "", "五", "", "日")
        } else {
            listOf("M", "", "W", "", "F", "", "S")
        },
        levels = { levels.takeLast(it) },
        summary = stringResource(R.string.home_heatmap_total_strokes, String.format(uiLocale, "%,d", stats.totalStrokes)),
        onClick = onClick,
        modifier = modifier,
        playing = playing,
        overlay = { weeks ->
            if (holiday != null) {
                HolidayPixelBoard(vm, holiday, colors, weeks, Modifier.matchParentSize(), onClose = { playing = false })
            }
        },
        gift = { if (holiday != null) HolidayPixelGift(holiday, colors) { playing = true } },
    )
}

@Composable
private fun StudioShortcutsRowCard(
    vm: PaintViewModel,
    colors: AppColors,
    hazeState: HazeState?,
    artworkCount: Int,
    onOpenCollab: () -> Unit,
    onOpenBook3d: () -> Unit,
    onOpenAutoSaveHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val collabHighlighted = vm.collab.isActive || (vm.collab.showRecoveryBanner && vm.collab.recoverableSession != null)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ShortcutMiniTile(
            colors = colors.homePalette(),
            backdrop = colors.dashboardBackdrop(hazeState),
            label = stringResource(R.string.home_shortcut_collab_title),
            iconVector = Icons.Rounded.Groups,
            highlighted = collabHighlighted,
            onClick = onOpenCollab,
            modifier = Modifier.weight(1f),
        )
        ShortcutMiniTile(
            colors = colors.homePalette(),
            backdrop = colors.dashboardBackdrop(hazeState),
            label = stringResource(R.string.home_shortcut_book3d_title),
            iconRes = Res.drawable.ic_book_3d,
            enabled = artworkCount > 0,
            onClick = onOpenBook3d,
            modifier = Modifier.weight(1f),
        )
        ShortcutMiniTile(
            colors = colors.homePalette(),
            backdrop = colors.dashboardBackdrop(hazeState),
            label = stringResource(R.string.home_shortcut_autosave_title),
            iconVector = Icons.Rounded.History,
            onClick = onOpenAutoSaveHistory,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun cardTitleRes(id: HomeCardId): Int = when (id) {
    HomeCardId.CONTINUE_ARTWORK -> R.string.home_card_continue_title
    HomeCardId.DAILY_QUOTE -> R.string.home_card_quote_title
    HomeCardId.CREATION_RHYTHM -> R.string.home_card_rhythm_title
    HomeCardId.STUDIO_NEWS -> R.string.home_card_news_title
    HomeCardId.QUICK_CANVAS -> R.string.home_card_quick_canvas_title
    HomeCardId.STUDIO_SHORTCUTS -> R.string.home_card_shortcuts_title
    HomeCardId.COLOR_INSPIRATION -> R.string.home_card_palette_title
    HomeCardId.TOP_BRUSHES -> R.string.home_card_brushes_title
    HomeCardId.CREATION_MILESTONES -> R.string.home_card_milestones_title
}

private fun formatCompactDuration(seconds: Long, locale: Locale): String {
    if (seconds <= 0L) return "0m"
    val hours = seconds / 3600
    val mins = (seconds % 3600) / 60
    return if (hours > 0) {
        String.format(locale, "%dh %dm", hours, mins)
    } else {
        String.format(locale, "%dm", mins.coerceAtLeast(1))
    }
}
