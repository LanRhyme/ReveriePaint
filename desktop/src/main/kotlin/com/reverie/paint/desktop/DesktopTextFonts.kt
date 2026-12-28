// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.studio.StudioTextPlaceholder
import com.reverie.paint.studio.StudioTextFont
import com.reverie.paint.studio.StudioTextFonts
import com.reverie.paint.studio.resources.*
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString

private fun DesktopFontEntry.toChoice() = StudioTextFont(id, displayName)

// Only the font menu and Compose fallback need the Compose face.
private val bundledPreview by lazy {
    DesktopTypography::class.java.getResourceAsStream("/fonts/LXGWWenKaiLite-Regular.ttf")?.use {
        FontFamily(Font("bundled:lxgw_wenkai", it.readBytes()))
    }
}

internal fun desktopTextPlaceholder(
    config: TypographyConfig, opacity: Float, fonts: DesktopFontStore,
): StudioTextPlaceholder? {
    val pad = 16
    val draft = config.copy(posX = pad.toFloat(), posY = pad.toFloat(), rotationDeg = 0f)
    val size = DesktopTypography.measure(draft, fonts::resolve)
    val width = size.width + 2 * pad
    val height = size.height + 2 * pad
    // Fall back to vector drawing instead of allocating a full-size plane for an oversized prompt.
    if (width > Core.MAX_SIDE || height > Core.MAX_SIDE || width * height > 4_194_304) return null
    val image = DesktopTypography.rasterize(listOf(draft), width, height, opacity * .45, fonts::resolve)
        .toComposeImageBitmap()
    val inset = Offset(pad.toFloat(), pad.toFloat())
    return StudioTextPlaceholder(size) { origin -> drawImage(image, topLeft = origin - inset) }
}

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
            importFont = choose@{
                val title = getString(Res.string.typography_font_import_btn)
                try {
                    // A manually typed name can bypass the Swing filter and fail extension validation here.
                    val file = withContext(Dispatchers.Swing) {
                        assetChooser(controller.owner, controller.prefs.directory, title, store.extensions, save = false)
                            ?.also { controller.prefs.directory = it.parentFile }
                    } ?: return@choose null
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
            placeholder = { config, opacity ->
                withContext(Dispatchers.IO) {
                    try {
                        desktopTextPlaceholder(config, opacity, store)
                    } catch (_: IllegalArgumentException) {
                        null
                    } catch (_: IOException) {
                        null
                    }
                }
            },
            preview = { id ->
                withContext(Dispatchers.IO) {
                    try {
                        when {
                            id == "bundled:lxgw_wenkai" -> bundledPreview
                            id.startsWith("custom_") -> store.bytes(id)?.let { FontFamily(Font(id, it)) }
                            else -> null
                        }
                    } catch (_: IOException) {
                        null
                    }
                }
            },
        )
    }
}
