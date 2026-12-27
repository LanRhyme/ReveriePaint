/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.model.Project
import com.reverie.paint.studio.home.*
import com.reverie.paint.ui.components.surfaceRim
import com.reverie.paint.ui.theme.AppColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// In-Memory LRU Cache for high-performance thumbnail rendering without disk jank
internal object ThumbnailCache {
    /**
     * 缩略图解码长边上限: 网格单元约 160dp, 4x 屏约 640px, 取 768px 覆盖到平板的大单元格;
     * 不解码原尺寸可省下数倍位图内存, 滑动时少一次 GC 抖动。
     */
    private const val MAX_DECODE_EDGE = 768

    private val maxMemory = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSize = (maxMemory / 8).coerceAtLeast(1024 * 16)
    private val lruCache =
        object : android.util.LruCache<String, Bitmap>(cacheSize) {
            override fun sizeOf(
                key: String,
                bitmap: Bitmap,
            ): Int = bitmap.byteCount / 1024
        }

    fun peek(key: String): Bitmap? {
        val cached = lruCache.get(key)
        return if (cached != null && !cached.isRecycled) cached else null
    }

    private fun sampleSizeFor(path: String): Int {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 1
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longEdge / (sample * 2) >= MAX_DECODE_EDGE) {
            sample *= 2
        }
        return sample
    }

    fun get(
        path: String,
        lastModified: Long,
    ): Bitmap? {
        if (path.isEmpty()) return null
        val key = "$path:$lastModified"
        val cached = peek(key)
        if (cached != null) return cached
        val file = File(path)
        if (file.exists()) {
            return try {
                val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(path) }
                val bmp = BitmapFactory.decodeFile(path, options)
                if (bmp != null) {
                    lruCache.put(key, bmp)
                }
                bmp
            } catch (_: Exception) {
                null
            }
        }
        return null
    }
}

@Composable
internal fun rememberThumbnail(path: String?, lastModified: Long): Bitmap? {
    if (path.isNullOrEmpty()) return null
    val key = "$path:$lastModified"
    val immediate = remember(key) { ThumbnailCache.peek(key) }
    if (immediate != null) return immediate

    var bmp by remember(key) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(key) {
        val loaded = withContext(Dispatchers.IO) {
            ThumbnailCache.get(path, lastModified)
        }
        bmp = loaded
    }
    return bmp
}

internal val Project?.thumbnailScale: ContentScale
    get() = if (this?.fitsPreview == true) ContentScale.Fit else ContentScale.Crop

// Leave the ink inside the card’s rounded corners, including a pair of marks on opposite edges.
internal val Project?.thumbnailFraction: Float
    get() = if (this?.fitsPreview == true) 0.9f else 1f

/**
 * 单张画作卡片缩略图容器 (1:1 外框 + 内置自适应画面比例与工作室画框镶边)
 */
@Composable
internal fun ArtworkThumbnailBox(
    project: Project,
    cardRingWidth: Dp,
    selectTint: Color,
    isSelected: Boolean = false,
    isSelectMode: Boolean = false,
    isFolderCover: Boolean = false,
    isMergePending: Boolean = false,
    isMergeTarget: Boolean = false,
    colors: AppColors,
    dense: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val thumb = rememberThumbnail(project.previewPath, project.lastModified)
    GalleryArtworkFrame(
        thumb = thumb?.asImageBitmap(),
        aspect = project.previewAspect(thumb?.width, thumb?.height),
        cardRingWidth = cardRingWidth,
        selectTint = selectTint,
        isSelected = isSelected,
        isSelectMode = isSelectMode,
        isMergePending = isMergePending,
        isMergeTarget = isMergeTarget,
        colors = colors.homePalette(),
        modifier = modifier,
        thumbnailScale = project.thumbnailScale,
        thumbnailFraction = project.thumbnailFraction,
        rim = { shape, brush -> Modifier.surfaceRim(shape, brush) },
    ) {
        val obsidianBadgeBg = Color(0xFF141418).copy(alpha = 0.68f)
        val obsidianBadgeBorder = Color.White.copy(alpha = 0.16f)
        if (project.isAutoSaved || project.isAnimation || project.isInfiniteCanvas) {
            BoxWithConstraints(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(6.dp)) {
                val hasType = project.isAnimation || project.isInfiniteCanvas
                val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val compactSave = dense || maxWidth < (if (hasType) 176.dp else 80.dp) * fontScale
                if (project.isAutoSaved) {
                    GalleryMicroBadge(
                        text = stringResource(R.string.gallery_badge_autosave),
                        iconRes = R.drawable.ic_save,
                        containerColor = obsidianBadgeBg,
                        contentColor = Color.White,
                        borderColor = obsidianBadgeBorder,
                        dense = compactSave,
                        modifier = Modifier.align(Alignment.TopStart),
                    )
                }
                if (hasType) {
                    val infinite = project.isInfiniteCanvas
                    val available = if (project.isAutoSaved) maxWidth - 26.dp else maxWidth
                    GalleryMicroBadge(
                        text = stringResource(
                            if (infinite) R.string.infinite_canvas_name else R.string.gallery_badge_anim,
                        ),
                        iconRes = if (infinite) R.drawable.ic_infinity else R.drawable.ic_clock,
                        containerColor = obsidianBadgeBg,
                        contentColor = Color.White,
                        borderColor = obsidianBadgeBorder,
                        dense = dense || available < (if (infinite) 96.dp else 56.dp) * fontScale,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
        }

        // 底部左侧角标组合: 茶绘工程标识 / 画集封面角标
        if (project.isCollab || isFolderCover) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (project.isCollab) {
                    GalleryMicroBadge(
                        text = stringResource(R.string.gallery_badge_collab),
                        iconRes = R.drawable.ic_cloud,
                        containerColor = colors.accent.copy(alpha = 0.94f),
                        contentColor = colors.onAccent,
                        borderColor = Color.White.copy(alpha = 0.18f),
                        dense = dense,
                    )
                }
                if (isFolderCover) {
                    GalleryMicroBadge(
                        text = stringResource(R.string.gallery_cover_badge),
                        iconRes = R.drawable.ic_image,
                        containerColor = obsidianBadgeBg,
                        contentColor = Color.White,
                        borderColor = obsidianBadgeBorder,
                        dense = dense,
                    )
                }
            }
        }
    }
}

/**
 * 画集扇形堆叠卡片缩略图容器 (3 层散落层叠 + 展开动画 + 主题自适应纸板质感)
 */
@Composable
internal fun FolderThumbnailBox(
    project: Project,
    fanPress: Float,
    borderStrokeWidth: Dp,
    isFolderHovered: Boolean,
    isSelected: Boolean = false,
    isSelectMode: Boolean = false,
    colors: AppColors,
    modifier: Modifier = Modifier,
) {
    val item0 = project.items.getOrNull(0)
    val item1 = project.items.getOrNull(1)
    val item2 = project.items.getOrNull(2)

    val thumb0 = rememberThumbnail(item0?.previewPath, item0?.lastModified ?: 0L)
    val thumb1 = rememberThumbnail(item1?.previewPath, item1?.lastModified ?: 0L)
    val thumb2 = rememberThumbnail(item2?.previewPath, item2?.lastModified ?: 0L)

    GalleryFolderFrame(
        FolderPreview(thumb0?.asImageBitmap(), item0?.previewAspect(thumb0?.width, thumb0?.height),
            item0.thumbnailScale, item0.thumbnailFraction),
        FolderPreview(thumb1?.asImageBitmap(), item1?.previewAspect(thumb1?.width, thumb1?.height),
            item1.thumbnailScale, item1.thumbnailFraction),
        FolderPreview(thumb2?.asImageBitmap(), item2?.previewAspect(thumb2?.width, thumb2?.height),
            item2.thumbnailScale, item2.thumbnailFraction),
        fanPress, borderStrokeWidth, isFolderHovered, isSelected, isSelectMode, colors.homePalette(), modifier,
        rim = { shape, brush -> Modifier.surfaceRim(shape, brush) },
    )
}

/**
 * 画作/画集卡片下方的居中元数据栏 (与居中画框光学对齐: 名称点击重命名、尺寸与笔画/相对时间)
 */
@Composable
internal fun CardMetaSection(
    project: Project,
    isSelectMode: Boolean,
    colors: AppColors,
    onRenameClick: () -> Unit,
    onLongClick: () -> Unit = {},
    showDetails: Boolean = true,
    dense: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val justNowLabel = stringResource(R.string.gallery_time_just_now)
    val minsAgoFormat = stringResource(R.string.gallery_time_minutes_ago)
    val hoursAgoFormat = stringResource(R.string.gallery_time_hours_ago)
    val daysAgoFormat = stringResource(R.string.gallery_time_days_ago)

    val secondaryMeta = when {
        project.strokeCount > 0 -> pluralStringResource(R.plurals.gallery_stroke_count, project.strokeCount, project.strokeCount)
        project.lastModified > 0L -> remember(project.lastModified, justNowLabel) {
            formatRelativeModifiedTime(
                timestampMs = project.lastModified,
                justNow = justNowLabel,
                minsFormat = minsAgoFormat,
                hoursFormat = hoursAgoFormat,
                daysFormat = daysAgoFormat,
            )
        }
        else -> null
    }
    val count = project.items.size
    GalleryMetadata(
        title = project.name,
        colors = colors.homePalette(),
        dimensions = if (!project.isFolder && project.width > 0 && project.height > 0) {
            stringResource(R.string.gallery_dimen_px, project.width, project.height)
        } else null,
        subtitle = when {
            project.isFolder -> pluralStringResource(R.plurals.gallery_stack_artworks_count, count, count)
            project.isAutoSaved -> stringResource(R.string.gallery_status_autosave)
            else -> secondaryMeta
        },
        autoSaved = project.isAutoSaved && !project.isFolder,
        showDetails = showDetails,
        dense = dense,
        modifier = modifier,
        onTitleClick = onRenameClick,
        onLongClick = onLongClick,
    )
}

private fun formatRelativeModifiedTime(
    timestampMs: Long,
    justNow: String,
    minsFormat: String,
    hoursFormat: String,
    daysFormat: String,
): String {
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        mins < 1L -> justNow
        mins < 60L -> String.format(Locale.getDefault(), minsFormat, mins.toInt())
        hours < 24L -> String.format(Locale.getDefault(), hoursFormat, hours.toInt())
        days < 7L -> String.format(Locale.getDefault(), daysFormat, days.toInt())
        else -> SimpleDateFormat("MM/dd", Locale.getDefault()).format(Date(timestampMs))
    }
}
