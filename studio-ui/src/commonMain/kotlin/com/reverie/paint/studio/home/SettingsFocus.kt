/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio.home

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSettingsScrollContainer
import top.reverienook.revo.ui.RevoTheme

/** 搜索结果跳转后的定位请求: 目标行标题, 找不到时退回所属分组标题 */
class SettingsSelection {
    // 即使两次选中同一搜索结果，也要重新定位
    class Request(val page: SettingsSubPage, val title: String, val section: String)

    var pending by mutableStateOf<Request?>(null)
        private set
    var highlightTitle by mutableStateOf<String?>(null)
        private set

    fun request(page: SettingsSubPage, title: String, section: String) {
        highlightTitle = null
        pending = Request(page, title, section)
    }

    fun highlight(request: Request, title: String) {
        if (pending === request) highlightTitle = title
    }

    fun finish(request: Request) {
        if (pending !== request) return
        highlightTitle = null
        pending = null
    }
}

internal val LocalSettingsRequest = compositionLocalOf<SettingsSelection.Request?> { null }
internal val LocalSettingsSelection = compositionLocalOf<SettingsSelection?> { null }

/** 每个滚动容器一份: 记住各设置行的坐标对象, 解析时再实时换算成滚动内容里的纵向偏移 */
internal class SettingsAnchorRegistry(private val scrollState: ScrollState) {
    private val rows = mutableMapOf<String, LayoutCoordinates>()
    private var container: LayoutCoordinates? = null

    fun attachContainer(coordinates: LayoutCoordinates) {
        container = coordinates
    }

    fun register(title: String, coordinates: LayoutCoordinates) {
        rows[title] = coordinates
    }

    fun containerTop(): Float? =
        container?.let { runCatching { it.positionInRoot().y }.getOrNull() }

    fun offsetOf(title: String?): Float? {
        val row = title?.let { rows[it] } ?: return null
        val top = containerTop() ?: return null
        return runCatching { row.positionInRoot().y - top + scrollState.value }.getOrNull()
    }
}

internal val LocalSettingsAnchors = compositionLocalOf<SettingsAnchorRegistry?> { null }
internal val LocalSettingsContentMaxWidth = compositionLocalOf { 640.dp }

/** 把设置行登记到当前滚动容器的锚点表里, 供搜索跳转后定位 */
@Composable
fun Modifier.settingsAnchor(title: String): Modifier {
    val anchors = LocalSettingsAnchors.current
    return this.onGloballyPositioned { anchors?.register(title, it) }
}

/**
 * 设置子页滚动容器: 在 [top.reverienook.revo.ui.RevoSettingsScrollContainer] 的基础上
 * 记录每行的位置, 并在搜索跳转后自动滚到目标行。
 */
@Composable
internal fun SettingsScrollContainer(
    backgroundColor: Color = Color.Transparent,
    edgeHeight: Dp = 24.dp,
    horizontalAlignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val registry = remember(scrollState) { SettingsAnchorRegistry(scrollState) }
    val topInset = with(LocalDensity.current) { 120.dp.toPx() }

    RevoSettingsScrollContainer(
        modifier = Modifier.onGloballyPositioned { registry.attachContainer(it) },
        scrollState = scrollState,
        backgroundColor = backgroundColor,
        edgeHeight = edgeHeight,
        horizontalAlignment = horizontalAlignment,
    ) {
        CompositionLocalProvider(LocalSettingsAnchors provides registry) {
            content()
        }
    }

    val motion = RevoTheme.motion
    val focus = LocalSettingsSelection.current ?: return
    val request = LocalSettingsRequest.current ?: return
    LaunchedEffect(request) {
        val title = request.title
        val section = request.section
        try {
            // 页面入场时容器与行会先报 0 再随展开动画移动, 必须等布局稳定后再取偏移
            var candidate: Float? = null
            var stable = 0
            var lastTop = Float.MIN_VALUE
            var attempts = 0
            while (attempts < 45) {
                withFrameNanos { }
                attempts++
                val top = registry.containerTop() ?: continue
                stable = if (top == lastTop) stable + 1 else 0
                lastTop = top
                registry.offsetOf(title)?.let { candidate = it }
                if (candidate == null) registry.offsetOf(section)?.let { candidate = it }
                if (candidate != null && stable >= 3) break
            }
            val offset = candidate ?: return@LaunchedEffect
            val target = (offset - topInset).toInt().coerceAtLeast(0)
            if (motion == RevoMotion.Off) {
                scrollState.scrollTo(target)
            } else {
                scrollState.animateScrollTo(target)
            }
            // 行被折叠时命中的其实是分组标题, 高亮跟着实际滚到的目标走
            focus.highlight(request, if (registry.offsetOf(title) != null) title else section)
            delay(1800)
        } finally {
            // 快速返回也要回收高亮，旧页面退出时不能误清下一次请求
            focus.finish(request)
        }
    }
}
