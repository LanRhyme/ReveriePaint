// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

object UndoLimits {
    const val DEFAULT = 50
    val choices = listOf(30, DEFAULT, 100, 200)
    fun normalize(steps: Int?) = (steps ?: DEFAULT).coerceIn(10, 200)
}
