// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrushTextureSceneTest {
    private fun Panel.hasPreview(label: String) = findControl {
        it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    } != null

    @Test fun maskPickerKeepsEveryImageInItsPrimaryTipSlotAndStillOffersTheGeneratedTip() {
        val library = StudioPresets().apply {
            customMaskTips = linkedMapOf("step.png" to "Step", "ring.png" to "Ring")
            maskTips = listOf("A_Chalk.gbr", "Linen.png")
            importMaskTip = { _, _ -> }
        }
        val names = runBlocking {
            listOf("Step", "Ring").map { getString(Res.string.brush_studio_asset_custom_prefix, it) } +
                listOf("Chalk", "Linen")
        }
        val generated = runBlocking { getString(Res.string.brush_studio_prop_auto_vector) }
        val selections = mutableListOf<String>()
        var closed = 0
        fun slots(mask: Boolean) = Panel(850, 620) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                StudioBrushTipPicker(library, "ring.png", selections::add, { closed++ }, automatic = mask)
            }
        }.use { panel ->
            panel.settleDialog()
            val positions = names.map { panel.text(it).boundsInRoot.center }
            if (mask) {
                assertTrue(panel.text(generated).boundsInRoot.center.x > positions.last().x)
                panel.click(Res.string.brush_studio_tip_filter_custom)
                assertNull(panel.findControl {
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == generated } == true
                })
                panel.click(Res.string.brush_studio_tip_filter_builtin)
                val reset = panel.text(generated).boundsInRoot.center
                assertTrue(reset.x < panel.text("Chalk").boundsInRoot.center.x)
                panel.click(reset.x, reset.y)
            }
            positions
        }
        assertEquals(slots(false), slots(true))
        assertEquals(listOf(""), selections)
        assertEquals(1, closed)
    }

    @Test fun generatedMaskTilePreviewsTheShapeThatWillReplaceTheBitmap() {
        val library = StudioPresets().apply {
            customMaskTips = mapOf("ring.png" to "Ring")
            importMaskTip = { _, _ -> }
        }
        val generated = runBlocking { getString(Res.string.brush_studio_prop_auto_vector) }
        for (shape in listOf(0, 1)) {
            var selected = "ring.png"
            var foreground = Color.Unspecified
            Panel(850, 620) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    foreground = RevoTheme.colors.text
                    Column {
                        StudioMaskTip(library, selected, BrushValue(shape) {}, BrushValue("multiply") {}) {
                            selected = it
                        }
                    }
                }
            }.use { panel ->
                panel.click(Res.string.brush_studio_masking_tip_choose)
                panel.settleDialog()
                val tile = generateSequence(panel.text(generated)) { it.parent }
                    .first { SemanticsActions.OnClick in it.config }.boundsInRoot
                val pixels = panel.pixels()
                // The 56 dp preview starts below the tile's 6 dp inset, independent of label metrics.
                val x = tile.center.x.toInt()
                val y = tile.top.toInt() + 6 + 28
                assertEquals(foreground.toArgb(), pixels[x, y].toArgb(), "shape=$shape tile=$tile")
                for (dx in listOf(-10, 10)) for (dy in listOf(-9, 9)) {
                    assertEquals(shape == 1, pixels[x + dx, y + dy].toArgb() == foreground.toArgb())
                }
                panel.click(x.toFloat(), y.toFloat())
                assertEquals("", selected)
            }
        }
    }

    @Test fun textureAndMaskPickersRetryAMissingPreviewOnceAndStillSelectTheImportedFile() {
        val label = runBlocking { getString(Res.string.brush_studio_asset_custom_prefix, "Paper") }
        for (pattern in listOf(true, false)) {
            val library = StudioPresets()
            val reads = mutableMapOf<String, Int>()
            val preview: suspend (String) -> ImageBitmap? = { file ->
                val count = reads.getOrElse(file) { 0 } + 1
                reads[file] = count
                when {
                    file == "broken.png" -> null
                    file == "paper.png" && count == 1 -> null
                    else -> ImageBitmap(16, 16)
                }
            }
            val custom = mapOf("paper.png" to "Paper", "broken.png" to "Broken")
            if (pattern) {
                library.patterns = listOf("Linen.png")
                library.customPatterns = custom
                library.patternThumbnail = preview
                library.importPattern = { _, _ -> }
            } else {
                library.maskTips = listOf("Linen.png")
                library.customMaskTips = custom
                library.maskTipThumbnail = preview
                library.importMaskTip = { _, _ -> }
            }
            var selected = "Linen.png"
            var open by mutableStateOf(true)
            Panel(720, 560) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    if (open) {
                        val select = { file: String -> selected = file }
                        val dismiss = { open = false }
                        if (pattern) StudioPatternPicker(library, selected, select, dismiss)
                        else StudioBrushTipPicker(library, selected, select, dismiss, automatic = true)
                    }
                }
            }.use { panel ->
                panel.settleDialog()
                assertTrue(panel.hasPreview(label))
                assertEquals(mapOf("Linen.png" to 1, "paper.png" to 2, "broken.png" to 2), reads)
                assertEquals("Linen.png", selected)
                panel.click(Res.string.brush_studio_tip_filter_custom)
                assertFalse(panel.hasPreview("Linen"))
                val tile = panel.text(label).boundsInRoot.center
                panel.click(tile.x, tile.y)
                assertEquals("paper.png", selected)
                assertFalse(open)
            }
        }
    }

    @Test fun missingTipsShowAWhiteDiscWhileTexturesKeepTheirPanelPlaceholder() {
        val state = StudioState().apply { appearance.followSystem = false }
        val library = state.presets
        val ink = ImageBitmap(8, 8).also {
            Canvas(it).drawRect(0f, 0f, 8f, 8f, Paint().apply { color = Color.Red })
        }
        val pending = CompletableDeferred<ImageBitmap?>()
        val read: suspend (String) -> ImageBitmap? = { file ->
            when (file) {
                "pending.png" -> pending.await()
                "ready.png" -> ink
                else -> null
            }
        }
        library.maskTipThumbnail = read
        library.patternThumbnail = read
        var name by mutableStateOf("")
        var panel = Color.Unspecified
        val scene = ImageComposeScene(168, 56, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                panel = RevoTheme.colors.panel
                Row(Modifier.background(Color.Blue)) {
                    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                        PaintingTipThumbnail(name, null, library.maskTipPreviews)
                    }
                    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                        PaintingTipThumbnail(name, null, read)
                    }
                    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                        StudioPatternThumb(library, name)
                    }
                }
            }
        }
        var time = 0L
        try {
            for (dark in listOf(true, false)) {
                state.dark = dark
                for (file in listOf("", "pending.png", "broken.png", "ready.png")) {
                    name = file
                    repeat(5) {
                        Snapshot.sendApplyNotifications()
                        scene.render(time).close()
                        time += 16_000_000L
                    }
                    val pixels = scene.render(time).use { it.toComposeImageBitmap().toPixelMap() }
                    time += 16_000_000L
                    if (file == "ready.png") {
                        for (x in listOf(28, 84, 140)) assertEquals(Color.Red.toArgb(), pixels[x, 28].toArgb())
                    } else {
                        for (x in listOf(28, 84)) {
                            assertEquals(Color.White.toArgb(), pixels[x, 28].toArgb())
                            assertEquals(Color.White.toArgb(), pixels[x - 10, 28].toArgb())
                            assertEquals(Color.Blue.toArgb(), pixels[x - 10, 18].toArgb())
                            assertEquals(Color.Blue.toArgb(), pixels[x - 13, 28].toArgb())
                        }
                        assertEquals(panel.toArgb(), pixels[140, 28].toArgb())
                    }
                }
            }
        } finally {
            scene.close()
        }
    }

    @Test fun replacingTheTextureWhileRetryingCancelsTheOldRead() {
        val library = StudioPresets()
        val pending = CompletableDeferred<ImageBitmap?>()
        var attempts = 0
        var cancelled = false
        library.patternThumbnail = { file ->
            when {
                file == "new.png" -> ImageBitmap(16, 16)
                ++attempts == 1 -> null
                else -> try {
                    pending.await()
                } finally {
                    cancelled = !pending.isCompleted
                }
            }
        }
        var asset by mutableStateOf("old.png")
        Panel(72, 72) { StudioPatternThumb(library, asset) }.use { panel ->
            panel.settleDialog()
            assertEquals(2, attempts)
            asset = "new.png"
            panel.settleDialog()
            assertTrue(cancelled)
            pending.complete(ImageBitmap(16, 16))
            panel.settleDialog()
            assertTrue(panel.hasPreview("new"))
            assertFalse(panel.hasPreview("old"))
        }
    }

    @Test fun replacingTransparentTexturesKeepsTheSameCheckerboardInBothThemes() {
        val state = StudioState().apply { appearance.followSystem = false }
        val library = state.presets
        library.patternThumbnail = { name ->
            ImageBitmap(46, 46).also {
                val paint = Paint().apply { color = if (name == "a.png") Color.Red else Color.Blue }
                Canvas(it).drawRect(14f, 14f, 30f, 30f, paint)
            }
        }
        var name by mutableStateOf("a.png")
        var origin = IntOffset.Zero
        var tile = IntOffset.Zero
        var first = Color.Unspecified
        var second = Color.Unspecified
        val toggle = BrushValue(true) {}
        val number = BrushValue(1.0) {}
        val scene = ImageComposeScene(420, 600, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                first = RevoTheme.colors.panel
                second = RevoTheme.colors.panelHi
                Column {
                    PaintingBrushTexture(
                        toggle, null, number, number, null, toggle, null, number, number, name, true,
                        thumbnail = {
                            Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot().round() }) {
                                StudioPatternThumb(library, name)
                            }
                        },
                        onOpenPatternPicker = {}, slider = { _, _, _, _, _ -> },
                    )
                    PaintingPatternGrid(listOf(BrushPatternItem(name, name)), name, {}, allowCustom = false) {
                        Box(Modifier.fillMaxSize().onGloballyPositioned { tile = it.positionInRoot().round() }) {
                            StudioPatternThumb(library, it.filename)
                        }
                    }
                }
            }
        }
        var time = 0L
        fun draw() = scene.render(time.also { time += 16_000_000L })
        try {
            for (dark in listOf(true, false)) {
                state.dark = dark
                for (asset in listOf("a.png", "b.png")) {
                    name = asset
                    repeat(5) {
                        Snapshot.sendApplyNotifications()
                        draw().close()
                    }
                    val pixels = draw().use { it.toComposeImageBitmap().toPixelMap() }
                    fun at(x: Int, y: Int) = pixels[origin.x + x, origin.y + y].toArgb()
                    assertNotEquals(first.toArgb(), second.toArgb())
                    for (x in listOf(9, 13)) {
                        val expected = if (x < 12) first else second
                        assertEquals(expected.toArgb(), at(x, 6))
                        assertEquals(expected.toArgb(), pixels[tile.x + x, tile.y + 6].toArgb())
                    }
                    assertEquals(first.toArgb(), at(6, 30))
                    assertEquals(second.toArgb(), at(6, 18))
                    assertEquals(if (asset == "a.png") Color.Red.toArgb() else Color.Blue.toArgb(), at(25, 25))
                }
            }
        } finally {
            scene.close()
        }
    }
}
