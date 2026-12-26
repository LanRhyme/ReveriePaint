// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

/** A hidden brush library can still be used without changing the locked dock tree. */
internal val Workspace.needsBrushPopup: Boolean
    get() = locked && DockItem.BRUSH !in items

/** The opening ID is a one-shot navigation request. The popup stays open until dismissed. */
internal sealed interface LayerPanelRoute {
    data object Closed : LayerPanelRoute
    data object Layers : LayerPanelRoute
    data class Detail(val pendingId: Long?) : LayerPanelRoute
    data class Filters(val indices: List<Int>, val category: String? = null) : LayerPanelRoute

    fun showsPopup(studio: Boolean): Boolean = this != Closed && (!studio || this != Layers)

    fun consumeDetail(id: Long): LayerPanelRoute =
        if (this is Detail && pendingId == id) Detail(null) else this
}

/** Capture the pointer once at activation. Subsequent stylus moves must not move the picker. */
internal data class PaletteAnchor(val xPx: Float? = null, val yPx: Float? = null) {
    fun bounds(canvas: DockRect, area: DockRect, density: Float): DockRect {
        val scale = density.takeIf { it.isFinite() && it > 0f } ?: 1f
        val cx = canvas.x + (xPx?.takeIf { it.isFinite() }?.div(scale) ?: (canvas.w / 2))
        val cy = canvas.y + (yPx?.takeIf { it.isFinite() }?.div(scale) ?: (canvas.h / 2))
        return DockRect(cx - 130f, cy - 165f, 260f, 330f).fit(DockItem.QUICK_COLOR.single(), area)
    }
}

/** Only [layout] is saved in the studio JSON. Legacy preferences and held shortcuts are independent. */
internal data class WorkspaceWindows(
    val layout: Workspace = Workspace.default(),
    private val legacyOpen: Set<DockItem> = emptySet(),
    val temporaryColor: PaletteAnchor? = null,
) {
    fun visible(item: DockItem, studio: Boolean): Boolean = if (studio) {
        (item == DockItem.QUICK_COLOR && temporaryColor != null) || layout.visible(item)
    } else item in legacyOpen

    fun restoreLegacy(item: DockItem, open: Boolean): WorkspaceWindows =
        if ((item in legacyOpen) == open) this
        else copy(legacyOpen = if (open) legacyOpen + item else legacyOpen - item)

    fun withLayout(next: Workspace): WorkspaceWindows =
        copy(layout = next, temporaryColor = temporaryColor?.takeUnless { next.visible(DockItem.QUICK_COLOR) })

    fun setOpen(item: DockItem, open: Boolean, studio: Boolean): WorkspaceWindows {
        if (!studio) return restoreLegacy(item, open)
        if (item == DockItem.QUICK_COLOR && temporaryColor != null && !open) return dismissTemporaryColor()
        return withLayout(if (open) layout.focus(item) else layout.hide(item))
    }

    fun toggleTemporaryColor(anchor: PaletteAnchor): WorkspaceWindows = when {
        temporaryColor != null -> dismissTemporaryColor()
        layout.visible(DockItem.QUICK_COLOR) -> this
        else -> copy(temporaryColor = anchor)
    }

    fun dismissTemporaryColor(): WorkspaceWindows = if (temporaryColor == null) this else copy(temporaryColor = null)
}

/** Document changes can add/remove the timeline even when manual layout editing is locked. */
internal fun Workspace.forAnimationDocument(animated: Boolean): Workspace {
    if (animated == (DockItem.TIMELINE in items)) return this
    val editable = if (locked) copy(locked = false) else this
    val next = if (animated) editable.focus(DockItem.TIMELINE) else editable.hide(DockItem.TIMELINE)
    return if (locked) next.copy(locked = true) else next
}
