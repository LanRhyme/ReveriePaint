// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.SnapGuideType
import com.reverie.paint.model.TypographyConfig
import com.reverie.paint.model.TypographySnapGuide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioTextOverlaySceneTest {
    private val document = IntSize(240, 220)

    private fun render(content: @Composable () -> Unit): PixelMap {
        val scene = ImageComposeScene(260, 240) { content() }
        try {
            scene.render(0L).close()
            return scene.render(16_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
        } finally {
            scene.close()
        }
    }

    @Test fun handlesRotateWithTheTextButDashesStayOnDocumentAxes() {
        val config = TypographyConfig(text = "Studio", posX = 64f, posY = 72f, rotationDeg = 90f)
        val box = StudioTextBox(config, IntSize(144, 64), 1f, 1f)
        val guides = listOf(
            TypographySnapGuide(true, 220f, SnapGuideType.CENTER),
            TypographySnapGuide(false, 206f, SnapGuideType.MARGIN),
        )
        val pixels = render {
            val placeholder = rememberStudioTextPlaceholder(config, 1f)
            assertNull(placeholder)
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color.Black)
                drawStudioTextOverlay(box, guides, document, Color.Red, placeholder)
            }
        }
        for ((x, y) in listOf(104 to 176, 192 to 104)) {
            assertEquals(Color.White, pixels[x, y])
            assertEquals(Color.Red, pixels[x + 3, y])
        }
        // The text itself comes from the projected layer, never a second drawing of the draft.
        assertTrue((112..160).all { x -> (40..168).all { y -> pixels[x, y] == Color.Black } })
        assertTrue((48..156).count { pixels[104, it].red > .1f } in 35..80)
        assertTrue((0..189).count { pixels[220, it].red > .1f } in 90..140)
        assertTrue((0..189).count { pixels[it, 206].red > .1f } in 90..140)
        assertTrue(pixels[220, 2].red > pixels[2, 206].red)
        assertEquals(Color.Black, pixels[220, 222])
        assertEquals(Color.Black, pixels[242, 206])
    }

    @Test fun hostPromptControlsHitBoundsAndItsLabelNeverEntersTheDraft() {
        val draft = TypographyConfig(posX = 30f, posY = 45f, rotationDeg = 35f)
        val expected = IntSize(115, 33)
        var measured: IntSize? = null
        val requests = mutableListOf<TypographyConfig>()
        val host = StudioTextFonts(
            list = { emptyList() }, importFont = { null }, delete = { false },
            preview = { error("Host-provided prompts must not reload the menu font") },
            placeholder = { config, opacity ->
                assertEquals(.7f, opacity)
                requests.add(config)
                StudioTextPlaceholder(expected) {}
            },
        )
        render {
            CompositionLocalProvider(LocalStudioTextFonts provides host) {
                measured = rememberStudioTextPlaceholder(draft, .7f)?.size
                assertNull(rememberStudioTextPlaceholder(draft.copy(text = "real"), .7f))
                Canvas(Modifier.fillMaxSize()) {}
            }
        }
        assertEquals(expected, measured)
        assertTrue(draft.text.isEmpty())
        val request = requests.single()
        assertTrue(request.text.isNotBlank())
        assertEquals(draft.copy(text = request.text, posX = 0f, posY = 0f, rotationDeg = 0f), request)
    }

    @Test fun emptyPromptUsesTheSelectedFaceAndDoesNotLoadFontsForCommittedContent() {
        val requests = mutableListOf<String>()
        val host = StudioTextFonts(
            list = { emptyList() },
            importFont = { null },
            delete = { false },
            preview = { requests.add(it); FontFamily.Monospace },
        )
        for (name in listOf("bundled:lxgw_wenkai", "custom_ink", "serif")) {
            val draft = TypographyConfig(fontFamilyName = name)
            render {
                CompositionLocalProvider(LocalStudioTextFonts provides host) {
                    assertNull(rememberStudioTextPlaceholder(draft.copy(text = "ink"), 1f))
                    checkNotNull(rememberStudioTextPlaceholder(draft, 1f))
                    Canvas(Modifier.fillMaxSize()) {}
                }
            }
        }
        assertEquals(listOf("bundled:lxgw_wenkai", "custom_ink", "system:serif"), requests)
    }

    @Test fun emptyLabelFitsTheMeasuredFrameAndFollowsBrushOpacityInBothOrientations() {
        for (vertical in listOf(false, true)) {
            val config = TypographyConfig(
                text = "", fontSize = 18f, textColor = "#FFFFFF", posX = 32f, posY = 32f,
                boxWidth = 180f, boxHeight = 160f, isVertical = vertical,
            )
            var measured = IntSize.Zero
            fun ink(opacity: Float): Float {
                val pixels = render {
                    val placeholder = checkNotNull(rememberStudioTextPlaceholder(config, opacity))
                    measured = placeholder.size
                    val box = StudioTextBox(config, measured, 1f, 1f)
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Color.Black)
                        drawStudioTextOverlay(box, emptyList(), document, Color.Red, placeholder)
                    }
                }
                assertTrue(measured.width > 12 && measured.height > 12)
                // Ignore the dashed red frame and both handles.
                return (36 until 32 + measured.width - 8).maxOf { x ->
                    (36 until 32 + measured.height - 8).maxOf { y -> pixels[x, y].green }
                }
            }
            val full = ink(1f)
            val half = ink(.5f)
            assertTrue(full in 0.1f..0.46f && half in (full * .4f)..(full * .6f))
            assertEquals(0f, ink(0f))
        }
    }
}
