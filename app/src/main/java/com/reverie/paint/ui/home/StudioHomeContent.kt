/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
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
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.WaveRect
import com.reverie.paint.ui.create.MAX_CANVAS_SIZE
import com.reverie.paint.ui.create.MIN_CANVAS_SIZE
import com.reverie.paint.ui.create.getDeviceScreenResolution
import com.reverie.paint.ui.dialog.ChangelogDialog
import com.reverie.paint.ui.dialog.StudioNewsDialog
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.glassRimBrush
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
import androidx.compose.ui.res.pluralStringResource
import top.reverienook.revo.ui.RevoBadge
import top.reverienook.revo.ui.pressScale

private data class QuickCanvasPreset(
    val id: String,
    val labelRes: Int,
    val width: Int,
    val height: Int,
    val animation: Boolean = false,
    val infinite: Boolean = false,
)

private fun quickCanvasPresets(screenWidth: Int, screenHeight: Int) = listOf(
    QuickCanvasPreset("square", R.string.home_quick_preset_square, 2048, 2048),
    QuickCanvasPreset(
        "infinite", R.string.infinite_canvas_name,
        screenWidth.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE),
        screenHeight.coerceIn(MIN_CANVAS_SIZE, MAX_CANVAS_SIZE),
        infinite = true,
    ),
    QuickCanvasPreset("a4", R.string.home_quick_preset_a4, 2480, 3508),
    QuickCanvasPreset("landscape", R.string.home_quick_preset_landscape, 2560, 1440),
    QuickCanvasPreset("phone", R.string.home_quick_preset_phone, 1440, 3200),
    QuickCanvasPreset("animation", R.string.home_quick_preset_animation, 1920, 1080, animation = true),
)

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
    val view = LocalView.current
    val density = LocalDensity.current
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
    val dragHandleBoundsMap = remember { mutableStateMapOf<HomeCardKey, Rect>() }
    val hideButtonBoundsMap = remember { mutableStateMapOf<HomeCardKey, Rect>() }
    var draggingCardId by remember { mutableStateOf<HomeCardKey?>(null) }
    var dragOriginRect by remember { mutableStateOf<Rect?>(null) }
    var dragStartPointerRoot by remember { mutableStateOf(Offset.Zero) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var lastSwapTimeMs by remember { mutableLongStateOf(0L) }
    var lastSwappedWith by remember { mutableStateOf<HomeCardKey?>(null) }

    BackHandler(enabled = isEditingLayout) {
        isEditingLayout = false
        draggingCardId = null
        dragDelta = Offset.Zero
        dragOriginRect = null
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
    val latestVisibleCards by rememberUpdatedState(visibleCards)
    val latestConfig by rememberUpdatedState(layoutConfig)
    val latestAvailablePluginCards by rememberUpdatedState(availablePluginCards)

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
        dragHandleBoundsMap.keys.retainAll(visibleCards.toSet())
        hideButtonBoundsMap.keys.retainAll(visibleCards.toSet())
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
                colors = colors,
                hazeState = effectiveHaze,
                quote = currentQuote,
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
                colors = colors,
                hazeState = effectiveHaze,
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

    val startCardDrag: (HomeCardKey, Offset, Boolean) -> Unit = { cardId, pointerRoot, enterEdit ->
        if (enterEdit) {
            isEditingLayout = true
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        draggingCardId = cardId
        dragOriginRect = cardBoundsMap[cardId]
        dragStartPointerRoot = pointerRoot
        dragDelta = Offset.Zero
        lastSwappedWith = null
        lastSwapTimeMs = SystemClock.uptimeMillis()
    }

    val stepCardDrag: (Offset) -> Unit = { delta ->
        val activeId = draggingCardId
        if (activeId != null) {
            dragDelta += delta
            val pointerRoot = dragStartPointerRoot + dragDelta
            val now = SystemClock.uptimeMillis()
            if (now - lastSwapTimeMs > 240L) {
                val target = latestVisibleCards.firstOrNull { candidate ->
                    candidate != activeId && cardBoundsMap[candidate]?.contains(pointerRoot) == true
                }
                if (target != null && (target != lastSwappedWith || now - lastSwapTimeMs > 550L)) {
                    lastSwapTimeMs = now
                    lastSwappedWith = target
                    vm.updateHomeCardLayout(latestConfig.moveTo(activeId, target, latestAvailablePluginCards))
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }
    }

    val endCardDrag: () -> Unit = {
        draggingCardId = null
        dragDelta = Offset.Zero
        dragOriginRect = null
        lastSwappedWith = null
    }

    val renderDraggableModule: @Composable (HomeCardKey, Modifier) -> Unit = { cardKey, mod ->
        key(cardKey) {
            val isBeingDragged = draggingCardId == cardKey
            EditableCardSlot(
                cardKey = cardKey,
                isEditing = isEditingLayout,
                isBeingDragged = isBeingDragged,
                canHide = visibleCards.size > 1,
                colors = colors,
                onBoundsChanged = { rect -> cardBoundsMap[cardKey] = rect },
                onHandleBoundsChanged = { rect -> dragHandleBoundsMap[cardKey] = rect },
                onHideBoundsChanged = { rect -> hideButtonBoundsMap[cardKey] = rect },
                onHide = {
                    vm.updateHomeCardLayout(
                        latestConfig.toggleVisibility(cardKey, latestAvailablePluginCards),
                    )
                },
                modifier = mod,
            ) {
                renderCardBody(cardKey)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                rootContainerOffset = coords.positionInRoot()
                rootContainerSize = coords.size
            }
            .pointerInput(isEditingLayout) {
                if (isEditingLayout) {
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        val downRoot = rootContainerOffset + down.position
                        val hitId = latestVisibleCards.firstOrNull { id ->
                            cardBoundsMap[id]?.contains(downRoot) == true
                        } ?: return@awaitEachGesture

                        if (hideButtonBoundsMap[hitId]?.contains(downRoot) == true) {
                            return@awaitEachGesture
                        }

                        val grabbedHandle = dragHandleBoundsMap[hitId]?.contains(downRoot) == true
                        val slop = viewConfiguration.touchSlop
                        var activeDrag = false
                        var lastPos = down.position

                        try {
                            if (grabbedHandle) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) break
                                    val moved = change.position - down.position
                                    if (!activeDrag) {
                                        if (moved.getDistance() > slop * 0.4f) {
                                            activeDrag = true
                                            change.consume()
                                            startCardDrag(hitId, downRoot, false)
                                            stepCardDrag(moved)
                                        }
                                    } else {
                                        change.consume()
                                        stepCardDrag(change.position - lastPos)
                                    }
                                    lastPos = change.position
                                }
                            } else {
                                // 按住卡片非把手区域 200ms 进入拖拽；若先大幅滑动则让给页面滚动
                                val holdTimedOut = withTimeoutOrNull(200L) {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed) return@withTimeoutOrNull false
                                        if ((change.position - down.position).getDistance() > slop) {
                                            return@withTimeoutOrNull false
                                        }
                                    }
                                    @Suppress("UNREACHABLE_CODE")
                                    false
                                }
                                if (holdTimedOut != null) {
                                    return@awaitEachGesture
                                }
                                activeDrag = true
                                startCardDrag(hitId, downRoot, false)
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) break
                                    change.consume()
                                    stepCardDrag(change.position - lastPos)
                                    lastPos = change.position
                                }
                            }
                        } finally {
                            if (activeDrag) endCardDrag()
                        }
                    }
                } else {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { localOffset ->
                            val downRoot = rootContainerOffset + localOffset
                            val hitId = latestVisibleCards.firstOrNull { id ->
                                cardBoundsMap[id]?.contains(downRoot) == true
                            } ?: return@detectDragGesturesAfterLongPress
                            startCardDrag(hitId, downRoot, true)
                        },
                        onDrag = { change, dragAmount ->
                            if (draggingCardId != null) {
                                change.consume()
                                stepCardDrag(dragAmount)
                            }
                        },
                        onDragEnd = { endCardDrag() },
                        onDragCancel = { endCardDrag() },
                    )
                }
            },
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val viewportHeight = maxHeight
            val isLandscapeSplit = maxWidth >= 840.dp && maxWidth > maxHeight
            val isTabletPortrait = !isLandscapeSplit && maxWidth >= 600.dp
            val isPhone = maxWidth < 600.dp

            val horizontalPad = when {
                isLandscapeSplit -> 48.dp
                isTabletPortrait -> 34.dp
                else -> 18.dp
            }
            val scrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState, enabled = draggingCardId == null),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = viewportHeight)
                        .padding(
                            start = horizontalPad,
                            end = horizontalPad,
                            top = statusTop + if (isPhone) 18.dp else 30.dp,
                            bottom = navBottom + if (isPhone) 98.dp else 112.dp,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = if (isLandscapeSplit) Arrangement.Center else Arrangement.Top,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(
                                max = when {
                                    isLandscapeSplit -> 960.dp
                                    isTabletPortrait -> 720.dp
                                    else -> 560.dp
                                },
                            )
                            .then(
                                if (Motion.currentSpeed == UiAnimationSpeed.OFF) Modifier
                                else Modifier.animateContentSize(),
                            ),
                        verticalArrangement = Arrangement.spacedBy(if (isPhone) 14.dp else 20.dp),
                    ) {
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
                                if (!isEditingLayout) {
                                    draggingCardId = null
                                    dragDelta = Offset.Zero
                                }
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

                        when {
                            isLandscapeSplit -> {
                                val leftCount = if (heroCardKey in visibleCards) {
                                    (visibleCards.size / 3).coerceIn(1, 2)
                                } else {
                                    (visibleCards.size + 1) / 2
                                }
                                val leftCards = visibleCards.take(leftCount)
                                val rightCards = visibleCards.drop(leftCount)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(if (heroCardKey in leftCards) 1.12f else 1f),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        for (cardKey in leftCards) {
                                            renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                        }
                                    }
                                    if (rightCards.isNotEmpty()) {
                                        Column(
                                            modifier = Modifier.weight(if (heroCardKey in leftCards) 0.95f else 1f),
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            for (cardKey in rightCards) {
                                                renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                            }
                                        }
                                    }
                                }
                            }

                            isTabletPortrait -> {
                                val heroFirst = visibleCards.firstOrNull() == heroCardKey
                                val topHero = if (heroFirst) heroCardKey else null
                                val rest = if (heroFirst) visibleCards.drop(1) else visibleCards

                                if (topHero != null) {
                                    renderDraggableModule(topHero, Modifier.fillMaxWidth())
                                }
                                if (rest.isNotEmpty()) {
                                    val colA = rest.filterIndexed { idx, _ -> idx % 2 == 0 }
                                    val colB = rest.filterIndexed { idx, _ -> idx % 2 == 1 }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            for (cardKey in colA) {
                                                renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                            }
                                        }
                                        if (colB.isNotEmpty()) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                            ) {
                                                for (cardKey in colB) {
                                                    renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            else -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    for (cardKey in visibleCards) {
                                        renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = isEditingLayout && hiddenCards.isNotEmpty(),
                            enter = Motion.expandEnter(),
                            exit = Motion.collapseExit(),
                        ) {
                            HiddenCardsTray(
                                hiddenCards = hiddenCards,
                                pluginWidgetTitles = pluginWidgetTitles,
                                colors = colors,
                                hazeState = effectiveHaze,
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
                    }
                }
            }
        }

        if (holiday != null && draggingCardId == null && !vm.isDraggingExternal) {
            HolidaySnow(holiday, vm.holidaySnowEnabled, colors.isDarkTheme(), backdropHazeState != null)
        }

        // 自由拖拽浮层代理：跨列跟随手指丝滑移动
        val activeDragId = draggingCardId
        val origin = dragOriginRect
        if (activeDragId != null && origin != null) {
            val widthDp = with(density) { origin.width.toDp() }
            val offsetX = (origin.left - rootContainerOffset.x + dragDelta.x).roundToInt()
            val offsetY = (origin.top - rootContainerOffset.y + dragDelta.y).roundToInt()
            Box(
                modifier = Modifier
                    .offset { IntOffset(offsetX, offsetY) }
                    .width(widthDp)
                    .graphicsLayer {
                        scaleX = 1.03f
                        scaleY = 1.03f
                        alpha = 0.94f
                    }
                    .shadow(22.dp, RoundedCornerShape(Theme.corners.panel)),
            ) {
                renderCardBody(activeDragId)
            }
        }
    }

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
private fun EditableCardSlot(
    cardKey: HomeCardKey,
    isEditing: Boolean,
    isBeingDragged: Boolean,
    canHide: Boolean,
    colors: AppColors,
    onBoundsChanged: (Rect) -> Unit,
    onHandleBoundsChanged: (Rect) -> Unit,
    onHideBoundsChanged: (Rect) -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (isEditing && !isBeingDragged) 0.988f else 1f,
        animationSpec = Motion.springSpec(dampingRatio = 0.8f, stiffness = 420f),
        label = "EditCardScale_${cardKey.key}",
    )

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                onBoundsChanged(coords.boundsInRoot())
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box(modifier = Modifier.alpha(if (isBeingDragged) 0.18f else 1f)) {
            content()
        }

        if (isEditing) {
            val shape = RoundedCornerShape(Theme.corners.panel)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(
                        width = if (isBeingDragged) 2.dp else 1.25.dp,
                        color = colors.accent.copy(alpha = if (isBeingDragged) 0.85f else 0.55f),
                        shape = shape,
                    ),
            )

            if (!isBeingDragged) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .background(colors.panel.copy(alpha = 0.92f))
                        .border(0.75.dp, colors.accent.copy(alpha = 0.40f), CircleShape)
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                onHandleBoundsChanged(coords.boundsInRoot())
                            }
                            .padding(horizontal = 3.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragIndicator,
                            contentDescription = null,
                            tint = colors.subText,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    if (canHide) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .onGloballyPositioned { coords ->
                                    onHideBoundsChanged(coords.boundsInRoot())
                                }
                                .clip(CircleShape)
                                .clickable(onClick = onHide),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.home_edit_hide_card),
                                tint = colors.error,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HiddenCardsTray(
    hiddenCards: List<HomeCardKey>,
    pluginWidgetTitles: Map<HomeCardKey.PluginWidget, String>,
    colors: AppColors,
    hazeState: HazeState?,
    onRestoreCard: (HomeCardKey) -> Unit,
) {
    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.home_edit_hidden_tray),
                color = colors.subText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (cardKey in hiddenCards) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.14f))
                            .border(0.75.dp, colors.accent.copy(alpha = 0.35f), CircleShape)
                            .clickable { onRestoreCard(cardKey) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = when (cardKey) {
                                is HomeCardKey.Builtin -> stringResource(cardTitleRes(cardKey.id))
                                is HomeCardKey.PluginWidget -> pluginWidgetTitles[cardKey] ?: cardKey.widgetId
                            },
                            color = colors.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun StudioGlassSurface(
    colors: AppColors,
    hazeState: HazeState?,
    shape: Shape = RoundedCornerShape(Theme.corners.panel),
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    emphasized: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = colors.panel.luminance() < 0.5f
    val rimBrush = remember(isDark) { glassRimBrush(isDark) }
    val shadowColor = if (isDark) Color.Black.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.06f)
    val glassAlpha = if (isDark) 0.44f else 0.64f
    val fallbackAlpha = if (isDark) 0.74f else 0.88f

    val interactionSource = remember { MutableInteractionSource() }
    val baseModifier = modifier
        .then(if (onClick != null) Modifier.pressScale(interactionSource) else Modifier)
        .shadow(
            elevation = if (isDark) 12.dp else 8.dp,
            shape = shape,
            spotColor = shadowColor,
            ambientColor = shadowColor,
            clip = false,
        )
        .clip(shape)
        .then(
            if (hazeState != null) {
                Modifier.hazeEffect(
                    state = hazeState,
                    style = Glass.dockStyle(alpha = glassAlpha),
                )
            } else {
                Modifier.background(colors.panel.copy(alpha = fallbackAlpha))
            },
        )
        .then(
            if (emphasized) {
                Modifier
                    .background(colors.accent.copy(alpha = 0.10f))
                    .border(1.dp, colors.accent.copy(alpha = 0.45f), shape)
            } else {
                Modifier.border(0.75.dp, rimBrush, shape)
            },
        )
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                )
            } else {
                Modifier
            },
        )
        .padding(contentPadding)

    Box(modifier = baseModifier, content = content)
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
    val defaultName = stringResource(R.string.home_default_artist_name)
    val displayName = vm.authorProfile.nickname.ifBlank {
        vm.authorProfile.name
    }.ifBlank { defaultName }

    val greetingRes = when (hour) {
        in 5..11 -> R.string.home_greeting_morning
        in 12..17 -> R.string.home_greeting_afternoon
        in 18..22 -> R.string.home_greeting_evening
        else -> R.string.home_greeting_late_night
    }
    val greetingText = stringResource(greetingRes, displayName)

    val todaySeconds = stats.dailyActivities[todayKey]?.durationSeconds ?: 0L
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(Theme.corners.md))
                    .clickable(onClick = onClickAuthor)
                    .padding(vertical = 2.dp),
            ) {
                Text(
                    text = greetingText,
                    color = colors.text,
                    fontSize = if (isPhone) 26.sp else 34.sp,
                    lineHeight = if (isPhone) 32.sp else 40.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = if (isPhone) (-0.4).sp else (-0.6).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                if (holiday == null) {
                    Text(
                        text = stringResource(R.string.home_studio_subtitle),
                        color = colors.subText,
                        fontSize = if (isPhone) 12.5.sp else 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    HolidayPalette(vm, colors, holiday, HolidayAnchor.GREETING, isPhone)
                }
            }

            Spacer(Modifier.width(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isPhone && !isEditingLayout) {
                    StatusBadgeChip(
                        colors = colors,
                        hazeState = hazeState,
                        stats = stats,
                        todaySeconds = todaySeconds,
                        uiLocale = uiLocale,
                        onClick = onClickStats,
                    )
                }

                if (isEditingLayout) {
                    StudioGlassSurface(
                        colors = colors,
                        hazeState = hazeState,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 7.dp),
                        onClick = onResetLayout,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                tint = colors.subText,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.home_customize_reset),
                                color = colors.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accent)
                            .clickable(onClick = onToggleEdit)
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(R.string.home_edit_done),
                            color = colors.onAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                    val editLabel = stringResource(R.string.home_edit_layout)
                    StudioGlassSurface(
                        colors = colors,
                        hazeState = hazeState,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 7.dp),
                        onClick = onToggleEdit,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = editLabel,
                                tint = colors.subText,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = editLabel,
                                color = colors.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        if (isPhone && !isEditingLayout && (stats.currentStreakDays > 0 || todaySeconds >= 60L)) {
            Spacer(Modifier.height(10.dp))
            StatusBadgeChip(
                colors = colors,
                hazeState = hazeState,
                stats = stats,
                todaySeconds = todaySeconds,
                uiLocale = uiLocale,
                onClick = onClickStats,
            )
        }
    }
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
    val spotlightBounds = remember { object { var rect: Rect? = null } }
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

    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(if (isPhone) 12.dp else 16.dp),
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                spotlightBounds.rect = coords.boundsInRoot()
            },
    ) {
        if (heroProject == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = if (isPhone) 20.dp else 44.dp, horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_brush),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(25.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.home_hero_empty_title),
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.home_hero_empty_desc),
                    color = colors.subText,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(18.dp))
                LaunchCapsuleButton(
                    colors = colors,
                    label = stringResource(R.string.home_hero_empty_cta),
                    iconRes = R.drawable.ic_plus,
                    compact = isPhone,
                    onClick = onStartNew,
                )
            }
            return@StudioGlassSurface
        }

        val isDark = colors.panel.luminance() < 0.5f
        val previewShape = RoundedCornerShape(Theme.corners.card)
        val previewInteraction = remember { MutableInteractionSource() }
        val heroPreview = rememberHeroArtworkPreview(heroProject, heroDecodeEdge)
        val matBg = heroPreview?.edgeMatColor ?: colors.panelHi.copy(alpha = 0.45f)

        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (isPhone) 16f / 10f else 16f / 10.5f)
                    .pressScale(previewInteraction)
                    .clip(previewShape)
                    .background(matBg)
                    .clickable(
                        interactionSource = previewInteraction,
                        indication = null,
                    ) {
                        onContinueProject(heroProject, spotlightBounds.rect)
                    },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = heroPreview,
                    transitionSpec = {
                        if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(Motion.exitTween(220)) togetherWith fadeOut(Motion.exitTween(180))
                        }
                    },
                    label = "HeroArtworkPreview",
                ) { target ->
                    if (target != null) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Image(
                                bitmap = target.bitmap.asImageBitmap(),
                                contentDescription = heroProject.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (isDark && (target.edgeMatColor?.luminance() ?: 0f) > 0.72f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.06f)),
                                )
                            }
                        }
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_brush),
                            contentDescription = null,
                            tint = colors.subText.copy(alpha = 0.4f),
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }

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

            Spacer(Modifier.height(if (isPhone) 12.dp else 14.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = heroProject.name,
                        color = colors.text,
                        fontSize = if (isPhone) 17.sp else 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    val metaParts = buildList {
                        if (heroProject.width > 0 && heroProject.height > 0) {
                            add("${heroProject.width}×${heroProject.height}")
                        }
                        if (heroProject.layerCount > 0) {
                            add(pluralStringResource(R.plurals.home_hero_layers_count, heroProject.layerCount, heroProject.layerCount))
                        }
                        if (heroProject.elapsedSeconds > 0L) {
                            add(formatCompactDuration(heroProject.elapsedSeconds, uiLocale))
                        }
                    }
                    Text(
                        text = metaParts.joinToString(" · "),
                        color = colors.subText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.width(12.dp))

                LaunchCapsuleButton(
                    colors = colors,
                    label = stringResource(R.string.home_hero_continue),
                    iconRes = R.drawable.ic_brush,
                    compact = isPhone,
                    onClick = { onContinueProject(heroProject, spotlightBounds.rect) },
                )
            }

            if (recentArtworks.size > 1) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.home_hero_recent_switcher),
                        color = colors.subText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(recentArtworks, key = { it.filePath }) { item ->
                            val selected = item.filePath == heroProject.filePath
                            val thumb = rememberThumbnail(item.previewPath, item.lastModified)
                            val slotShape = RoundedCornerShape(Theme.corners.xs)
                            Box(
                                modifier = Modifier
                                    .size(if (isPhone) 32.dp else 36.dp)
                                    .clip(slotShape)
                                    .background(colors.panelHi.copy(alpha = 0.45f))
                                    .border(
                                        width = if (selected) 1.8.dp else 0.75.dp,
                                        color = if (selected) colors.accent else colors.hairline,
                                        shape = slotShape,
                                    )
                                    .clickable { onSelectProject(item) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (thumb != null) {
                                    Image(
                                        bitmap = thumb.asImageBitmap(),
                                        contentDescription = item.name,
                                        contentScale = item.thumbnailScale,
                                        alpha = if (selected) 1f else 0.65f,
                                        modifier = Modifier.fillMaxSize(item.thumbnailFraction),
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_brush),
                                        contentDescription = null,
                                        tint = colors.subText,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LaunchCapsuleButton(
    colors: AppColors,
    label: String,
    @DrawableRes iconRes: Int,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val isDark = colors.panel.luminance() < 0.5f

    Row(
        modifier = Modifier
            .pressScale(interactionSource)
            .shadow(
                elevation = 10.dp,
                shape = CircleShape,
                spotColor = colors.accent.copy(alpha = if (isDark) 0.30f else 0.24f),
                clip = false,
            )
            .clip(CircleShape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(colors.accent, colors.accentHi),
                ),
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
            .padding(
                horizontal = if (compact) 14.dp else 17.dp,
                vertical = if (compact) 9.dp else 10.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 7.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = colors.onAccent,
            modifier = Modifier.size(if (compact) 15.dp else 16.dp),
        )
        Text(
            text = label,
            color = colors.onAccent,
            fontSize = if (compact) 12.5.sp else 13.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/**
 * 每日一言卡片：实时请求免费公开 Hitokoto / 诗词 / Quotes API，点击卡片可复制，点击刷新拉取下一句。
 */
@Composable
private fun DailyQuoteCard(
    colors: AppColors,
    hazeState: HazeState?,
    quote: DailyQuote,
    preferChinese: Boolean,
    isLoading: Boolean,
    isEditing: Boolean,
    onRefresh: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val refreshDesc = stringResource(R.string.home_quote_refresh)
    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        onClick = if (!isEditing) onCopy else null,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FormatQuote,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.home_card_quote_title),
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (!isEditing) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !isLoading, onClick = onRefresh),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                strokeWidth = 1.6.dp,
                                color = colors.accent,
                                modifier = Modifier.size(13.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = refreshDesc,
                                tint = colors.subText.copy(alpha = 0.8f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            AnimatedContent(
                targetState = quote,
                transitionSpec = {
                    if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(Motion.exitTween(220)) togetherWith fadeOut(Motion.exitTween(160))
                    }
                },
                label = "DailyQuoteTransition",
            ) { current ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = current.text,
                        color = colors.text,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))
                    val dash = if (preferChinese) "——" else "—"
                    Text(
                        text = "$dash ${current.author}",
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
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
    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        onClick = if (playing) null else onClick,
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val cellDp = if (isPhone) 10.dp else 11.dp
            val gapDp = 3.5.dp
            val labelColWidth = 18.dp
            val gridAvailWidth = (maxWidth - labelColWidth - 6.dp).coerceAtLeast(120.dp)
            val weeksCount = remember(gridAvailWidth, cellDp, gapDp) {
                ((gridAvailWidth + gapDp) / (cellDp + gapDp)).toInt().coerceIn(12, 24)
            }
            val sdf = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
            val gridWeeks = remember(weeksCount, todayKey) {
                val weeks = mutableListOf<List<String>>()
                val cal = Calendar.getInstance()
                cal.time = Date()
                val dayOfWeek = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
                cal.add(Calendar.DAY_OF_YEAR, 6 - dayOfWeek)
                val totalDays = weeksCount * 7
                cal.add(Calendar.DAY_OF_YEAR, -totalDays + 1)
                for (w in 0 until weeksCount) {
                    val weekDays = mutableListOf<String>()
                    for (d in 0 until 7) {
                        weekDays.add(sdf.format(cal.time))
                        cal.add(Calendar.DAY_OF_YEAR, 1)
                    }
                    weeks.add(weekDays)
                }
                weeks
            }
            val activeDaysInWindow = remember(gridWeeks, stats.dailyActivities) {
                gridWeeks.flatten().count { date -> (stats.dailyActivities[date]?.level ?: 0) > 0 }
            }

            // Measure the original grid even on the reverse side. Rounding each gap and row at
            // fractional densities would otherwise move all following cards when opening the gift.
            if (playing && holiday != null) {
                HolidayPixelBoard(
                    vm, holiday, colors, weeksCount,
                    modifier = Modifier.matchParentSize(),
                    onClose = { playing = false },
                )
            }
            Column(
                Modifier.fillMaxWidth().layout { measurable, constraints ->
                    val front = measurable.measure(constraints)
                    layout(front.width, front.height) {
                        if (!playing) front.placeRelative(0, 0)
                    }
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.home_heatmap_title),
                            color = colors.text,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (holiday != null) {
                            HolidayPixelGift(holiday, colors) { playing = true }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.home_heatmap_view_all),
                            color = colors.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    val weekLabels = if (preferChinese) {
                        listOf("一", "", "三", "", "五", "", "日")
                    } else {
                        listOf("M", "", "W", "", "F", "", "S")
                    }
                    Column(
                        modifier = Modifier.width(labelColWidth),
                        verticalArrangement = Arrangement.spacedBy(gapDp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        for (lbl in weekLabels) {
                            Box(
                                modifier = Modifier.height(cellDp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (lbl.isNotEmpty()) {
                                    Text(
                                        text = lbl,
                                        color = colors.subText.copy(alpha = 0.65f),
                                        fontSize = 8.5.sp,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    val cellShape = Theme.cornerShape(2.5.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(gapDp)) {
                        for (week in gridWeeks) {
                            Column(verticalArrangement = Arrangement.spacedBy(gapDp)) {
                                for (dateStr in week) {
                                    val level = stats.dailyActivities[dateStr]?.level ?: 0
                                    val cellColor = when (level) {
                                        1 -> colors.accent.copy(alpha = 0.28f)
                                        2 -> colors.accent.copy(alpha = 0.52f)
                                        3 -> colors.accent.copy(alpha = 0.78f)
                                        4 -> colors.accent
                                        else -> colors.subText.copy(alpha = 0.14f)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(cellDp)
                                            .clip(cellShape)
                                            .background(cellColor),
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val formattedStrokes = String.format(uiLocale, "%,d", stats.totalStrokes)
                    Text(
                        text = "${pluralStringResource(R.plurals.home_heatmap_recent_weeks, weeksCount, weeksCount, activeDaysInWindow)} · ${stringResource(R.string.home_heatmap_total_strokes, formattedStrokes)}",
                        color = colors.subText,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )

                    Spacer(Modifier.width(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val legendShape = Theme.cornerShape(2.dp)
                        val legendAlphas = listOf(0.14f, 0.28f, 0.52f, 0.78f, 1.0f)
                        for (i in legendAlphas.indices) {
                            val c = if (i == 0) colors.subText.copy(alpha = legendAlphas[i]) else colors.accent.copy(alpha = legendAlphas[i])
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(legendShape)
                                    .background(c),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickCanvasCard(
    colors: AppColors,
    hazeState: HazeState?,
    onLaunchPreset: (QuickCanvasPreset) -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenCustomCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.home_quick_start_title),
                color = colors.text,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val context = LocalContext.current
                val presets = remember(LocalConfiguration.current) {
                    val (width, height) = getDeviceScreenResolution(context)
                    quickCanvasPresets(width, height)
                }
                for (preset in presets) {
                    QuickCanvasChip(
                        colors = colors,
                        label = stringResource(preset.labelRes),
                        onClick = { onLaunchPreset(preset) },
                        beta = preset.infinite,
                        leading = {
                            if (preset.infinite) {
                                Icon(painterResource(R.drawable.ic_infinity), null, Modifier.size(16.dp), colors.accent)
                            } else {
                                AspectRatioMiniPreview(preset.width, preset.height, preset.animation, colors)
                            }
                        },
                    )
                }

                QuickCanvasChip(
                    colors = colors,
                    label = stringResource(R.string.home_quick_templates),
                    onClick = onOpenTemplates,
                    leading = {
                        Icon(
                            imageVector = Icons.Rounded.ViewCarousel,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )

                QuickCanvasChip(
                    colors = colors,
                    label = stringResource(R.string.home_quick_custom),
                    onClick = onOpenCustomCreate,
                    leading = {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = colors.icon,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun QuickCanvasChip(
    colors: AppColors,
    label: String,
    onClick: () -> Unit,
    beta: Boolean = false,
    leading: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .pressScale(interaction)
            .clip(CircleShape)
            .background(colors.panelHi.copy(alpha = 0.45f))
            .border(0.75.dp, colors.hairline, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading()
        Text(
            text = label,
            color = colors.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        if (beta) RevoBadge(text = stringResource(R.string.beta_badge), dense = true)
    }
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
            colors = colors,
            hazeState = hazeState,
            label = stringResource(R.string.home_shortcut_collab_title),
            iconVector = Icons.Rounded.Groups,
            highlighted = collabHighlighted,
            onClick = onOpenCollab,
            modifier = Modifier.weight(1f),
        )
        ShortcutMiniTile(
            colors = colors,
            hazeState = hazeState,
            label = stringResource(R.string.home_shortcut_book3d_title),
            iconRes = R.drawable.ic_book_3d,
            enabled = artworkCount > 0,
            onClick = onOpenBook3d,
            modifier = Modifier.weight(1f),
        )
        ShortcutMiniTile(
            colors = colors,
            hazeState = hazeState,
            label = stringResource(R.string.home_shortcut_autosave_title),
            iconVector = Icons.Rounded.History,
            onClick = onOpenAutoSaveHistory,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ShortcutMiniTile(
    colors: AppColors,
    hazeState: HazeState?,
    label: String,
    @DrawableRes iconRes: Int? = null,
    iconVector: ImageVector? = null,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StudioGlassSurface(
        colors = colors,
        hazeState = hazeState,
        shape = RoundedCornerShape(Theme.corners.card),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 11.dp),
        emphasized = highlighted,
        onClick = if (enabled) onClick else null,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val iconTint = if (enabled) colors.accent else colors.subText.copy(alpha = 0.45f)
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            } else if (iconVector != null) {
                Icon(
                    imageVector = iconVector,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = label,
                color = if (enabled) colors.text else colors.subText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AspectRatioMiniPreview(
    width: Int,
    height: Int,
    isAnimation: Boolean,
    colors: AppColors,
) {
    Box(
        modifier = Modifier.size(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (isAnimation) {
            Icon(
                imageVector = Icons.Rounded.Movie,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(14.dp),
            )
        } else {
            val ratio = width.toFloat() / height.toFloat().coerceAtLeast(1f)
            Canvas(modifier = Modifier.size(13.dp)) {
                val maxSide = size.minDimension
                val rectW: Float
                val rectH: Float
                if (ratio >= 1f) {
                    rectW = maxSide
                    rectH = (maxSide / ratio).coerceAtLeast(maxSide * 0.42f)
                } else {
                    rectH = maxSide
                    rectW = (maxSide * ratio).coerceAtLeast(maxSide * 0.42f)
                }
                val left = (size.width - rectW) * 0.5f
                val top = (size.height - rectH) * 0.5f
                drawRoundRect(
                    color = colors.accent,
                    topLeft = Offset(left, top),
                    size = Size(rectW, rectH),
                    cornerRadius = CornerRadius(1.8.dp.toPx()),
                    style = Stroke(width = 1.25.dp.toPx()),
                )
            }
        }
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
