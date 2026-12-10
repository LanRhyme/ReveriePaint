/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.BuildConfig
import com.reverie.paint.R
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.liquidHighlight
import com.reverie.paint.ui.components.pressGrow
import com.reverie.paint.ui.theme.Theme

private const val GITHUB_REPO_URL = "https://github.com/LanRhyme/ReveriePaint"

/**
 * 版本更新后的 GitHub Star 引导轻量弹窗。
 */
@Composable
fun StarPromptDialog(
    onStarClick: () -> Unit,
    onNextTime: () -> Unit,
    onNever: () -> Unit,
) {
    val colors = Theme.current
    val uriHandler = LocalUriHandler.current
    val primaryInteraction = remember { MutableInteractionSource() }

    ReDialogSurface(
        onDismissRequest = onNextTime,
        maxWidth = 380.dp,
        containerColor = colors.panel,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.14f))
                    .border(1.dp, colors.accent.copy(alpha = 0.32f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_star_filled),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(22.dp),
                )
            }

            Spacer(Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(Theme.corners.sm))
                    .background(colors.panelHi)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME}",
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.star_prompt_title),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(10.dp))

            Text(
                text = stringResource(R.string.star_prompt_body),
                color = colors.subText,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(18.dp))

            val btnShape = RoundedCornerShape(Theme.corners.md)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .pressGrow(primaryInteraction, growFraction = 0.03f)
                    .clip(btnShape)
                    .liquidHighlight(primaryInteraction, Color.White, radius = 40.dp)
                    .background(colors.accent)
                    .clickable(interactionSource = primaryInteraction, indication = null) {
                        try {
                            uriHandler.openUri(GITHUB_REPO_URL)
                        } catch (_: Exception) {}
                        onStarClick()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_star_filled),
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.star_prompt_action_github),
                        color = colors.onAccent,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReTextButton(
                    text = stringResource(R.string.star_prompt_next_time),
                    textColor = colors.subText,
                    fontSize = 12.sp,
                    onClick = onNextTime,
                )

                ReTextButton(
                    text = stringResource(R.string.star_prompt_never),
                    textColor = colors.subText.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                    onClick = onNever,
                )
            }
        }
    }
}
