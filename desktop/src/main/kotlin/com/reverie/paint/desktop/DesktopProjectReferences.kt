// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import com.reverie.paint.model.ReferenceViewState
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.*
import com.reverie.paint.studio.home.ReferenceCachePreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor

/** Capture on the UI thread. Serialize cache IO with project transitions, including reopening the same path. */
internal class DesktopProjectReferences(
    private val state: StudioState,
    private val store: DesktopReferenceStore?,
    private val worker: Executor,
    private val publish: (() -> Unit) -> Unit,
    private val report: (IOException) -> Unit,
) {
    // Worker-only. Avoid re-encoding the image for unrelated document saves and settings visits.
    private var lastFile: File? = null
    private var lastData: DesktopReference? = null

    fun capture(): DesktopReference {
        val view = state.referenceViewState()
        val image = state.reference.image
        return DesktopReference(
            view.copy(open = !state.studio && view.open),
            state.reference.fileName.takeIf { image != null }.orEmpty(), image,
        )
    }

    fun restore(data: DesktopReference?) {
        if (data == null) return
        state.reference.install(data.name, data.image)
        state.restoreReferenceView(data.view)
        if (data.view.open && !state.studio) state.showPanel(DockItem.REFERENCE)
    }

    fun flush(file: File?) {
        if (file == null || store == null) return
        val data = capture()
        worker.execute { write(file, data) }
    }

    suspend fun watch(source: () -> File?) {
        if (store == null) return
        snapshotFlow {
            if (state.busy) null else source()?.let { Triple(it, state.reference, capture()) }
        }.collectLatest { snapshot ->
            if (snapshot == null) return@collectLatest
            val (file, owner, _) = snapshot
            delay(700)
            if (!state.busy && source() == file && state.reference === owner) flush(file)
        }
    }

    fun detach() {
        lastFile = null
        lastData = null
    }

    fun read(file: File?): DesktopReference? {
        detach()
        if (file == null || store == null) return null
        val data = attempt { store.read(file) }
        lastFile = file
        // A bad record must not be silently replaced just because the canvas was opened and closed.
        lastData = data ?: DesktopReference(ReferenceViewState(), "", null)
        return data
    }

    fun write(file: File, data: DesktopReference) {
        if (store == null || (file == lastFile && data == lastData)) return
        attempt {
            store.write(file, data)
            lastFile = file
            lastData = data
        }
    }

    fun move(from: File, to: File) {
        worker.execute {
            detach()
            attempt { store?.move(from, to) }
        }
    }

    fun measure(done: (Long?) -> Unit) {
        worker.execute {
            val bytes = attempt { store?.cacheBytes() }
            publish { done(bytes) }
        }
    }

    fun clear(done: (Boolean) -> Unit) {
        if (state.busy || store == null) return done(false)
        state.busy = true
        worker.execute {
            val success = attempt { store.clear() } != null
            if (success) detach()
            publish {
                if (success) {
                    if (!state.studio) state.showPanel(DockItem.REFERENCE, false)
                    state.resetReferenceWindow()
                }
                state.busy = false
                done(success)
            }
        }
    }

    private fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (failure: IOException) {
        publish { report(failure) }
        null
    }
}

@Composable
internal fun DesktopReferenceCache(session: DesktopSession) {
    val state = session.state
    var bytes by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(session) {
        session.references.flush(session.source)
        session.references.measure { bytes = it }
    }
    ReferenceCachePreferences(
        size = when (val size = bytes) {
            null -> "—"
            0L -> "0 B"
            else -> "${(size + 1023) / 1024} KiB"
        },
        enabled = !state.busy && !state.reference.loading && (bytes != 0L || state.reference.image != null),
        clearing = clearing,
        clear = {
            clearing = true
            session.references.clear { success ->
                if (success) bytes = 0L
                clearing = false
            }
        },
    )
}
