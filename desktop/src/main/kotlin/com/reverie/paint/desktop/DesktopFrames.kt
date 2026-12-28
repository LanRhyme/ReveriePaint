// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.reverie.paint.studio.DisplayTile
import com.reverie.paint.studio.drawDisplayTiles
import com.reverie.paint.studio.releaseSamplingPaint
import java.util.BitSet

/**
 * Skia owns the pixel storage, so a long stroke can allocate gigabytes before JVM heap GC runs.
 * Only the generation participates in Compose snapshots, never the potentially retired handles.
 * Both views record commands under this lock. Once recorded, Skia retains its own pixel references.
 */
internal class DesktopFrames {
    private val generation = mutableLongStateOf(0L)
    private var current = emptyList<DisplayTile>()
    private val retained = BitSet()

    @Synchronized
    fun draw(scope: DrawScope, quality: FilterQuality): Boolean {
        if (generation.longValue == 0L || current.isEmpty()) return false
        scope.drawDisplayTiles(current, quality)
        return true
    }

    /** Explicit snapshots can outlive the draw call. Leave their handles to Skia's JVM cleaner. */
    @Synchronized
    fun snapshot(): List<DisplayTile> {
        retained.set(0, current.size)
        return current
    }

    /** Only the engine creates tiles. An unchanged tile always stays at the same grid index. */
    @Synchronized
    fun present(next: List<DisplayTile>) {
        for (index in current.indices) {
            val previous = current[index]
            if (next.getOrNull(index) === previous) continue
            previous.releaseSamplingPaint()
            if (retained[index]) retained.clear(index) else previous.bitmap.asSkiaBitmap().close()
        }
        current = next
        generation.longValue++
    }
}
