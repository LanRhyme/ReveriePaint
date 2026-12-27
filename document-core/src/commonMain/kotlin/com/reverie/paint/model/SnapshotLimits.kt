// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Shared by the auto-save settings, history menu and platform retention policies. */
object SnapshotLimits {
    const val DEFAULT = 8
    const val MIN = 3
    const val MAX = 30
    val choices = listOf(MIN, 5, DEFAULT, 12, 16, 24)
}
