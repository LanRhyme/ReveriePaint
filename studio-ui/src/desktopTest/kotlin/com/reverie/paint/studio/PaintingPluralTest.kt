// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.allPluralStringResources
import java.util.Locale
import kotlin.test.*

class PaintingPluralTest {
    @Test fun everySharedCounterCanRenderInCatLanguage() {
        val original = Locale.getDefault()
        val display = Locale.getDefault(Locale.Category.DISPLAY)
        val format = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.forLanguageTag("cat"))
            val labels = mutableMapOf<String, String>()
            val scene = ImageComposeScene(80, 80) {
                for ((name, counter) in Res.allPluralStringResources) {
                    labels[name] = paintingPlural(counter, 3, 3, 7, "1.5")
                }
            }
            try {
                repeat(4) {
                    Snapshot.sendApplyNotifications()
                    scene.render(it * 16_000_000L).close()
                }
                assertEquals("3 轴镜像 (7 瓣)", labels["guide_symmetry_rays_mirrored_format"])
                assertEquals("3 段", labels["selection_count_segments"])
                assertEquals("3 DPI · 7层", labels["create_preset_stat_format"])
                assertEquals("共 3 / 7 个快照 · 占用 1.5 MB", labels["auto_save_history_stats_with_limit"])
                for ((key, label) in labels) {
                    assertTrue("3" in label && "%1" !in label && "%2" !in label && "%3" !in label, key)
                }
            } finally {
                scene.close()
            }
        } finally {
            Locale.setDefault(original)
            Locale.setDefault(Locale.Category.DISPLAY, display)
            Locale.setDefault(Locale.Category.FORMAT, format)
        }
    }
}
