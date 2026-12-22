// SPDX-License-Identifier: GPL-3.0-or-later
package top.reverienook.revo.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.painting.floatingPanelTransition
import com.reverie.paint.ui.theme.Motion

/** Maven alpha01 复用绘画页浮窗过渡，内容跟随玻璃层等比缩放 */
@Composable
internal fun RevoPanelTransition(
    collapsed: Boolean,
    modifier: Modifier,
    collapsedContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
        Box(modifier) {
            if (collapsed) collapsedContent() else content()
        }
        return
    }

    var bounds by remember { mutableStateOf(IntSize.Zero) }
    AnimatedContent(
        targetState = collapsed,
        modifier = modifier.onSizeChanged { bounds = it },
        transitionSpec = { floatingPanelTransition(SizeTransform(clip = false) { _, _ -> Motion.enterSpring() }) },
        contentAlignment = Alignment.Center,
        label = "quickColorCollapse",
    ) { compact ->
        if (compact) {
            collapsedContent()
        } else {
            Box(Modifier.graphicsLayer {
                val frame = bounds
                if (frame.width > 0 && frame.height > 0 && size.width > 0f && size.height > 0f) {
                    val scale = minOf(1f, frame.width / size.width, frame.height / size.height)
                    scaleX = scale
                    scaleY = scale
                }
            }) { content() }
        }
    }
}
