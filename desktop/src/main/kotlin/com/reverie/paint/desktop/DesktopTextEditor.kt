// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.unit.IntSize
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.StudioTextPlan
import java.awt.Font
import java.util.concurrent.Executor

/** Text pixels are rendered on the engine queue. Preview requests never write to the live stack. */
internal class DesktopTextEditor(
    private val state: StudioState,
    private val engine: Executor,
    private val publish: (() -> Unit) -> Unit,
    private val failed: (Throwable) -> Unit,
    private val fonts: DesktopFontStore?,
) : AutoCloseable {
    private val draft = state.typography
    private var preview: DesktopEditPreview<StudioTextPlan>? = null
    private val cache = object : LinkedHashMap<TypographyConfig, IntSize>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TypographyConfig, IntSize>?) = size > 64
    }
    private val available = java.util.concurrent.ConcurrentHashMap<String, Font>()
    var label = "Text: %s"
    var revision = 0L

    init {
        draft.onPreview = ::request
        draft.onCancel = ::close
        draft.measure = { item ->
            cache.getOrPut(item) {
                try {
                    DesktopTypography.measure(item, available::get)
                } catch (_: IllegalArgumentException) {
                    IntSize.Zero
                }
            }
        }
    }

    fun refreshFonts() {
        cache.clear()
        if (draft.active) draft.change(draft.config)
    }

    private fun pixels(plan: StudioTextPlan, width: Int, height: Int): IntArray =
        DesktopTypography.render(plan.items, width, height, plan.opacity.toDouble()) { id ->
            val font = fonts?.resolve(id)
            if (font != null) available[id] = font else available.remove(id)
            font
        }

    private fun request(plan: StudioTextPlan) {
        val doc = state.document
        val rev = revision
        val current = preview ?: DesktopEditPreview<StudioTextPlan>(
            doc, engine, publish, failed, maxSide = Core.MAX_CANVAS_PREVIEW_SIDE,
            onFrame = { cache.clear() },
        ) { width, height, value ->
            Core.renderTextPreview(width, height, rev, value.layerId, pixels(value, doc.width, doc.height))
        }.also { editor ->
            preview = editor
            draft.preview = { editor.image }
        }
        current.request(plan)
    }

    fun commit(plan: StudioTextPlan, expected: Long): Boolean {
        val info = Core.info()
        if (expected != info.revision) return false
        val name = if (plan.layerId == 0L) {
            val text = plan.items.single().text.replace('\n', ' ').trim().take(8).dropLastWhile { it.isHighSurrogate() }
            label.replace("%s", text)
        } else info.layers.firstOrNull { it.id == plan.layerId }?.name ?: return false
        val pixels = if (plan.items.isEmpty()) IntArray(0) else pixels(plan, info.width, info.height)
        return Core.commitTextLayer(expected, plan.layerId, name, pixels, plan.items)
    }

    override fun close() {
        draft.preview = { null }
        preview?.close()
        preview = null
        cache.clear()
    }
}
