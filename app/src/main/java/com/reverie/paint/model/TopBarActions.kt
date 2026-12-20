/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

internal object TopBarActions {
    // The fixed buttons have their own handling for active transforms and open panels.
    val fixedIds = setOf(QuickAction.UNDO.id, QuickAction.REDO.id)

    /** Keep the existing comma-separated preference, including plugins still being scanned. */
    fun restore(saved: String?): List<String> =
        if (saved.isNullOrBlank()) emptyList() else normalize(saved.split(','))

    fun normalize(ids: List<String>): List<String> =
        ids.map { it.trim() }.filter { id ->
            id.isNotEmpty() && id !in fixedIds && ',' !in id && when {
                id.startsWith(QuickActionCatalog.PLUGIN_ID_PREFIX) ->
                    QuickActionCatalog.parsePluginQuickActionId(id) != null
                id.startsWith(PLUGIN_SHORTCUT_ID_PREFIX) -> parsePluginShortcutId(id) != null
                else -> QuickActionCatalog.isPersistedActionIdAllowed(id)
            }
        }.distinct()

    fun add(draft: MutableList<String>, id: String) {
        if (id !in fixedIds && id !in draft && QuickActionCatalog.isSupportedActionId(id)) draft.add(id)
    }

    fun move(draft: MutableList<String>, id: String, offset: Int) {
        val from = draft.indexOf(id)
        val to = from + offset
        if (from !in draft.indices || to !in draft.indices || from == to) return
        draft.add(to, draft.removeAt(from))
    }

    /** Limit only the scrollable bar. A short bar keeps its original alignment and margin. */
    fun maxLengthDp(
        config: FloatingUiConfig,
        hostLength: Float,
        toolLength: Float,
        sliderLength: Float,
    ): Float {
        val bar = config.topBarPosition
        val margin = config.marginDp.toFloat()
        var start = margin
        var end = margin
        fun reserve(side: PanelAlignment, length: Float) {
            when (side) {
                PanelAlignment.START -> start = maxOf(start, length)
                PanelAlignment.END -> end = maxOf(end, length)
                PanelAlignment.CENTER -> Unit
            }
        }

        fun avoid(other: PanelPosition, length: Float) {
            if (other.edge == bar.edge && other.alignment != bar.alignment) {
                // Adjacent slots share an edge. Identical slots already stack inward.
                if (other.alignment == PanelAlignment.CENTER) {
                    val occupied = (hostLength + length) / 2f + 8f
                    val atStart = bar.alignment == PanelAlignment.START
                    reserve(if (atStart) PanelAlignment.END else PanelAlignment.START, occupied)
                } else {
                    reserve(other.alignment, margin + length + 8f)
                }
            } else if (other.edge.isVertical != bar.edge.isVertical) {
                val nearStart = bar.edge == PanelEdge.TOP || bar.edge == PanelEdge.LEFT
                val corner = if (nearStart) PanelAlignment.START else PanelAlignment.END
                if (other.alignment != corner) return
                val atStart = other.edge == PanelEdge.LEFT || other.edge == PanelEdge.TOP
                val side = if (atStart) PanelAlignment.START else PanelAlignment.END
                // Mirror the 36 dp capsule and 8 dp gap used by the floating layout.
                val stacked = config.toolRailPosition == config.sliderRailPosition
                reserve(side, margin + 44f + (if (stacked) 48f else 0f))
            }
        }
        avoid(config.toolRailPosition, toolLength)
        avoid(config.sliderRailPosition, sliderLength)
        val occupied = if (bar.alignment == PanelAlignment.CENTER) 2f * maxOf(start, end) else start + end
        return (hostLength - occupied).coerceAtLeast(0f)
    }

    /** Frequently used actions are also available without opening the full shortcut browser. */
    fun commonIds(): List<String> = buildList {
        addAll(listOf("cut", "copy", "paste"))
        QuickAction.entries.filterNot { it.id in fixedIds }.forEach { add(it.id) }
        QuickActionCatalog.dynamicActions().forEach { add(it.id) }
    }
}
