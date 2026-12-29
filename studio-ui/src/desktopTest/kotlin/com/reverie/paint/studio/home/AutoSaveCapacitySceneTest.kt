// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import com.reverie.paint.model.SnapshotLimits
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class AutoSaveCapacitySceneTest {
    @Test fun menuUsesTheSameLimitsAsSettingsAndDoesNotCountOtherSessionsAgainstThem() {
        var limit by mutableIntStateOf(SnapshotLimits.DEFAULT)
        var local = ""
        var mixed = ""
        var empty = ""
        var hasSnapshots by mutableStateOf(false)
        var requests = 0
        val scene = ImageComposeScene(600, 560) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                Column {
                    AutoSaveHistoryActions(
                        homePalette(), RoundedCornerShape(RevoTheme.corners.sm), limit,
                        onSelectCount = { limit = it }, hasSnapshots = hasSnapshots, onClear = { requests++ },
                    )
                    local = snapshotHistorySummary(2, limit, "1.2", false)
                    mixed = snapshotHistorySummary(35, limit, "31.4", true)
                    empty = snapshotHistorySummary(0, limit, "0.0", false)
                }
            }
        }
        var frame = 0L
        fun settle() = repeat(6) {
            Snapshot.sendApplyNotifications()
            scene.render(++frame * 50_000_000L).close()
        }
        fun node(label: String): SemanticsNode? {
            fun visit(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
                return node.children.firstNotNullOfOrNull(::visit)
            }
            return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
        }
        fun click(label: String) {
            val action = generateSequence(assertNotNull(node(label), label)) { it.parent }
                .firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(action())
            settle()
        }
        try {
            settle()
            runBlocking {
                assertEquals(getString(Res.string.settings_auto_save_history_sub), empty)
                val clear = getString(Res.string.auto_save_clear_all)
                assertNull(node(clear))
                hasSnapshots = true
                settle()
                click(clear)
                assertEquals(1, requests)
                for (n in SnapshotLimits.choices) {
                    click(getString(Res.string.auto_save_capacity_pill, limit))
                    val unit = if (n == SnapshotLimits.DEFAULT) Res.string.settings_snapshot_count_default
                        else Res.string.settings_snapshot_count_unit
                    click(getString(unit, n))
                    assertEquals(n, limit)
                    assertNotNull(node(getString(Res.string.auto_save_capacity_pill, n)))
                    assertTrue(local.contains("2 / $n") && local.contains("1.2"), local)
                    assertEquals(getString(Res.string.auto_save_history_stats, 35, "31.4"), mixed)
                }
                assertEquals(1, requests)
                hasSnapshots = false
                settle()
                assertNull(node(clear))
                assertNotNull(node(getString(Res.string.auto_save_capacity_pill, limit)))
            }
        } finally {
            scene.close()
        }
    }
}
