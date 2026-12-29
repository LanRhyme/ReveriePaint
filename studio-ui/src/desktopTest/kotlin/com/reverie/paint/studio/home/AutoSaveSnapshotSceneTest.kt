// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoTheme
import java.util.Locale
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class AutoSaveSnapshotSceneTest {
    @Test fun historyShowsCountsAndOnlyOffersDeleteWhenTheHostProvidesIt() {
        for (canDelete in listOf(false, true)) {
            var restored = 0
            var deleted = 0
            val timestamp = 1_750_000_000_000L
            val scene = ImageComposeScene(556, 112) {
                RevoTheme {
                    AutoSaveSnapshotCard(
                        "Garden", timestamp, 1_572_864, 123, 5, null, canDelete, homePalette(),
                        RoundedCornerShape(RevoTheme.corners.lg), RoundedCornerShape(RevoTheme.corners.md),
                        RoundedCornerShape(RevoTheme.corners.xs), onRestore = { restored++ },
                        onDelete = if (canDelete) ({ deleted++ }) else null,
                    )
                }
            }
            fun find(text: String): SemanticsNode? {
                fun visit(node: SemanticsNode): SemanticsNode? {
                    val config = node.config
                    if (config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true
                    ) return node
                    return node.children.firstNotNullOfOrNull(::visit)
                }
                return scene.semanticsOwners.firstNotNullOfOrNull { visit(it.rootSemanticsNode) }
            }
            fun click(node: SemanticsNode) {
                val action = generateSequence(node) { it.parent }
                    .firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                assertTrue(action())
            }
            try {
                repeat(4) {
                    Snapshot.sendApplyNotifications()
                    scene.render((it + 1) * 16_000_000L).close()
                }
                runBlocking {
                    val size = String.format(Locale.getDefault(), "%.1f MB", 1.5)
                    assertNotNull(find(getString(Res.string.auto_save_snapshot_meta, 123, 5, size)))
                    assertNotNull(find(galleryDate(timestamp)))
                    assertEquals(canDelete, find(getString(Res.string.auto_save_badge_emergency)) != null)
                    click(assertNotNull(find(getString(Res.string.auto_save_restore_action))))
                    assertEquals(1, restored)
                    assertEquals(0, deleted)
                    val delete = find(getString(Res.string.auto_save_delete_action))
                    if (canDelete) {
                        click(assertNotNull(delete))
                        assertEquals(1, deleted)
                        assertEquals(1, restored)
                    } else assertNull(delete)
                }
            } finally {
                scene.close()
            }
        }
    }
}
