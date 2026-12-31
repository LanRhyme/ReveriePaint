// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.fail
import com.reverie.paint.desktop.files.valid
import com.reverie.paint.studio.StudioBrushPackChoice

/** Lightweight records only. The picker may remain open for the lifetime of the window. */
internal sealed interface DesktopStampCatalog {
    val capacity: Int
    val choices: List<StudioBrushPackChoice>
    val needsPicker: Boolean get() = choices.size > capacity

    /** Indices are global, in original file and preset order. A null selection means the whole batch. */
    fun prepare(selected: Set<Int>? = null): PreparedStamps

    fun checkSelection(selected: Set<Int>?) {
        if ((selected?.size ?: choices.size) !in 1..capacity) fail(FileError.LIMIT)
        if (selected != null) valid(selected.all { it in choices.indices })
    }
}
