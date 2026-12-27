// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.model.workspace.WorkspaceMode
import kotlin.test.*

class StudioLayoutsSceneTest {
    private class Host(locked: Boolean, width: Int = 1200, height: Int = 800) : AutoCloseable {
        var workspace by mutableStateOf(Workspace.default().copy(locked = locked))
        var style by mutableStateOf(StudioLayoutStyle())
        var exported: Workspace? = null
        val events = mutableListOf<String>()
        private var open by mutableStateOf(true)
        private var time = 0L
        private val scene = ImageComposeScene(width, height) {
            if (open) {
                StudioLayouts(
                    workspace,
                    style = style,
                    onStyleChange = { style = it; events += "style" },
                    onWorkspaceChange = { workspace = it; events += "change" },
                    onImport = { events += "import" },
                    onExport = { exported = it; events += "export" },
                    onDismiss = { open = false; events += "dismiss" },
                )
            }
        }

        init { render() }

        private fun render() {
            repeat(2) {
                Snapshot.sendApplyNotifications()
                time += 16_000_000
                scene.render(time).close()
            }
        }

        fun controls(role: Role): List<SemanticsNode> {
            val result = mutableListOf<SemanticsNode>()
            fun visit(node: SemanticsNode) {
                if (node.config.getOrNull(SemanticsProperties.Role) == role) result += node
                node.children.forEach(::visit)
            }
            scene.semanticsOwners.forEach { visit(it.rootSemanticsNode) }
            return result
        }

        fun presets() = controls(Role.RadioButton).drop(WorkspaceMode.entries.size)

        fun click(control: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in control.config)
            assertTrue(control.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        override fun close() = scene.close()
    }

    @Test fun shortWindowKeepsApplyAndCloseVisibleWhenSwitchingModes() {
        for (mode in WorkspaceMode.entries) {
            Host(locked = false, width = 800, height = 540).use { host ->
                with(host) {
                    click(controls(Role.RadioButton)[mode.ordinal])
                    for (button in controls(Role.Button).takeLast(2)) {
                        val visible = button.boundsInRoot
                        assertTrue(visible.height >= 32f, "$mode: $visible")
                        assertTrue(visible.width >= 40f, "$mode: $visible")
                    }
                }
            }
        }
    }

    @Test fun lockedLayoutCanBeExportedButNotReplaced() = Host(locked = true).use { host ->
        with(host) {
            val presets = presets()
            assertEquals(4, presets.size)
            assertTrue(presets.all { SemanticsProperties.Disabled in it.config })
            val (read, write, _, apply) = controls(Role.Button)
            assertTrue(SemanticsProperties.Disabled in read.config)
            assertTrue(SemanticsProperties.Disabled in apply.config)
            click(write)
            assertEquals(workspace, exported)
            assertEquals(listOf("dismiss", "export"), events)
        }
    }

    @Test fun unlockingAllowsPreviewingThenApplyingAPreset() = Host(locked = true).use { host ->
        with(host) {
            click(controls(Role.Switch).last())
            assertFalse(workspace.locked)
            click(presets()[StudioLayoutPreset.CanvasFirst.ordinal])
            assertEquals(Workspace.default(), workspace)
            click(controls(Role.Button).last())
            assertEquals(StudioLayoutPreset.CanvasFirst.create(1200f, 800f), workspace)
            assertEquals(listOf("change", "dismiss", "change"), events)
        }
    }

    @Test fun switchingModesKeepsTheLockedStudioAndDoesNotApplyUntilConfirmed() = Host(locked = true).use {
        with(it) {
            val original = workspace
            click(controls(Role.RadioButton)[WorkspaceMode.ATTACHED.ordinal])
            assertTrue(presets().isEmpty())
            click(controls(Role.Switch).last())
            assertEquals(StudioLayoutStyle(), style)
            click(controls(Role.Button).last())
            assertEquals(StudioLayoutStyle(WorkspaceMode.ATTACHED, leftHand = true), style)
            assertEquals(original, workspace)
            assertEquals(listOf("dismiss", "style"), events)
        }
    }

    @Test fun panelPinningIsOptInAndOnlyAppliesToCanvasLayouts() {
        for (mode in listOf(WorkspaceMode.ATTACHED, WorkspaceMode.FLOATING)) {
            Host(locked = false).use { host ->
                with(host) {
                    click(controls(Role.RadioButton)[mode.ordinal])
                    click(controls(Role.Switch)[1])
                    assertFalse(style.panelPinning)
                    click(controls(Role.Button).last())
                    assertTrue(style.panelPinning)
                    assertEquals(mode, style.mode)
                }
            }
        }
    }

    @Test fun cancellingFloatingModeKeepsCurrentStyleAndWorkspace() = Host(locked = false).use {
        with(it) {
            click(controls(Role.RadioButton)[WorkspaceMode.FLOATING.ordinal])
            click(controls(Role.Button).takeLast(2).first())
            assertEquals(StudioLayoutStyle(), style)
            assertEquals(Workspace.default(), workspace)
            assertEquals(listOf("dismiss"), events)
        }
    }

    @Test fun importingDiscardsTheDraftAndHandsOffToTheHost() = Host(locked = false).use { host ->
        with(host) {
            click(presets()[StudioLayoutPreset.Floating.ordinal])
            click(controls(Role.Button).first())
            assertEquals(Workspace.default(), workspace)
            assertEquals(listOf("dismiss", "import"), events)
        }
    }
}
