// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator

/** One navigation rail, tab transition and parameter viewport for both hosts. */
@Composable
fun PaintingBrushEditorLayout(
    tabs: List<StudioTab>,
    selectedTab: StudioTab,
    select: (StudioTab) -> Unit,
    isWideScreen: Boolean,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
    scratchpad: (@Composable (Boolean, Modifier) -> Unit)? = null,
    content: @Composable (StudioTab) -> Unit,
) {
    val motion = RevoTheme.motion
    val colors = RevoTheme.colors
    val divider = colors.text.copy(alpha = 0.06f)

    @Composable
    fun ParameterCards(modifier: Modifier) {
        val paramScroll = rememberScrollState()
        Box(modifier = modifier) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(paramScroll)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                header()
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        if (motion == RevoMotion.Off) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            val forward = targetState.ordinal >= initialState.ordinal
                            (fadeIn(motion.enterSpring()) + slideInHorizontally(motion.enterSpring()) {
                                if (forward) it / 8 else -it / 8
                            }).togetherWith(
                                fadeOut(motion.exitTween(100)) + slideOutHorizontally(motion.exitTween(110)) {
                                    if (forward) -it / 8 else it / 8
                                },
                            )
                        }
                    },
                    label = "studioTabAnim",
                ) { tab ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        content(tab)
                    }
                }
            }
            RevoTopRightScrollIndicator(
                scrollState = paramScroll,
                topPadding = 8.dp,
                endPadding = 4.dp,
                minOverflowRatio = 0.75f,
                minOverflowDp = 180.dp,
            )
        }
    }

    if (isWideScreen) {
        Row(modifier) {
            Row(Modifier.weight(1.22f).fillMaxHeight()) {
                PaintingBrushNavigation(tabs, selectedTab, select, vertical = true)
                Box(Modifier.width(0.8.dp).fillMaxHeight().background(divider))
                ParameterCards(Modifier.weight(1f).fillMaxHeight().background(colors.bg))
            }
            if (scratchpad != null) {
                Box(Modifier.width(0.8.dp).fillMaxHeight().background(divider))
                scratchpad(true, Modifier.weight(0.88f).fillMaxHeight().padding(8.dp))
            }
        }
    } else {
        Column(modifier) {
            PaintingBrushNavigation(tabs, selectedTab, select, vertical = false)
            Box(Modifier.fillMaxWidth().height(0.8.dp).background(divider))
            if (scratchpad != null) {
                scratchpad(false, Modifier.fillMaxWidth())
                Box(Modifier.fillMaxWidth().height(0.8.dp).background(divider))
            }
            ParameterCards(Modifier.fillMaxWidth().weight(1f))
        }
    }
}
