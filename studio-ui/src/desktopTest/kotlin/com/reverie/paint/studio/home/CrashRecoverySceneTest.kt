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
class CrashRecoverySceneTest {
    @Test fun promptShowsTheDraftDetailsAndKeepsRestoreSeparateFromDeferring() {
        val modified = 1_720_000_000_000L
        var restored = 0
        var deferred = 0
        val scene = ImageComposeScene(436, 520) {
            RevoTheme {
                CrashRecoveryContent(
                    "Garden", modified, 1_572_864, homePalette(), RoundedCornerShape(RevoTheme.corners.md),
                    onRestore = { restored++ }, onDismiss = { deferred++ },
                )
            }
        }
        fun node(text: String): SemanticsNode {
            fun find(node: SemanticsNode): SemanticsNode? =
                if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) node
                else node.children.firstNotNullOfOrNull(::find)
            return assertNotNull(scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }, text)
        }
        fun button(text: String) = generateSequence(node(text)) { it.parent }
            .first { SemanticsActions.OnClick in it.config }
        try {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                scene.render((it + 1) * 16_000_000L).close()
            }
            runBlocking {
                node(getString(Res.string.crash_recovery_title))
                node("Garden")
                node(getString(Res.string.crash_recovery_time_prefix, galleryDate(modified)))
                val size = String.format(Locale.getDefault(), "%.1f MB", 1.5)
                node(getString(Res.string.crash_recovery_size_prefix, size))
                val later = button(getString(Res.string.crash_recovery_dismiss))
                val restore = button(getString(Res.string.crash_recovery_confirm))
                assertTrue(later.boundsInRoot.right < restore.boundsInRoot.left)
                assertTrue(later.config[SemanticsActions.OnClick].action!!())
                assertEquals(1, deferred)
                assertEquals(0, restored)
                assertTrue(restore.config[SemanticsActions.OnClick].action!!())
                assertEquals(1, restored)
                assertEquals(1, deferred)
            }
        } finally {
            scene.close()
        }
    }
}
