// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.document.MAX_LAYER_TEXT_ITEMS
import com.reverie.paint.document.MAX_TEXT_ITEM_LENGTH
import com.reverie.paint.model.TextLayerHitPolicy
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.TypographySnapGuide
import com.reverie.paint.studio.resources.*

data class StudioTextPlan(
    val layerId: Long,
    val items: List<TypographyConfig>,
    val opacity: Float,
)

/** A draft belongs to a stable layer/item pair. Until acceptance the document contains its last saved pixels. */
@Stable
class StudioTypography internal constructor(private val state: StudioState) {
    var config by mutableStateOf(TypographyConfig())
        private set
    var active by mutableStateOf(false)
        private set
    internal val pickerCount = mutableIntStateOf(0)
    val pickerOpen get() = pickerCount.intValue > 0
    var focusTrigger by mutableIntStateOf(0)
        private set
    var guides by mutableStateOf(emptyList<TypographySnapGuide>())
        private set
    var preview: () -> ImageBitmap? by mutableStateOf({ null })
    var measure: (TypographyConfig) -> IntSize = { IntSize.Zero }
    var onPreview: (StudioTextPlan) -> Unit = {}
    var onSelect: (Int) -> Unit = {}
    var onCommit: (StudioTextPlan, () -> Unit) -> Unit = { _, done -> done() }
    var onCancel: () -> Unit = {}
    var placeholderSize = IntSize.Zero
    private var target: StudioLayer? = null
    private var previous: StudioTool? = null
    private var nextPoint: Offset? = null
    private var drag: StudioTextDrag? = null
    private var start = config
    private var lastTap: Pair<Long, Offset>? = null
    private var lastTime = 0L
    private var slop = 0f
    private var tappedBody = false
    private var downPoint = Offset.Zero
    val dragging get() = nextPoint != null || drag != null
    val locked get() = state.document.current?.node?.run { hasText && !maskSelected } == true

    internal fun syncLayer() {
        if (locked) {
            if (previous == null) previous = state.tool
            state.tool = StudioTool.Text
        } else {
            val restore = previous
            previous = null
            if (restore != null && state.tool == StudioTool.Text) state.restoreTool(restore)
        }
    }

    internal fun allow(tool: StudioTool): Boolean {
        if (!locked || tool == StudioTool.Text) return true
        state.actions.show(Res.string.canvas_toast_text_tool_locked, Res.drawable.ic_text)
        return false
    }

    fun box(density: Float, scale: Float): StudioTextBox? {
        if (!active) return null
        val size = if (config.text.isEmpty() && placeholderSize != IntSize.Zero) placeholderSize else measure(config)
        return StudioTextBox(config, size, density, scale)
    }

    private fun plan(): StudioTextPlan {
        val original = target?.node?.textItems.orEmpty()
        val items = original.toMutableList()
        val index = items.indexOfFirst { it.id == config.id }
        if (config.text.isBlank()) {
            if (index >= 0) items.removeAt(index)
        } else if (index >= 0) {
            items[index] = config
        } else items.add(config)
        return StudioTextPlan(target?.id ?: 0L, items, state.brushOpacity)
    }

    fun fontFeedback(success: Boolean) {
        state.actions.show(
            if (success) Res.string.typography_font_import_success else Res.string.typography_font_import_failed,
            Res.drawable.ic_text,
        )
    }

    fun change(value: TypographyConfig) {
        if (!active || state.busy || value.id != config.id || value.text.length > MAX_TEXT_ITEM_LENGTH) return
        if (!value.snapEnabled) guides = emptyList()
        config = value
        if (target?.node?.textItems?.contains(value) == true) onCancel() else onPreview(plan())
    }

    private fun begin(layer: StudioLayer?, value: TypographyConfig, fresh: Boolean) {
        target = layer
        config = value
        active = true
        focusTrigger = if (fresh) 1 else 0
        lastTap = null
        guides = emptyList()
        if (!fresh) {
            value.textColor.removePrefix("#").takeLast(6).toIntOrNull(16)?.let {
                state.selectColor(Color(it or 0xff000000.toInt()))
            }
        }
        if (layer != null && state.document.current?.id != layer.id) {
            onSelect(state.document.layers.indexOfFirst { it.id == layer.id })
        }
        // Preserve the stored projection until a real edit, including unavailable project fonts.
    }

    fun finish(commit: Boolean, then: () -> Unit = {}) {
        if (!active) return then()
        if (state.busy) return
        drag = null
        nextPoint = null
        guides = emptyList()
        val save = commit && config.text.isNotBlank() && target?.node?.textItems?.contains(config) != true
        fun clear() {
            active = false
            target = null
            focusTrigger = 0
            onCancel()
            then()
        }
        if (save) {
            onCommit(plan()) {
                state.actions.show(Res.string.toast_text_created, Res.drawable.ic_check)
                clear()
            }
        } else clear()
    }

    private fun editable(doc: StudioDocument, index: Int) =
        doc.canEdit(index) && !doc.layers[index].alphaLocked && !doc.layers[index].node.maskSelected

    private fun hit(point: Offset, density: Float, scale: Float): Pair<StudioLayer, TypographyConfig>? {
        val doc = state.document
        val candidates = TextLayerHitPolicy.candidateLayerIndicesForHitTest(
            doc.layers.size, doc.active, locked, { doc.layers[it].node.hasText },
            { !editable(doc, it) }, { !doc.canEdit(it) },
        )
        for (index in candidates) {
            val layer = doc.layers[index]
            for (item in layer.node.textItems.asReversed()) {
                if (active && item.id == config.id) continue
                if (StudioTextBox(item, measure(item), density, scale).hitText(point)) return layer to item
            }
        }
        return null
    }

    fun down(point: Offset, density: Float, time: Long) {
        val doc = state.document
        val scale = state.viewport.scale
        lastTime = time
        downPoint = point
        slop = textTapSlop(density, scale)
        val frame = box(density, scale)
        val handle = frame?.hitHandle(point)
        if (frame != null && handle != null) {
            start = config
            tappedBody = handle == StudioTextHandle.Move
            drag = StudioTextDrag(frame, handle, point, IntSize(doc.width, doc.height))
            return
        }
        val hit = hit(point, density, scale)
        if (active) {
            val layerId = hit?.first?.id
            val itemId = hit?.second?.id
            finish(true) {
                // Finishing a sibling replaces this same layer. Never retain its old item list.
                val current = state.document
                val index = current.layers.indexOfFirst { it.id == layerId }
                if (index < 0 || !editable(current, index)) return@finish
                val layer = current.layers[index]
                val value = layer.node.textItems.firstOrNull { it.id == itemId } ?: return@finish
                begin(layer, value, false)
            }
            return
        }
        if (hit != null) {
            begin(hit.first, hit.second, false)
            start = config
            tappedBody = true
            drag = StudioTextDrag(
                StudioTextBox(config, measure(config), density, scale), StudioTextHandle.Move,
                point, IntSize(doc.width, doc.height),
            )
        } else if (point.x >= 0 && point.y >= 0 && point.x < doc.width && point.y < doc.height) {
            if (locked && (!editable(doc, doc.active) ||
                    doc.current!!.node.textItems.size >= MAX_LAYER_TEXT_ITEMS)
            ) {
                state.actions.show(Res.string.layer_not_editable, Res.drawable.ic_text)
                return
            }
            nextPoint = point
        }
    }

    fun move(point: Offset) {
        if (nextPoint != null && (point - downPoint).getDistance() > slop) nextPoint = null
        drag?.move(point)?.let {
            guides = it.guides
            change(it.config)
        }
    }

    private fun newAt(tap: Offset, layer: StudioLayer?) {
        val old = config
        val fresh = TypographyConfig(
            fontSize = old.fontSize, fontFamilyName = old.fontFamilyName, fontPath = old.fontPath,
            textColor = state.color.paletteHex(), alignment = old.alignment, isVertical = old.isVertical,
            verticalRtl = old.verticalRtl, posX = tap.x, posY = tap.y, boxWidth = old.boxWidth,
            snapEnabled = old.snapEnabled,
        )
        begin(layer, fresh, true)
    }

    /** Resolve again by stable identity after an outstanding commit, which can insert or reorder a layer. */
    private fun withLayer(index: Int, discard: Boolean = false, action: (StudioLayer) -> Unit) {
        if (state.busy || dragging) return
        val layerId = state.document.layers.getOrNull(index)?.id ?: return
        finish(!discard) {
            val doc = state.document
            val next = doc.layers.indexOfFirst { it.id == layerId }
            if (next >= 0 && doc.layers[next].node.hasText && editable(doc, next)) {
                action(doc.layers[next])
            }
        }
    }

    fun addItem(index: Int) = withLayer(index) { layer ->
        if (layer.node.textItems.size >= MAX_LAYER_TEXT_ITEMS) {
            state.actions.show(Res.string.layer_not_editable, Res.drawable.ic_text)
        } else {
            state.tool = StudioTool.Text
            newAt(Offset(state.document.width * .5f, state.document.height * .5f), layer)
        }
    }

    fun editItem(index: Int, id: String) = withLayer(index) { layer ->
        val value = layer.node.textItems.firstOrNull { it.id == id } ?: return@withLayer
        state.tool = StudioTool.Text
        begin(layer, value, false)
        focusTrigger++
    }

    fun removeItem(index: Int, id: String) = withLayer(index, discard = active && config.id == id) { layer ->
        val remaining = layer.node.textItems.filterNot { it.id == id }
        if (remaining.size < layer.node.textItems.size) {
            onCommit(StudioTextPlan(layer.id, remaining, state.brushOpacity)) {}
        }
    }

    fun up(cancel: Boolean) {
        val tap = nextPoint
        val gesture = drag
        nextPoint = null
        drag = null
        guides = emptyList()
        if (cancel) {
            if (gesture?.dragged == true) change(start)
            return
        }
        if (tap != null) {
            newAt(tap, state.document.current?.takeIf { locked })
        } else if (gesture != null && !gesture.dragged && tappedBody) {
            val prior = lastTap
            if (prior != null && lastTime - prior.first in 0L..349L &&
                (prior.second - downPoint).getDistance() < slop * 3
            ) {
                focusTrigger++
                lastTap = null
            } else lastTap = lastTime to downPoint
        } else lastTap = null
    }
}
