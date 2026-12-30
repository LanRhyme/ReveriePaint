// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import com.reverie.paint.desktop.core.desktopRasterLimits
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.home.DiagnosticsPreview
import com.reverie.paint.studio.home.PerformanceHudSetting
import com.reverie.paint.studio.home.SettingsEnvironment
import com.reverie.paint.studio.home.TabletPressureStats
import com.reverie.paint.studio.home.TabletSettings
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.time.Instant

// The home page can show credits before the first document has opened the native library.
internal val bundledKrita by lazy {
    DesktopController::class.java.getResource("/krita/krita-libraries.txt") != null
}

/** Report a fixed set of runtime metrics. Never enumerate environment variables, system properties or recent files. */
internal fun desktopEnvironment(
    state: StudioState, tablet: TabletSettings? = null, show: () -> Unit,
): SettingsEnvironment {
    val system = listOf("os.name", "os.version", "os.arch").joinToString(" ") { System.getProperty(it).orEmpty() }
    val engine = when {
        state.kritaAvailable -> "Krita · KisImage / KisPainter"
        bundledKrita -> "ReveriePaint · Krita"
        else -> "ReveriePaint · Native raster"
    }
    val hud = PerformanceHudSetting(
        Res.string.desktop_performance_hud, Res.string.desktop_performance_hud_sub, state.performanceHudEnabled,
    ) { state.performanceHudEnabled = it }
    return SettingsEnvironment(system, engine, bundledKrita, performanceHud = hud, tablet = tablet, diagnostics = show)
}

private fun StringBuilder.pressureRange(label: String, range: TabletPressureStats.Range) {
    append(label).append(" = ").append(range.count)
    if (range.count > 0) append(" (").append(range.minimum).append("..").append(range.maximum).append(')')
    appendLine()
}

internal fun diagnosticReport(state: StudioState, environment: SettingsEnvironment): String = buildString {
    val runtime = Runtime.getRuntime()
    appendLine("ReveriePaint Desktop · ${Instant.now()}")
    appendLine("OS = ${environment.device}")
    appendLine("Engine = ${environment.engine}")
    appendLine("JVM = ${System.getProperty("java.vm.name")} ${Runtime.version()}")
    appendLine("Processors = ${runtime.availableProcessors()}")
    environment.tablet?.let { tablet ->
        if (tablet.supportsProtocolChoice) appendLine("Tablet API = ${tablet.protocol.key}")
        val readers = buildList {
            if (tablet.readers and 1 != 0) add("WinTab")
            if (tablet.readers and 2 != 0) add("Windows Ink")
            if (tablet.readers and 4 != 0) add("XInput2")
        }
        appendLine("Last tablet readers = ${readers.joinToString().ifEmpty { "none" }}")
        appendLine("Last tablet signal = ${tablet.signal.name}")
        pressureRange("Tablet positive packets", tablet.pressureStats.packets)
        pressureRange("Tablet matched events", tablet.pressureStats.matched)
    }
    appendLine("Heap used (MiB) = ${(runtime.totalMemory() - runtime.freeMemory()) / 1048576}")
    appendLine("Heap limit (MiB) = ${runtime.maxMemory() / 1048576}")
    val limits = desktopRasterLimits
    appendLine("Canvas pixel limit = ${limits.maxPixels}")
    appendLine("Total layer pixel limit = ${limits.maxTotalPixels}")
    appendLine("Layout = ${state.style.mode}")
    appendLine("UI scale = ${state.appearance.uiScale}")
    appendLine("Font scale = ${state.appearance.fontScale}")
    if (state.document.width > 0) {
        appendLine("Canvas = ${state.document.width} × ${state.document.height} px")
        appendLine("Layers = ${state.document.layers.size}")
        appendLine("Plane limit = ${limits.planeLimit(state.document.width, state.document.height, state.animation.timeline)}")
        state.remainingPaintLayers?.let { appendLine("Additional paint layers = $it") }
    }
    append("Recovery = ${state.autoSaveEnabled}")
}

@Composable
internal fun DesktopDiagnostics(
    controller: DesktopController, environment: SettingsEnvironment, dismiss: () -> Unit,
) {
    val report = remember(controller) { diagnosticReport(controller.state, environment) }
    val title = stringResource(Res.string.diagnostics_dialog_title)
    DiagnosticsPreview(
        report, dismiss,
        description = stringResource(Res.string.privacy_diagnostics_summary),
        saveLabel = stringResource(Res.string.file_save_as),
        secondaryLabel = stringResource(Res.string.diagnostics_copy_btn),
        save = { content ->
            dismiss()
            controller.assetFile(title, listOf("txt"), save = true, transfer = { file ->
                atomicWrite(file) { it.write(content.encodeToByteArray()) }
            }) {}
        },
        secondary = { content ->
            try {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(content), null)
                dismiss()
            } catch (_: Exception) {
                dismiss()
                controller.session.error = SessionError(Res.string.clipboard_error)
            }
        },
    )
}
