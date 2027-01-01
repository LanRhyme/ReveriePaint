// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.desktop.files.DocumentFiles
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.model.CustomToolIconCodec
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.studio.PaintingIconImport
import com.reverie.paint.studio.StudioToolIconSet
import com.reverie.paint.studio.StudioToolIcons
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

internal class DesktopToolIcons(
    private val controller: DesktopController,
    private val scope: CoroutineScope,
) : StudioToolIcons {
    private val store = controller.prefs.toolIcons
    private val operations = Mutex()
    override var icons by mutableStateOf(StudioToolIconSet())
        private set

    init {
        scope.launch {
            try {
                operations.withLock { icons = withContext(Dispatchers.IO) { store.load() } }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                controller.session.error = SessionError(Res.string.tool_icon_pack_read_failed, failure)
            }
        }
    }

    override fun normalize(text: String, clusters: Int) = CustomToolIconCodec.normalizeGlyph(text, clusters)

    override fun chooseImage(title: String, state: PaintingIconImport<ImageBitmap>) =
        choose(title, DocumentFiles.imageExtensions, state, ::readToolbarImage)

    override fun choosePack(
        title: String, pack: ToolIconPack, state: PaintingIconImport<ToolIconPack.Preview<ImageBitmap>>,
    ) = choose(title, listOf("zip"), state) { readToolbarPack(it, pack) }

    private fun <T : Any> choose(
        title: String, formats: List<String>, state: PaintingIconImport<T>, decode: (File) -> T,
    ) {
        controller.chooseFile({
            assetChooser(controller.owner, controller.prefs.directory, title, formats, save = false)
        }) { file ->
            state.read { withContext(Dispatchers.IO) { decode(file) } }
        }
    }

    override suspend fun set(id: String, icon: CustomToolIcon?) = update { store.set(id, icon) }

    override suspend fun setImages(images: Map<String, ImageBitmap>, tint: Boolean) =
        update { store.setImages(images, tint) }

    override fun reset() {
        scope.launch {
            try {
                update(store::reset)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                controller.session.error = SessionError(Res.string.tool_icon_pack_write_failed, failure)
            }
        }
    }

    // After a confirmed write, publish the new snapshot even if the user closes the editor.
    private suspend fun update(write: () -> StudioToolIconSet) = operations.withLock {
        withContext(NonCancellable) { icons = withContext(Dispatchers.IO) { write() } }
    }
}
