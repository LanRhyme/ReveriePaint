// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Only the current transform session. Hosts capture immutable snapshots before each gesture. */
class TransformGestureHistory<T : Any> {
    private val entries = ArrayDeque<T>()
    val canUndo: Boolean get() = entries.isNotEmpty()

    fun push(snapshot: T) {
        if (entries.size >= 50) entries.removeFirst()
        entries.addLast(snapshot)
    }

    fun pop(): T? = entries.removeLastOrNull()

    fun clear() = entries.clear()
}
