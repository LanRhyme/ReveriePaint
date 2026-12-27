// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import com.reverie.paint.studio.create.CanvasCreationPage
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioCreateSceneTest {
    private data class Created(val area: CanvasArea, val transparent: Boolean, val dpi: Int)

    private class Editor(width: Int = 1320, height: Int = 900, dark: Boolean = false) : AutoCloseable {
        var created: Created? = null
        var cancelled = false
        private var time = 0L
        private var visible by mutableStateOf(true)
        private val state = StudioState()
        var imported = false
        private val scene = ImageComposeScene(width, height, Density(1.5f)) {
            RevoTheme(RevoStyle(dark = dark)) {
                if (visible) CanvasCreationPage(
                    state, 1600, 1100, emptyList(), {}, 8, { _, _ -> 20 },
                    back = { cancelled = true; visible = false },
                    importImage = { imported = true },
                ) { area, transparent, dpi ->
                    created = Created(area, transparent, dpi)
                    visible = false
                }
            }
        }

        init { render(24) }

        fun render(frames: Int = 4) {
            repeat(frames) {
                Snapshot.sendApplyNotifications()
                time += 16
                scene.render(time * 1_000_000).close()
            }
        }

        private fun find(matches: (SemanticsConfiguration) -> Boolean): SemanticsNode {
            fun visit(node: SemanticsNode): SemanticsNode? =
                if (matches(node.config)) node else node.children.firstNotNullOfOrNull(::visit)
            return assertNotNull(
                scene.semanticsOwners.toList().asReversed().firstNotNullOfOrNull { visit(it.rootSemanticsNode) },
            )
        }

        private fun named(label: String) = find {
            SemanticsActions.OnClick in it && (
                it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                    it.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
                )
        }

        fun named(id: StringResource) = named(runBlocking { getString(id) })

        private fun activate(node: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in node.config)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        fun click(id: StringResource) = activate(named(id))

        override fun close() = scene.close()
    }

    @Test fun currentScreenDimensionsAreTheInitialPreset() {
        Editor().use { ui ->
            ui.click(Res.string.create_title)
            assertEquals(Created(CanvasArea(0, 0, 1600, 1100), false, 300), ui.created)
        }
    }

    @Test fun aSharedSystemPresetChangesTheCreatedRaster() {
        Editor(dark = true).use { ui ->
            ui.click(Res.string.create_preset_square_2k)
            ui.click(Res.string.create_title)
            assertEquals(Created(CanvasArea(0, 0, 2048, 2048), false, 300), ui.created)
        }
    }

    @Test fun openingOrLeavingThePageDoesNotCreateADocument() {
        Editor().use { ui ->
            ui.click(Res.string.create_from_image)
            assertTrue(ui.imported)
            ui.click(Res.string.common_back)
            assertTrue(ui.cancelled)
            assertNull(ui.created)
        }
    }

    @Test fun narrowWindowsSwitchBetweenTheListAndTheInspectorWithoutLosingDimensions() {
        Editor(660, 960).use { ui ->
            ui.click(Res.string.create_preset_square_2k)
            ui.click(Res.string.create_adjust)
            ui.click(Res.string.create_title)
            assertEquals(Created(CanvasArea(0, 0, 2048, 2048), false, 300), ui.created)
        }
    }

    @Test fun shortAndNarrowWindowsKeepTheCreateActionVisible() {
        for (width in listOf(480, 1230)) {
            Editor(width, 555).use { ui ->
                val create = ui.named(Res.string.create_title).boundsInRoot
                assertTrue(create.height > 0 && create.bottom <= 555)
                ui.click(Res.string.create_title)
                assertEquals(Created(CanvasArea(0, 0, 1600, 1100), false, 300), ui.created)
            }
        }
    }
}
