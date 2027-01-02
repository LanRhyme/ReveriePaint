/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import com.reverie.paint.core.tablet.GraphicsTabletManager

internal fun PaintViewModel.getOrCreateTabletManager(context: Context): GraphicsTabletManager {
    tabletManager?.let { return it }
    val created = GraphicsTabletManager(context.applicationContext, this)
    tabletManager = created
    return created
}

internal fun PaintViewModel.updateTabletAdapterEnabled(enabled: Boolean) {
    tabletAdapterEnabled = enabled
    if (isAppContextReady()) {
        prefs.edit().putBoolean("tabletAdapterEnabled", enabled).apply()
    }
    tabletManager?.syncSettings()
}

internal fun PaintViewModel.updateTabletDriverMode(mode: String) {
    tabletDriverMode = mode
    if (isAppContextReady()) {
        prefs.edit().putString("tabletDriverMode", mode).apply()
    }
    tabletManager?.syncSettings()
}

internal fun PaintViewModel.updateTabletRotationMode(mode: String) {
    tabletRotationMode = mode
    tabletManager?.resetCursor()
    if (isAppContextReady()) {
        prefs.edit().putString("tabletRotationMode", mode).apply()
    }
}

internal fun PaintViewModel.updateTabletMappingScope(scope: String) {
    tabletMappingScope = scope
    tabletManager?.resetCursor()
    if (isAppContextReady()) {
        prefs.edit().putString("tabletMappingScope", scope).apply()
    }
}

internal fun PaintViewModel.updateTabletAspectMode(mode: String) {
    tabletAspectMode = mode
    tabletManager?.resetCursor()
    if (isAppContextReady()) {
        prefs.edit().putString("tabletAspectMode", mode).apply()
    }
}

internal fun PaintViewModel.updateTabletAntiTouchBypassEnabled(enabled: Boolean) {
    tabletAntiTouchBypassEnabled = enabled
    if (isAppContextReady()) {
        prefs.edit().putBoolean("tabletAntiTouchBypassEnabled", enabled).apply()
    }
}

internal fun PaintViewModel.dismissTabletUsbBanner(deviceKey: String) {
    tabletBannerDismissedDeviceKey = deviceKey
}
