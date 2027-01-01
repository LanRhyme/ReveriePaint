// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@file:Suppress("DEPRECATION")

package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.*

class StudioColorSwapSceneTest {
    @Test fun quickSwapKeepsItsHitAreaAndCurrentInkAfterAnInterruptedFlight() {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.NORMAL
            color = Color.Blue
            secondaryColor = Color.Red
        }
        val scene = ImageComposeScene(32, 22, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                PaintingQuickColorSwap(state.color, state.secondaryColor, "exchange", onSwap = state::swapColors)
            }
        }
        var time = 0L
        fun frame() {
            Snapshot.sendApplyNotifications()
            scene.render(time++ * 16_000_000L).close()
        }
        fun atRest() {
            repeat(3) { frame() }
            scene.render(time++ * 16_000_000L).use {
                val pixels = it.toComposeImageBitmap().toPixelMap()
                assertEquals(state.color, pixels[8, 8])
                assertEquals(state.secondaryColor, pixels[24, 14])
            }
        }
        try {
            atRest()
            state.swapColors()
            repeat(4) { frame() }
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, Offset(16f, 11f), type = PointerType.Mouse, timeMillis = time * 16,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
                frame()
            }
            assertEquals(Color.Blue, state.color)
            state.appearance.speed = UiAnimationSpeed.OFF
            atRest()
            state.appearance.speed = UiAnimationSpeed.NORMAL
            state.selectColor(Color.Green)
            atRest()
            state.swapColors()
            repeat(65) { frame() }
            atRest()
        } finally {
            scene.close()
        }
    }

    @Test fun oklchFooterCopiesTheSwappedInkAndLeavesBothColorsAlone() {
        val state = StudioState().apply { color = Color.Blue; secondaryColor = Color(0xFF123456) }
        var copied: String? = null
        val clipboard = object : ClipboardManager {
            override fun getText(): AnnotatedString? = null
            override fun setText(annotatedString: AnnotatedString) { copied = annotatedString.text }
        }
        PaintingPanelSceneTest.Panel(260, 355) {
            StudioTheme(state, painting = true) {
                CompositionLocalProvider(LocalClipboardManager provides clipboard) { StudioOklch(state) }
            }
        }.use { panel ->
            panel.click(Res.string.palette_swap)
            val center = panel.text("#123456").boundsInRoot.center
            panel.click(center.x, center.y)
            assertEquals("#123456", copied)
            assertEquals(Color(0xFF123456), state.color)
            assertEquals(Color.Blue, state.secondaryColor)
        }
    }

    @Test fun gradientToolsLeaveTheDockedAndPopupColorWheelUnchanged() {
        for (popup in listOf(false, true)) {
            val state = StudioState().apply {
                appearance.speed = UiAnimationSpeed.OFF
                colorTab = StudioColorTab.Wheel
                tool = StudioTool.Brush
            }
            val scene = ImageComposeScene(300, 550, coroutineContext = Dispatchers.Unconfined) {
                StudioTheme(state, painting = true) { StudioColorPanel(state, popup = popup) }
            }
            var time = 0L
            fun pixels(): IntArray {
                repeat(3) {
                    Snapshot.sendApplyNotifications()
                    scene.render(time++ * 16_000_000L).close()
                }
                return scene.render(time++ * 16_000_000L).use { frame ->
                    IntArray(frame.width * frame.height).also { frame.toComposeImageBitmap().readPixels(it) }
                }
            }
            try {
                val brush = pixels()
                for (tool in listOf(StudioTool.LinearGradient, StudioTool.RadialGradient)) {
                    state.tool = tool
                    assertTrue(brush.contentEquals(pixels()), "Color wheel moved for $tool, popup=$popup")
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test fun bottomGradientMenuListsTransparencyThenBackgroundThenCustomStops() {
        val state = StudioState().apply {
            tool = StudioTool.LinearGradient
            appearance.speed = UiAnimationSpeed.OFF
        }
        val sources = runBlocking {
            listOf(
                getString(Res.string.gradient_dynamic_fg_trans), getString(Res.string.gradient_dynamic_fg_bg),
                getString(Res.string.gradient_custom_presets),
            )
        }
        PaintingPanelSceneTest.Panel(800, 500) {
            StudioTheme(state, painting = true) { StudioGradientPanel(state) }
        }.use { panel ->
            assertFalse(state.fadeToTransparent)
            panel.click(Res.string.gradient_dynamic_fg_bg)
            val menu = assertNotNull(panel.text(sources.first()).parent)
            val labels = menu.children.sortedBy { it.boundsInRoot.top }.mapNotNull {
                it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
            }
            assertEquals(sources, labels)
            panel.click(Res.string.gradient_dynamic_fg_trans)
            assertTrue(state.fadeToTransparent)
            panel.click(Res.string.gradient_dynamic_fg_trans)
            panel.click(Res.string.gradient_dynamic_fg_bg)
            assertFalse(state.fadeToTransparent)
        }
    }

    @Test fun allThreeHeadersShowTheSamePairAndSwapItIndependentlyOfTheComparisonColor() {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            color = Color.Blue
            secondaryColor = Color.Red
            previousColor = Color.Green
        }
        val label = runBlocking { getString(Res.string.palette_swap) }
        val scene = ImageComposeScene(780, 440, coroutineContext = Dispatchers.Unconfined) {
            StudioTheme(state, painting = true) {
                Row {
                    Box(Modifier.width(260.dp)) { StudioColorPanel(state) }
                    Box(Modifier.width(260.dp)) { StudioQuickColor(state) }
                    Box(Modifier.width(260.dp)) { StudioOklch(state) }
                }
            }
        }
        var time = 0L
        fun render() {
            repeat(3) {
                Snapshot.sendApplyNotifications()
                scene.render(time++ * 16_000_000L).close()
            }
        }
        fun click(center: Offset) {
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                scene.sendPointerEvent(
                    type, center, type = PointerType.Mouse, timeMillis = time * 16,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary,
                )
                render()
            }
        }
        val controls = mutableListOf<Offset>()
        fun visit(node: SemanticsNode) {
            if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) {
                controls += node.boundsInRoot.center
            }
            node.children.forEach(::visit)
        }
        fun checkSwatches() {
            render()
            val pixels = scene.render(time++ * 16_000_000L).use { it.toComposeImageBitmap().toPixelMap() }
            for (center in controls) {
                val x = center.x.toInt()
                val y = center.y.toInt()
                assertEquals(state.color, pixels[x - 8, y - 3], "Foreground at $center")
                assertEquals(state.secondaryColor, pixels[x + 8, y + 3], "Background at $center")
            }
        }
        try {
            render()
            scene.semanticsOwners.forEach { visit(it.rootSemanticsNode) }
            controls.sortBy { it.x }
            assertEquals(3, controls.size)
            checkSwatches()
            state.selectColor(Color.Magenta)
            checkSwatches()
            for (index in controls.indices) {
                val current = state.color
                val secondary = state.secondaryColor
                click(controls[index])
                assertEquals(secondary, state.color)
                assertEquals(current, state.secondaryColor)
                assertEquals(current, state.previousColor)
                checkSwatches()
            }
        } finally {
            scene.close()
        }
    }
}
