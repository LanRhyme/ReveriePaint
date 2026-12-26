// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.workspace.Workspace
import kotlin.test.*

class StudioLayoutsSceneTest {
    private class Host(locked: Boolean) : AutoCloseable {
        var workspace by mutableStateOf(Workspace.default().copy(locked = locked))
        var exported: Workspace? = null
        val events = mutableListOf<String>()
        private var open by mutableStateOf(true)
        private var time = 0L
        private val scene = ImageComposeScene(1200, 800) {
            if (open) {
                StudioLayouts(
                    workspace,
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

        fun click(control: SemanticsNode) {
            assertFalse(SemanticsProperties.Disabled in control.config)
            assertTrue(control.config[SemanticsActions.OnClick].action?.invoke() == true)
            render()
        }

        override fun close() = scene.close()
    }

    @Test fun lockedLayoutCanBeExportedButNotReplaced() = Host(locked = true).use { host ->
        with(host) {
            val presets = controls(Role.RadioButton)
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
            click(controls(Role.Switch).single())
            assertFalse(workspace.locked)
            click(controls(Role.RadioButton)[StudioLayoutPreset.CanvasFirst.ordinal])
            assertEquals(Workspace.default(), workspace)
            click(controls(Role.Button).last())
            assertEquals(StudioLayoutPreset.CanvasFirst.create(1200f, 800f), workspace)
            assertEquals(listOf("change", "dismiss", "change"), events)
        }
    }

    @Test fun importingDiscardsTheDraftAndHandsOffToTheHost() = Host(locked = false).use { host ->
        with(host) {
            click(controls(Role.RadioButton)[StudioLayoutPreset.Floating.ordinal])
            click(controls(Role.Button).first())
            assertEquals(Workspace.default(), workspace)
            assertEquals(listOf("dismiss", "import"), events)
        }
    }
}
