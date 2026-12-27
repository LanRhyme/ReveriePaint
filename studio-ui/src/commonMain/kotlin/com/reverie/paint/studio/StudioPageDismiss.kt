// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*

/** Only pages with a host back shortcut install a stack. Dismiss the most recent overlay first. */
internal val LocalPageDismiss = staticCompositionLocalOf<MutableList<() -> Unit>?> { null }

@Composable
internal fun DismissBeforeLeaving(dismiss: () -> Unit) {
    val stack = LocalPageDismiss.current ?: return
    val latest by rememberUpdatedState(dismiss)
    DisposableEffect(stack) {
        val callback = { latest() }
        stack.add(callback)
        onDispose { stack.remove(callback) }
    }
}
