// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.snapshotFlow
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.drop

/** Only observe the workbench. Sampling brush settings must stay off the canvas input path. */
internal class DesktopBrushAutosave(
    private val scope: CoroutineScope,
    private val capture: () -> DesktopBrushSnapshot,
    private val save: (DesktopBrushSnapshot) -> Unit,
    private val failed: () -> Unit,
) {
    private val writes = Any()
    private var observer: Job? = null
    private var pending: Job? = null
    private var initial: DesktopBrushSnapshot? = null
    private var changed = false
    private var reported = false

    fun enter() {
        if (observer != null) return
        val before = capture()
        initial = before
        changed = false
        reported = false
        observer = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var previous = before
            snapshotFlow(capture).drop(1).collect { current ->
                changed = true
                val switched = current.stampId != previous.stampId ||
                    current.active?.filename != previous.active?.filename ||
                    current.smudgePresetId != previous.smudgePresetId ||
                    current.eraser.presetId != previous.eraser.presetId
                submit(current, immediate = switched || current == before)
                previous = current
            }
        }
    }

    fun leave() {
        val before = initial ?: return
        observer?.cancel()
        observer = null
        initial = null
        // A selection and Back can occur in the same frame, before snapshotFlow emits.
        val latest = capture()
        if (latest != before || changed) submit(latest, immediate = true)
    }

    /** A drop on Home edits the catalog without ever mounting the workbench. */
    fun saveImport() = submit(capture(), immediate = true)

    private fun submit(snapshot: DesktopBrushSnapshot, immediate: Boolean) {
        pending?.cancel()
        pending = scope.launch {
            if (!immediate) delay(120)
            try {
                withContext(Dispatchers.IO) {
                    synchronized(writes) {
                        ensureActive()
                        save(snapshot)
                    }
                }
                reported = false
            } catch (_: IOException) {
                ensureActive()
                if (!reported) failed()
                reported = true
            }
        }
    }

    /** The final full preferences write must always follow any already running atomic file replacement. */
    fun saveOnClose(saveAll: () -> Unit) {
        pending?.cancel()
        pending = null
        val watching = observer != null
        observer?.cancel()
        observer = null
        initial = null
        try {
            synchronized(writes) { saveAll() }
        } catch (error: IOException) {
            if (watching) enter()
            throw error
        }
    }
}
