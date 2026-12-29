// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reverie.paint.desktop.files.FileVersion
import com.reverie.paint.desktop.files.canExportGradient
import com.reverie.paint.desktop.files.readNamedGradient
import com.reverie.paint.desktop.files.writeGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.studio.StudioGradientSwatches
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import java.io.File

/** A nested file prompt must leave the active adjustment and its live preview mounted. */
internal class DesktopGradientMaps(
    private val controller: DesktopController,
    private val tasks: CoroutineScope,
) : StudioGradientSwatches.Actions {
    private val library = controller.state.gradientSwatches
    private val store = controller.prefs.gradientMapStore
    private val fills = controller.state.fillPresets
    private val fillStore = controller.prefs.fillPresetStore

    private var writingFill by mutableStateOf(false)

    // Keep the preset tab, scroll position and selected stop mounted during the library write.
    val showFillEditor: Boolean
        get() = controller.state.editingGradient && controller.modal == null && !controller.choosing &&
            (!controller.state.busy || writingFill)

    val fillActions = object : StudioGradientSwatches.EditActions {
        override fun save(name: String, stops: List<GradientColorStop>) {
            transfer(Res.string.gradient_preset_write_error, target = fills) { fillStore.add(name, stops) }
        }

        override fun delete(id: String) {
            transfer(Res.string.gradient_preset_write_error, target = fills) { fillStore.delete(id) }
        }
    }

    var replace by mutableStateOf<Modal.Replace?>(null)
        private set

    fun finishReplace(confirmed: Boolean) {
        val prompt = replace ?: return
        replace = null
        if (confirmed) prompt.write()
    }

    override fun save(name: String, stops: List<GradientColorStop>) {
        transfer(Res.string.gradient_map_swatch_export_failed) { store.add(name, stops) }
    }

    override fun delete(id: String) {
        transfer(Res.string.gradient_map_swatch_export_failed) { store.delete(id) }
    }

    override fun importFile(title: String, defaultName: String) {
        choose(title, null) { importFrom(it, defaultName) }
    }

    internal fun importFrom(file: File, defaultName: String) {
        transfer(Res.string.gradient_map_swatch_import_failed, Res.string.gradient_map_swatch_import_ok) {
            val swatch = readNamedGradient(file)
            store.add(swatch.name.ifBlank { defaultName }, swatch.stops)
        }
    }

    override fun exportFile(title: String, name: String, stops: List<GradientColorStop>) {
        if (!canExportGradient(stops)) {
            library.report(Res.string.ggr_export_limit)
            return
        }
        choose(title, suggestedSwatchFile(name)) { export(it, name, stops) }
    }

    internal fun export(file: File, name: String, stops: List<GradientColorStop>) {
        val target = try {
            FileVersion.observe(file)
        } catch (_: Exception) {
            library.report(Res.string.gradient_map_swatch_export_failed)
            return
        }
        val write = {
            transfer(Res.string.gradient_map_swatch_export_failed, Res.string.gradient_map_swatch_export_ok) {
                writeGradient(file, stops, name, target)
                null
            }
        }
        if (target.exists) replace = Modal.Replace(file, write) else write()
    }

    private fun choose(title: String, suggested: String?, accept: (File) -> Unit) {
        val editor = controller.modal ?: return
        if (controller.state.busy || replace != null) return
        controller.chooseFile({
            try {
                assetChooser(controller.owner, controller.prefs.directory, title, listOf("ggr"), suggested != null, suggested)
            } catch (_: Exception) {
                library.report(
                    if (suggested == null) Res.string.gradient_map_swatch_import_failed
                    else Res.string.gradient_map_swatch_export_failed,
                )
                null
            }
        }) { file ->
            if (controller.modal === editor) accept(file)
        }
    }

    private fun transfer(
        failure: StringResource, success: StringResource? = null,
        target: StudioGradientSwatches<*> = library,
        work: () -> List<GradientMapSwatch>?,
    ) {
        val state = controller.state
        if (state.busy) return
        writingFill = target === fills
        state.busy = true
        tasks.launch {
            try {
                withContext(Dispatchers.IO) { work() }?.let { target.items = it }
                if (success == null) target.clearNotice() else target.report(success)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                target.report(failure)
            } finally {
                state.busy = false
                writingFill = false
            }
        }
    }
}

internal fun suggestedSwatchFile(name: String): String {
    val clean = name.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
        .joinToString("").take(72).trim().trim('.').trim().ifBlank { "gradient" }
    val device = clean.substringBefore('.').uppercase()
    val reserved = device in setOf("CON", "PRN", "AUX", "NUL") || device.matches(Regex("(COM|LPT)[1-9]"))
    return (if (reserved) "_" else "") + clean + ".ggr"
}
