// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import com.reverie.paint.studio.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skia.Image
import top.reverienook.revo.ui.*
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.io.File
import javax.swing.UIManager

fun main(args: Array<String>) {
    val preferences = DesktopPreferences()
    val state = StudioState().also { preferences.restore(it) }
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val initial = args.firstOrNull()?.let { File(it).absoluteFile }
    application {
        val logo = remember {
            val bytes = checkNotNull(DesktopSession::class.java.getResourceAsStream("/icon.png")).use { it.readBytes() }
            BitmapPainter(Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() })
        }
        val area = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
        val windowState = rememberWindowState(
            placement = if (preferences.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = WindowPosition(Alignment.Center),
            width = preferences.windowWidth.coerceAtMost(area.width).dp,
            height = preferences.windowHeight.coerceAtMost(area.height).dp,
        )
        val layer = stringResource(Res.string.layer_name)
        val background = stringResource(Res.string.background_name)
        val copy = stringResource(Res.string.copy_layer)
        val labels = FileLabels(
            stringResource(Res.string.file_open), stringResource(Res.string.save_project),
            stringResource(Res.string.image_export), stringResource(Res.string.untitled),
            stringResource(Res.string.recovery_label), stringResource(Res.string.reference_open),
        )
        val session = remember {
            DesktopSession(state, layer, background, copy) { file ->
                preferences.recent = listOf(file) + preferences.recent
                preferences.directory = file.parentFile
            }
        }
        val controller = remember { DesktopController(session, preferences, windowState, labels, ::exitApplication) }
        DisposableEffect(session) {
            // Keep a valid blank document if decoding a command-line file fails.
            session.create(1600, 1100) {
                if (initial != null) session.open(initial) else controller.recoveryCopies(startup = true)
            }
            onDispose {
                controller.dispose()
                session.close()
            }
        }
        Window(
            onCloseRequest = { controller.execute(Command.Close) },
            title = "${controller.title} — ReveriePaint",
            state = windowState, icon = logo,
            onPreviewKeyEvent = controller::key,
        ) {
            DisposableEffect(window) {
                controller.owner = window
                window.minimumSize = Dimension(minOf(800, area.width), minOf(540, area.height))
                val oldTarget = window.contentPane.dropTarget
                window.contentPane.dropTarget = FileDropTarget(controller::open)
                onDispose {
                    window.contentPane.dropTarget = oldTarget
                    controller.owner = null
                }
            }
            RevoTheme(RevoStyle(dark = state.dark, accent = Color(0xff94ade2), radius = 14.dp)) {
                StudioWorkspace(
                    state, controller.title, logo, session, { session.frame }, controller::execute,
                    session::layer, cursors = DesktopDockCursors,
                )
                DesktopDialogs(controller)
            }
        }
    }
}

@Composable
internal fun DesktopDialogs(controller: DesktopController) {
    val session = controller.session
    val failure = session.error
    if (failure != null) {
        val message = failure.description?.let { stringResource(it) } ?: failure.detail
        StudioMessage(stringResource(failure.title), message) { session.error = null }
        return
    }
    val dismiss = { controller.modal = null }
    when (val dialog = controller.modal) {
        null -> Unit
        Modal.Shortcuts -> ShortcutsDialog(session.state, dismiss)
        Modal.Reference -> RevoDialogSurface(dismiss, maxWidth = 660.dp) {
            Box(Modifier.fillMaxWidth().height(420.dp)) {
                StudioReference(session.state) {
                    dismiss()
                    controller.execute(Command.Reference)
                }
            }
            RevoTextButton(dismiss, Modifier.align(Alignment.End)) { Text(stringResource(Res.string.confirm)) }
        }
        is Modal.Recovery -> RecoveryDialog(controller, dialog)
        is Modal.DiscardRecovery -> RevoConfirmDialog(
            stringResource(Res.string.recovery_discard), recoveryDate(dialog.file),
            stringResource(Res.string.discard), stringResource(Res.string.cancel),
            onConfirm = {
                dismiss()
                session.discardRecovery(dialog.file) { controller.recoveryCopies() }
            },
            onDismissRequest = { controller.modal = dialog.previous }, isDestructive = true,
        )
        Modal.Layouts -> {
            val read = stringResource(Res.string.layout_import)
            val write = stringResource(Res.string.layout_export)
            StudioLayouts(
                session.state.workspace, { session.state.workspace = it },
                { controller.layoutFile(read, null) }, { controller.layoutFile(write, it) }, dismiss,
            )
        }
        Modal.New -> CanvasDialog(null, dismiss) { area, transparent ->
            dismiss()
            session.create(area.width, area.height, transparent)
        }
        Modal.Crop -> CanvasDialog(session.state.document, dismiss) { area, _ ->
            dismiss()
            session.crop(area.x, area.y, area.width, area.height)
        }
        is Modal.Unsaved -> SavePrompt(
            controller.name, dismiss,
            discard = {
                dismiss()
                dialog.proceed()
            },
            save = {
                dismiss()
                controller.save(done = dialog.proceed)
            },
        )
        is Modal.Replace -> RevoConfirmDialog(
            stringResource(Res.string.replace_file), dialog.file.path,
            stringResource(Res.string.confirm), stringResource(Res.string.cancel),
            onConfirm = {
                dismiss()
                dialog.write()
            },
            onDismissRequest = dismiss, isDestructive = true,
        )
        Modal.Recent -> RevoDialogSurface(dismiss) {
            Text(stringResource(Res.string.open_recent), color = RevoTheme.colors.text, fontSize = 18.sp)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                if (controller.prefs.recent.isEmpty()) {
                    Text(stringResource(Res.string.no_recent), color = RevoTheme.colors.subText)
                }
                controller.prefs.recent.forEach { file ->
                    RevoTextButton({
                        dismiss()
                        controller.open(file)
                    }, Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(file.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                file.parent.orEmpty(), fontSize = 11.sp, maxLines = 1,
                                color = RevoTheme.colors.subText, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            RevoTextButton(dismiss, Modifier.align(Alignment.End)) { Text(stringResource(Res.string.cancel)) }
        }
    }
}

private class FileDropTarget(val open: (File) -> Unit) : DropTarget() {
    override fun drop(event: DropTargetDropEvent) {
        val flavor = DataFlavor.javaFileListFlavor
        if (!event.isDataFlavorSupported(flavor)) {
            event.rejectDrop()
            return
        }
        event.acceptDrop(DnDConstants.ACTION_COPY)
        val file = runCatching {
            (event.transferable.getTransferData(flavor) as? List<*>)?.singleOrNull() as? File
        }.getOrNull()
        event.dropComplete(file != null)
        if (file != null) EventQueue.invokeLater { open(file) }
    }
}
