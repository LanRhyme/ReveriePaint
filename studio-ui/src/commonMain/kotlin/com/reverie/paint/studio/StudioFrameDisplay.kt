// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.OnionDecayMode
import com.reverie.paint.model.forEachOnionFrame

enum class FrameMode { ALL, CURRENT, ONION }

data class OnionSettings(
    val previous: Int = 1,
    val next: Int = 1,
    val opacity: Int = 160,
    val tint: Int = 30,
    val decay: OnionDecayMode = OnionDecayMode.LINEAR,
) {
    init {
        require(previous in 0..MAX_NEIGHBORS && next in 0..MAX_NEIGHBORS)
        require(opacity in 0..255 && tint in 0..100)
    }

    companion object {
        const val MAX_NEIGHBORS = 10
    }
}

/** Display only. Hidden layers and the pinned paper are never treated as drawings. */
data class FrameDisplay(
    val mode: FrameMode = FrameMode.ALL,
    val pin: Boolean = false,
    val onion: OnionSettings = OnionSettings(),
) {
    fun destination(document: StudioDocument, command: Command): Int? {
        val frames = FrameSequence.from(document, pin).layers
        return when (command) {
            Command.FirstFrame -> frames.firstOrNull()
            Command.LastFrame -> frames.lastOrNull()
            Command.NextFrame -> frames.firstOrNull { it > document.active }
            Command.PreviousFrame -> frames.lastOrNull { it < document.active }
            else -> null
        }?.takeUnless { it == document.active }
    }

    fun projection(document: StudioDocument): FrameProjection? {
        if (mode == FrameMode.ALL) return null
        val sequence = FrameSequence.from(document, pin)
        val active = document.active
        if (active !in sequence.layers) return null
        val ghosts = buildList {
            if (mode == FrameMode.ONION && onion.opacity > 0) {
                forEachOnionFrame(
                    sequence.layers, active, onion.previous, onion.next, onion.opacity, onion.decay,
                ) { index, alpha ->
                    if (alpha > 0) add(OnionFrame(index, alpha))
                }
                // Draw faint references first so a distant frame cannot cover the closest one.
                sortBy { it.opacity }
            }
        }
        return FrameProjection(active, sequence.background, onion.tint, ghosts)
    }
}

data class FrameProjection(val active: Int, val background: Int, val tint: Int, val ghosts: List<OnionFrame>)
data class OnionFrame(val layer: Int, val opacity: Int)
