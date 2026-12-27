// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import java.util.Properties

private val buildInfo by lazy {
    val input = checkNotNull(DesktopPreferences::class.java.getResourceAsStream("/reverie-version.properties"))
    input.use { Properties().apply { load(it) } }
}

internal val desktopHostVersion: String by lazy {
    buildInfo.getProperty("version").also { require(!it.isNullOrBlank()) }
}

internal val desktopNewsEnabled: Boolean
    get() = buildInfo.getProperty("newsEnabled").toBoolean()
