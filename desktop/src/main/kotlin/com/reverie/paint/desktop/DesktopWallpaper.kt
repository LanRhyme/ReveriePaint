// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.files.*
import com.reverie.paint.studio.home.HomeArtwork
import com.reverie.paint.studio.home.HomeWallpaper
import com.reverie.paint.studio.home.WallpaperActions
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.theme_home_bg_import
import com.reverie.paint.studio.resources.theme_home_bg_import_failed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Keep a bounded, metadata-free PNG in the app directory. No link to the original image is needed. */
internal class DesktopWallpaper(directory: File) {
    private val target = directory.resolve("home_wallpaper.png")
    var loaded by mutableStateOf(false)
        private set
    var image by mutableStateOf<ImageBitmap?>(null)
        private set

    private fun read(file: File) = fileIO(FileError.DAMAGED) {
        val extension = file.extension.lowercase()
        if (extension !in DocumentFiles.imageExtensions) fail(FileError.EXTENSION)
        checkFileSize(file)
        readRaster(file, png = extension == "png", maxEdge = 2560)
    }

    suspend fun load() {
        if (loaded) return
        val saved = withContext(Dispatchers.IO) {
            runCatching {
                if (Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS)) read(target).toComposeImageBitmap() else null
            }.getOrNull()
        }
        // The user may have already imported a different image while the old one was decoding.
        if (!loaded) publish(saved)
    }

    fun install(source: File): ImageBitmap {
        val decoded = read(source)
        val next = decoded.toComposeImageBitmap()
        Files.createDirectories(target.parentFile.toPath())
        atomicWrite(target) { writePng(it, decoded) }
        return next
    }

    fun clear() = fileIO(FileError.WRITE) {
        if (Files.exists(target.toPath(), NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS)) fail(FileError.WRITE)
            Files.delete(target.toPath())
        }
    }

    fun publish(next: ImageBitmap?) {
        loaded = true
        image = next
    }
}

@Composable
internal fun DesktopWallpaperLayer(controller: DesktopController) {
    val image = controller.prefs.wallpaper.image ?: return
    HomeWallpaper(image, controller.state.appearance.wallpaper)
}

/** Keep the animated layer outside the blur source, as on Android. Static wallpaper is sampled by the dock. */
@Composable
internal fun DesktopBackdrop(
    controller: DesktopController, inSettings: Boolean = true, hero: HomeArtwork? = null,
    onAutoDisable: (() -> Unit)? = null,
) {
    val store = controller.prefs.wallpaper
    val options = controller.state.appearance
    LaunchedEffect(store) { store.load() }
    if (!store.loaded || store.image != null || !options.homeShaderEnabled) return
    val files = controller.prefs.gallery
    val key = hero?.key ?: options.homeHeroKey
    val artwork = files.find { it.path == key } ?: files.firstOrNull()
    DesktopHomeShader(options, artwork, hero?.modified ?: 0L, inSettings, onAutoDisable)
}

@Composable
internal fun DesktopController.wallpaperActions(): WallpaperActions {
    val title = stringResource(Res.string.theme_home_bg_import)
    val store = prefs.wallpaper
    return WallpaperActions(
        image = store.image,
        choose = {
            chooseFile({
                assetChooser(owner, prefs.directory, title, DocumentFiles.imageExtensions, save = false)
            }, updateDirectory = false) { file ->
                transferAsset(
                    { store.install(file) }, failureMessage = Res.string.theme_home_bg_import_failed,
                    complete = store::publish,
                )
            }
        },
        clear = { transferAsset(store::clear) { store.publish(null) } },
    )
}
