// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import com.reverie.paint.studio.StudioTextFont
import com.reverie.paint.studio.StudioTextFonts
import com.reverie.paint.studio.resources.*
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString

private fun DesktopFontEntry.toChoice() = StudioTextFont(id, displayName)

@Composable
internal fun rememberTextFonts(controller: DesktopController): StudioTextFonts {
    val store = controller.prefs.fonts
    val editor = controller.session.textEditor
    var catalog by remember(store) { mutableStateOf(emptyList<StudioTextFont>()) }
    val state = controller.state
    val active = state.typography.active
    LaunchedEffect(store, active) {
        if (active) {
            try {
                catalog = withContext(Dispatchers.IO) { store.list().map { it.toChoice() } }
            } catch (_: IOException) {
                state.typography.fontFeedback(false)
            }
        }
    }
    return remember(store) {
        StudioTextFonts(
            list = { catalog },
            importFont = {
                val title = getString(Res.string.typography_font_import_btn)
                val file = withContext(Dispatchers.Swing) {
                    assetChooser(controller.owner, controller.prefs.directory, title, store.extensions, save = false)
                        ?.also { controller.prefs.directory = it.parentFile }
                }
                if (file == null) null else try {
                    val choice = withContext(Dispatchers.IO) { store.importFont(file).toChoice() }
                    catalog = catalog.filterNot { it.id == choice.id } + choice
                    editor.refreshFonts()
                    state.typography.fontFeedback(true)
                    choice
                } catch (_: IOException) {
                    state.typography.fontFeedback(false)
                    null
                }
            },
            delete = { id ->
                try {
                    val deleted = withContext(Dispatchers.IO) { store.delete(id) }
                    if (deleted) {
                        catalog = catalog.filterNot { it.id == id }
                        editor.refreshFonts()
                    }
                    deleted
                } catch (_: IOException) {
                    false
                }
            },
            preview = { id ->
                withContext(Dispatchers.IO) {
                    try {
                        val bytes = when {
                            id == "bundled:lxgw_wenkai" -> DesktopTypography::class.java
                                .getResourceAsStream("/fonts/LXGWWenKaiLite-Regular.ttf")?.use { it.readBytes() }
                            id.startsWith("custom_") -> store.bytes(id)
                            else -> null
                        }
                        bytes?.let { FontFamily(Font(id, it)) }
                    } catch (_: IOException) {
                        null
                    }
                }
            },
        )
    }
}
