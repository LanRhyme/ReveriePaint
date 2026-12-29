// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio.home

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.LineHeightStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState

/** Compare the same settings labels across hosts without changing installed fonts or user preferences. */
object SettingsTextMetricsProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        val state = StudioState().apply {
            appearance.speed = UiAnimationSpeed.OFF
            speedPressure = true
        }
        for (trim in listOf(null, LineHeightStyle.Trim.None)) {
            val scene = ImageComposeScene(950, 2200) {
                StudioTheme(state) {
                    val base = LocalTextStyle.current
                    val style = if (trim == null) base else base.copy(
                        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, trim),
                    )
                    CompositionLocalProvider(LocalTextStyle provides style) {
                        HomeSettings(state, {}, {}, {}, initialPage = SettingsSubPage.STYLUS)
                    }
                }
            }
            try {
                repeat(6) {
                    Snapshot.sendApplyNotifications()
                    scene.render(it * 16_000_000L).close()
                }
                fun visit(node: SemanticsNode) {
                    val text = node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
                    val layout = mutableListOf<TextLayoutResult>()
                    if (text != null && node.config.getOrNull(SemanticsActions.GetTextLayoutResult)
                            ?.action?.invoke(layout) == true
                    ) {
                        val result = layout.first()
                        val pos = node.positionInRoot
                        val style = result.layoutInput.style
                        println(listOf(
                            if (trim == null) "system" else "untrimmed",
                            pos.x, pos.y, result.size.width, result.size.height, result.firstBaseline, result.lineCount,
                            style.fontSize, style.lineHeight, text.replace('\n', ' '),
                        ).joinToString("\t"))
                    }
                    node.children.forEach(::visit)
                }
                scene.semanticsOwners.forEach { visit(it.unmergedRootSemanticsNode) }
            } finally {
                scene.close()
            }
        }
    }
}
