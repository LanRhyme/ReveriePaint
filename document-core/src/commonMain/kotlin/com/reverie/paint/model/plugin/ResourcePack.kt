// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.plugin

import com.reverie.paint.model.GradientColorStop

data class PluginPalette(val name: String, val colors: List<String>)

typealias PluginGradientStop = GradientColorStop

data class PluginGradient(val name: String, val stops: List<PluginGradientStop>)

/** A resource pack cannot call host APIs. Only an explicit import copies its colors into the user library. */
data class ResourcePack(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val auth: PluginAuthSnapshot,
    val palettes: List<PluginPalette>,
    val gradients: List<PluginGradient>,
) {
    val needsPermission get() = PluginPermission.PALETTE_WRITE !in auth.granted || auth.granted != auth.declared
    val enabled get() = auth.enabled && !needsPermission
}
