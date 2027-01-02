// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.plugin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 只保存当前控件的显示值，插件始终决定实际选项。 */
internal class PluginChoice<T : Any>(initial: T) {
    var value by mutableStateOf(initial)
        private set

    fun request(next: T, enabled: Boolean, dispatch: (T) -> Unit) {
        if (!enabled) return
        value = next
        dispatch(next)
    }

    fun settle(confirmed: T, busy: Boolean) {
        if (!busy) value = confirmed
    }
}
