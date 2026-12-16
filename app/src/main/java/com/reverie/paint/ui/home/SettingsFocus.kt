/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.ui.components.ReTopRightScrollIndicator
import com.reverie.paint.ui.components.verticalFeatherEdge
import kotlinx.coroutines.delay

/** 搜索结果跳转后的定位请求: 目标行标题, 找不到时退回所属分组标题 */
internal object SettingsFocus {
    /** 每次请求自增, 作为各滚动容器定位协程的 key; 清空标题不会取消正在进行的滚动 */
    var requestId by mutableIntStateOf(0)
    var pendingTitle by mutableStateOf<String?>(null)
    var pendingSection by mutableStateOf<String?>(null)
    var highlightTitle by mutableStateOf<String?>(null)

    fun request(title: String, section: String) {
        pendingTitle = title
        pendingSection = section
        requestId++
    }
}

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
internal fun Modifier.settingsAnchor(title: String): Modifier {
    val anchors = LocalSettingsAnchors.current
    return this.onGloballyPositioned { anchors?.register(title, it) }
}

/**
 * 设置子页滚动容器: 在 [com.reverie.paint.ui.components.ReSettingsScrollContainer] 的基础上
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
            .onGloballyPositioned { registry.attachContainer(it) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalFeatherEdge(scrollState, edgeHeight = edgeHeight)
                .verticalScroll(scrollState),
            horizontalAlignment = horizontalAlignment,
        ) {
            CompositionLocalProvider(LocalSettingsAnchors provides registry) {
                content()
            }
        }
        ReTopRightScrollIndicator(scrollState = scrollState)
    }

    LaunchedEffect(SettingsFocus.requestId) {
        // 先取值再处理: 平板横屏下旧子页与新子页会同时在场, 后者也要拿到同一个请求
        val title = SettingsFocus.pendingTitle ?: return@LaunchedEffect
        val section = SettingsFocus.pendingSection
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
            if (candidate != null && candidate > 1f && stable >= 3) break
        }
        val offset = candidate
        if (offset == null) {
            SettingsFocus.pendingTitle = null
            SettingsFocus.pendingSection = null
            return@LaunchedEffect
        }
        // 滚动期间不能清空请求: 那会改变 key 并取消正在进行的 animateScrollTo
        scrollState.animateScrollTo((offset - topInset).toInt().coerceAtLeast(0))
        // 行被折叠时命中的其实是分组标题, 高亮跟着实际滚到的目标走
        SettingsFocus.highlightTitle = if (registry.offsetOf(title) != null) title else section
        delay(1800)
        SettingsFocus.highlightTitle = null
        SettingsFocus.pendingTitle = null
        SettingsFocus.pendingSection = null
    }
}
