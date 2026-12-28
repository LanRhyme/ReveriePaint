// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Personal gradient-map swatches are independent of presets for the canvas gradient tool. */
data class GradientMapSwatch(
    val id: String,
    val name: String,
    val stops: List<GradientColorStop>,
)
