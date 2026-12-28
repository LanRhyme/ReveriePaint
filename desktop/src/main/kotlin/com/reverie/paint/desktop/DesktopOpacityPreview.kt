// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import com.reverie.paint.studio.DisplayTile
import com.reverie.paint.studio.LayerEdit
import com.reverie.paint.studio.StudioDocument
import java.awt.EventQueue
import java.util.concurrent.Executor

/** One in-flight projection and the newest replacement. Only render runs on the engine thread. */
internal class DesktopOpacityPreview(
    private val engine: Executor,
    private val render: (StudioDocument, LayerEdit.Opacity) -> List<DisplayTile>?,
) {
    private class Request(val source: StudioDocument, val change: LayerEdit.Opacity) {
        var cancelled = false
    }
    val frames = DesktopFrames()
    private var active: Request? = null
    private var queued: Request? = null
    private var visible: LayerEdit.Opacity? = null
    private var committing = false

    fun request(source: StudioDocument, change: LayerEdit.Opacity?) {
        if (change == null) {
            if (!committing) clear()
            return
        }
        committing = false
        val request = Request(source, change)
        if (active == null) start(request) else queued = request
    }

    private fun start(request: Request) {
        active = request
        engine.execute {
            val next = try {
                render(request.source, request.change)
            } catch (_: Exception) {
                null // A failed preview leaves the original drawing available until the regular edit.
            } catch (_: LinkageError) {
                null
            }
            // Even if the window closed, the last unclaimed full projection still needs releasing.
            EventQueue.invokeLater {
                if (!request.cancelled && next != null) {
                    frames.present(next)
                    visible = request.change
                } else {
                    next?.forEach { it.bitmap.asSkiaBitmap().close() }
                }
                active = null
                val replacement = queued
                queued = null
                if (replacement != null) start(replacement)
            }
        }
    }

    /** Keep the last image on screen until the committed tiles arrive, avoiding a flash of the original. */
    fun commit(change: LayerEdit.Opacity) {
        if (visible?.index == change.index) committing = true
        invalidateRequests()
    }

    private fun invalidateRequests() {
        queued = null
        // An invalidated worker still occupies the single slot until it returns.
        active?.cancelled = true
    }

    fun clear() {
        invalidateRequests()
        committing = false
        if (visible != null) frames.present(emptyList())
        visible = null
    }
}
