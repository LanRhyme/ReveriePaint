// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import com.reverie.paint.model.HomeShaderPreset
import com.reverie.paint.studio.home.HomeShaderFrame
import com.reverie.paint.studio.home.StudioAppearance
import com.reverie.paint.studio.home.source
import org.jetbrains.skia.RuntimeEffect
import java.util.Properties
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class DesktopHomeShaderTest {
    @Test fun eachSharedProgramCompilesAndAnimatesInASkiaScene() {
        for (preset in HomeShaderPreset.entries) {
            RuntimeEffect.makeForShader(preset.source).close()
            var t by mutableFloatStateOf(2f)
            val scene = ImageComposeScene(400, 240) {
                DesktopShaderCanvas(HomeShaderFrame(preset, { t }, Color.DarkGray, 1f, Color(0xffff6666), true, false))
            }
            try {
                fun render(time: Long): ByteArray {
                    Snapshot.sendApplyNotifications()
                    return scene.render(time).use { image -> image.encodeToData()!!.use { it.bytes } }
                }
                val initial = render(0L)
                t += 2.3f
                assertFalse(initial.contentEquals(render(32_000_000L)), preset.key)
            } finally {
                scene.close()
            }
        }
    }

    @Test fun appearanceUsesAndroidKeysAndKeepsTheFocusedArtworkTransient() {
        val props = Properties()
        props.storeAppearance(StudioAppearance().apply {
            homeShaderPreset = HomeShaderPreset.SILK_VEIL
            homeShaderFollowArtwork = true
            homeHeroKey = "PrivateIdentity"
            homeShaderUserForced = true
            blurBackground = false
        })
        assertEquals("SOFT_STARDUST", props.getProperty("home_shader_preset"))
        assertFalse(props.containsValue("PrivateIdentity"))
        val restored = StudioAppearance()
        props.restoreAppearance(restored)
        assertEquals(HomeShaderPreset.SILK_VEIL, restored.homeShaderPreset)
        assertTrue(restored.homeShaderFollowArtwork)
        assertTrue(restored.homeShaderUserForced)
        assertFalse(restored.blurBackground)
        props.setProperty("home_shader_enabled", "false")
        props.setProperty("home_shader_preset", "invalid")
        props.restoreAppearance(restored)
        assertFalse(restored.homeShaderEnabled)
        assertFalse(restored.homeShaderUserForced)
        assertEquals(HomeShaderPreset.WATERCOLOR_AURORA, restored.homeShaderPreset)
    }
}
