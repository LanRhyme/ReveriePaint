/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.core

import android.net.Uri
import com.reverie.paint.R
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.CompStyle
import com.reverie.paint.model.LayerComp
import com.reverie.paint.model.LayerComps
import com.reverie.paint.model.Project
import com.reverie.paint.model.statesJson
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal val PaintViewModel.layerComps: LayerComps get() = documentTasks.layerComps.value

internal fun PaintViewModel.canUseLayerComps(): Boolean =
    !collab.isActive && !isCollabFullSaveRestricted() && !isBlockingLoading && !isHistoryBlockedByTransform &&
        !isQuickShapeEditing && !isStrokeSessionActive && !isFilterAdjustActive && !historySession.busy &&
        !canvasEditBusy && !isTypographyEditing && !isInteracting3D && !anim.isPlaying && layers.none { it.soloed }

// Render thread only. An incomplete snapshot must never replace a good comp.
private fun captureCompLayers(ids: Set<Long>? = null): Map<String, CompLayer> = with(ReverieCoreBridge) {
    val states = linkedMapOf<String, CompLayer>()
    for (i in 0 until layerCount()) {
        if (ids != null && layerId(i) !in ids) continue
        val uuid = layerUuid(i)
        check(uuid.isNotBlank() && uuid !in states)
        val style = CompStyle((layerOpacity(i) * 255).roundToInt().coerceIn(0, 255), layerBlendMode(i))
        states[uuid] = CompLayer(layerVisible(i), style)
    }
    states
}

internal fun PaintViewModel.rememberCompLayerIds() {
    documentTasks.compLayerIds = if (layerComps.includeNew && layerComps.items.isNotEmpty()) {
        layers.mapTo(HashSet()) { it.id }
    } else {
        emptySet()
    }
}

// Follow native structural changes (including imports, copies and groups). No work on the stroke path.
// The transient IDs only identify new nodes in this session. The stored keys are always UUIDs.
internal fun PaintViewModel.syncNewCompLayers() {
    val session = documentTasks
    if (!layerComps.includeNew || layerComps.items.isEmpty()) return
    val known = session.compLayerIds
    if (layers.size == known.size && layers.all { it.id in known }) return
    rememberCompLayerIds()
    val added = session.compLayerIds - known
    if (added.isEmpty()) return
    runCore(render = false) {
        if (documentTasks === session) {
            session.layerComps.value = session.layerComps.value.addLayers(captureCompLayers(added))
        }
    }
}

private fun PaintViewModel.markCompsModified() {
    isModified = true
    hasPendingMajorOp = true
    onPaintingActivity()
}

internal suspend fun PaintViewModel.editLayerComps(edit: (LayerComps) -> LayerComps): Boolean {
    if (!canUseLayerComps()) return false
    val session = documentTasks
    return suspendCoroutine { continuation ->
        var success = false
        runCore(render = false, after = {
            if (success && documentTasks === session) {
                rememberCompLayerIds()
                markCompsModified()
            }
            continuation.resume(success && documentTasks === session)
        }) {
            if (documentTasks !== session || ReverieCoreBridge.soloActive()) return@runCore
            session.layerComps.value = edit(session.layerComps.value)
            success = true
        }
    }
}

internal suspend fun PaintViewModel.captureLayerComp(name: String, style: Boolean, replace: Int? = null) =
    editLayerComps { it.capture(name, captureCompLayers(), style, replace) }

internal suspend fun PaintViewModel.applyLayerComp(comp: LayerComp): Boolean {
    if (!canUseLayerComps()) return false
    val session = documentTasks
    val label = getString(R.string.layer_comps)
    return suspendCoroutine { continuation ->
        var result = -1
        runLayerCore(render = false, after = {
            if (documentTasks === session && result == 1) notifyLayerChanged()
            continuation.resume(documentTasks === session && result >= 0)
        }) {
            if (documentTasks !== session) return@runLayerCore
            val current = session.layerComps.value.current(comp) ?: return@runLayerCore
            result = ReverieCoreBridge.applyLayerComp(current.statesJson().toString(), label)
        }
    }
}

// Wait for the native write even on cancellation, so cleanup cannot race an unfinished file.
private suspend fun PaintViewModel.renderComp(session: DocumentTasks, comp: LayerComp, file: File, edge: Int) {
    currentCoroutineContext().ensureActive()
    check(documentTasks === session && canUseLayerComps() && active3DLayers.isEmpty())
    val ok = suspendCoroutine { continuation ->
        var saved = false
        runCore(render = false, after = { continuation.resume(saved && documentTasks === session) }) {
            if (documentTasks !== session) return@runCore
            val current = session.layerComps.value.current(comp) ?: return@runCore
            ReverieCoreBridge.setAuthorProfile(if (authorProfile.enabled) authorProfile.toJson() else "")
            saved = ReverieCoreBridge.renderLayerCompPng(current.statesJson().toString(), file.absolutePath, edge)
        }
    }
    check(ok)
    currentCoroutineContext().ensureActive()
}

private suspend fun <T> PaintViewModel.withCompDirectory(block: suspend (DocumentTasks, File) -> T): T {
    val session = documentTasks
    val dir = File(appContext.cacheDir, "comps-${java.util.UUID.randomUUID()}")
    try {
        withContext(Dispatchers.IO) { check(dir.mkdirs()) }
        check(session === documentTasks)
        return block(session, dir)
    } finally {
        withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
    }
}

internal suspend fun PaintViewModel.previewLayerComps(
    progress: (Int) -> Unit,
    show: suspend (List<Project>) -> Unit,
) = withCompDirectory { session, dir ->
    val pages = session.layerComps.value.items.mapIndexed { index, comp ->
        progress(index + 1)
        val file = File(dir, "$index.png")
        renderComp(session, comp, file, 1440)
        Project(comp.name, docWidth, docHeight, filePath = file.path, previewPath = file.path)
    }
    show(pages)
}

// A single PNG or a numbered ZIP. Stage before opening the destination so a failed render
// cannot overwrite the user's file. Only one full-size PNG is kept alongside the archive.
internal suspend fun PaintViewModel.exportLayerComps(
    uri: Uri,
    single: LayerComp?,
    progress: (Int) -> Unit,
) = withCompDirectory { session, dir ->
    val png = File(dir, "comp.png")
    val result = if (single != null) {
        progress(1)
        renderComp(session, single, png, 0)
        png
    } else {
        val zip = File(dir, "comps.zip")
        val items = session.layerComps.value.items
        check(items.isNotEmpty())
        withContext(Dispatchers.IO) {
            ZipOutputStream(zip.outputStream().buffered()).use { out ->
                out.setLevel(0)
                items.forEachIndexed { index, comp ->
                    withContext(Dispatchers.Main) {
                        progress(index + 1)
                        renderComp(session, comp, png, 0)
                    }
                    out.putNextEntry(ZipEntry("${(index + 1).toString().padStart(3, '0')}_${comp.fileName()}"))
                    png.inputStream().use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
        zip
    }
    check(documentTasks === session && !isCollabFullSaveRestricted())
    withContext(Dispatchers.IO) {
        checkNotNull(appContext.contentResolver.openOutputStream(uri, "wt")).use { out ->
            result.inputStream().use { it.copyTo(out) }
        }
    }
}
