/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

enum class DragAction { PAN, ROTATE, PICK, SIZE, ZOOM, PALETTE, ERASE, OFF }

enum class DragKey(val key: String, val default: DragAction) {
    SPACE("Space", DragAction.PAN),
    R("R", DragAction.ROTATE),
    ALT("Alt", DragAction.PICK),
    SIZE("Ctrl + Alt", DragAction.SIZE),
    ZOOM("Ctrl + Space", DragAction.ZOOM),
    Q("Q", DragAction.PALETTE),
    ;

    val normalized = normalizeShortcut(key)
    fun slot(scope: String) = "$scope:$name"

    fun resolve(overrides: Map<String, DragAction>, tool: String): DragAction =
        overrides[slot(tool)] ?: overrides[slot("global")] ?: default

    companion object {
        fun forKey(key: String): DragKey? {
            val normalized = normalizeShortcut(key)
            return entries.firstOrNull { it.normalized == normalized }
        }
    }
}

/** Keep left/right keys separate even though they select the same shortcut. */
enum class DragButton(val base: DragKey? = null) {
    CTRL_LEFT, CTRL_RIGHT, META_LEFT, META_RIGHT,
    ALT_LEFT(DragKey.ALT), ALT_RIGHT(DragKey.ALT),
    SPACE(DragKey.SPACE), R(DragKey.R), Q(DragKey.Q),
}

/** Keyboard lifetime is independent of pointer lifetime. Only a new contact may use a new action. */
class ShortcutDragState {
    // The most recently pressed drag key wins. Key repeats never reorder this set.
    private val held = linkedSetOf<DragButton>()
    private val control get() = held.any { it.base == null }
    private val primary get() = held.lastOrNull { it.base != null }?.base
    private var requested = DragAction.OFF
    private var key: DragKey? = null

    val hasCapture get() = held.isNotEmpty() || key != null || action != DragAction.OFF
    var action = DragAction.OFF
        private set
    var inContact = false
        set(value) {
            field = value
            if (!value) action = requested
        }

    private fun select(next: DragKey?, resolved: DragAction) {
        key = if (resolved == DragAction.OFF) null else next
        requested = resolved
        if (!inContact) action = resolved
    }

    private fun DragKey.withControl(): DragKey? = when (this) {
        DragKey.SPACE -> DragKey.ZOOM
        DragKey.ALT -> DragKey.SIZE
        else -> null
    }

    /** A null result reserves the event for an ordinary binding. OFF still allows a longer chord. */
    fun press(
        button: DragButton,
        ctrl: Boolean = false,
        alt: Boolean = false,
        shift: Boolean = false,
        repeat: Boolean = false,
        resolve: (DragKey) -> DragAction?,
    ): Boolean {
        val base = button.base
        if (button in held) return base != null && requested != DragAction.OFF
        if (repeat || shift) return false
        // Some keyboards report Ctrl/Alt only in the other key's modifier flags.
        val candidate = when {
            base == null -> {
                held.add(button)
                primary?.withControl() ?: DragKey.SIZE.takeIf { alt }
            }
            alt && base != DragKey.ALT -> null
            ctrl || control -> base.withControl()
            else -> base
        } ?: return false
        val resolved = resolve(candidate) ?: return false
        if (resolved == DragAction.OFF) {
            if (base == candidate && base.withControl() != null) held.add(button)
            return false
        }
        if (base != null) held.add(button)
        select(candidate, resolved)
        return true
    }

    fun release(button: DragButton, alt: Boolean = false, resolve: (DragKey) -> DragAction?): Boolean {
        val wasHeld = held.remove(button)
        val relevant = when (button.base) {
            null -> key == DragKey.ZOOM || key == DragKey.SIZE
            DragKey.ALT -> key == DragKey.ALT || key == DragKey.SIZE
            else -> wasHeld
        }
        if (!relevant) return false
        val base = primary ?: DragKey.ALT.takeIf { button.base == null && alt && key == DragKey.SIZE }
        val next = if (control) base?.withControl() ?: base else base
        if (key != next) select(next, next?.let(resolve) ?: DragAction.OFF)
        return true
    }

    fun reset() {
        held.clear()
        select(null, DragAction.OFF)
        inContact = false
    }
}
