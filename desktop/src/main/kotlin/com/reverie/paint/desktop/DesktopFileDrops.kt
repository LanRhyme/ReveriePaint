// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import java.awt.EventQueue
import java.awt.Window
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.io.File

// Compose dialogs and popups may be separate layers in the main window, not AWT child windows.
@OptIn(ExperimentalComposeUiApi::class)
internal fun Window.isDropSurfaceClear() = ownedWindows.none { it.isShowing } &&
    (this !is ComposeWindow || semanticsOwners.size <= 1)

/** A drag belongs to the page and folder that accepted it, including the deferred AWT callback. */
internal class DesktopFileDrops(
    private val available: () -> Boolean,
    private val painting: () -> Boolean,
    open: (File) -> Unit,
) {
    private val canvas: (List<File>) -> Unit = { open(it.single()) }
    private var entered: ((List<File>) -> Unit)? by mutableStateOf(null)
    var gallery: ((List<File>) -> Unit)? = null
        set(value) {
            if (field !== value && entered === field) exit()
            field = value
        }
    val hoveringHome get() = entered != null && entered !== canvas

    private fun destination(): ((List<File>) -> Unit)? = when {
        !available() -> null
        painting() -> canvas
        else -> gallery
    }

    fun enter(files: Boolean): Boolean {
        entered = if (files) destination() else null
        return entered != null
    }

    fun over(files: Boolean): Boolean {
        if (!files || entered !== destination()) exit()
        return entered != null
    }

    fun exit() {
        entered = null
    }

    fun release(files: List<File>): (() -> Unit)? {
        val target = entered ?: return null
        exit()
        if (files.isEmpty() || target !== destination() || (target === canvas && files.size != 1)) return null
        return { if (target === destination()) target(files) }
    }
}

internal class FileDropTarget(private val drops: DesktopFileDrops) : DropTarget() {
    private val flavor = DataFlavor.javaFileListFlavor

    override fun dragEnter(event: DropTargetDragEvent) = update(event, entering = true)
    override fun dragOver(event: DropTargetDragEvent) = update(event, entering = false)
    override fun dropActionChanged(event: DropTargetDragEvent) = dragOver(event)
    override fun dragExit(event: DropTargetEvent) = drops.exit()

    private fun update(event: DropTargetDragEvent, entering: Boolean) {
        val files = event.isDataFlavorSupported(flavor) && event.sourceActions and DnDConstants.ACTION_COPY != 0
        val accepted = if (entering) drops.enter(files) else drops.over(files)
        if (accepted) event.acceptDrag(DnDConstants.ACTION_COPY) else event.rejectDrag()
    }

    override fun drop(event: DropTargetDropEvent) {
        if (!drops.over(event.isDataFlavorSupported(flavor) && event.sourceActions and DnDConstants.ACTION_COPY != 0)) {
            event.rejectDrop()
            return
        }
        event.acceptDrop(DnDConstants.ACTION_COPY)
        val files = try {
            (event.transferable.getTransferData(flavor) as? List<*>)?.map { it as File }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val deliver = drops.release(files)
        event.dropComplete(deliver != null)
        if (deliver != null) EventQueue.invokeLater(deliver)
    }
}
