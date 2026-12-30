// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.People
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.sin

@Composable
fun SettingsAbout(
    compact: Boolean = false,
    version: String? = null,
    subtitle: String = stringResource(Res.string.settings_about_sub),
    about: AboutData? = null,
    onSponsors: (() -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    val uriHandler = LocalUriHandler.current
    var unopened by remember { mutableStateOf<String?>(null) }
    fun open(link: String) {
        runCatching { uriHandler.openUri(link) }.onFailure { unopened = link }
    }
    var showContributors by remember { mutableStateOf(false) }
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val wave = if (RevoTheme.motion == RevoMotion.Off) {
        null
    } else {
        rememberInfiniteTransition(label = "artHeader").animateFloat(
            initialValue = 0f,
            targetValue = 6.28318f,
            animationSpec = infiniteRepeatable(tween(10000, easing = LinearEasing)),
            label = "phase",
        )
    }

    // 保留关于页的画布波纹，关闭动效时显示静态画面
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 110.dp else 135.dp)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.dialog))
            .background(colors.panel),
    ) {
        // Painterly fluid acrylic & watercolor waves
        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
            if (size.isEmpty()) return@ComposeCanvas
            val phase = wave?.value ?: 0f
            val w = size.width
            val h = size.height

            // Ambient glow
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        colors.accent.copy(alpha = 0.15f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.8f, h * 0.35f),
                    radius = w * 0.6f,
                ),
                center = Offset(w * 0.8f, h * 0.35f),
                radius = w * 0.6f,
            )

            // Wave Layer 1
            val p1 = Path().apply {
                moveTo(0f, h * 0.5f)
                for (x in 0..w.toInt() step 15) {
                    val y = h * 0.55f + sin((x / w * 4f) + phase) * 16.dp.toPx()
                    lineTo(x.toFloat(), y)
                }
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = p1,
                brush = Brush.horizontalGradient(
                    listOf(
                        colors.accent.copy(alpha = 0.10f),
                        colors.accent.copy(alpha = 0.22f),
                        colors.panel.copy(alpha = 0.1f),
                    )
                ),
            )

            // Wave Layer 2
            val p2 = Path().apply {
                moveTo(0f, h * 0.68f)
                for (x in 0..w.toInt() step 15) {
                    val y = h * 0.70f + sin((x / w * 5f) - phase * 0.8f) * 12.dp.toPx()
                    lineTo(x.toFloat(), y)
                }
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = p2,
                brush = Brush.horizontalGradient(
                    listOf(
                        colors.panel.copy(alpha = 0.2f),
                        colors.accent.copy(alpha = 0.18f),
                        colors.accent.copy(alpha = 0.06f),
                    )
                ),
            )
        }

        // Banner Title & Subtitle
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (compact) 18.dp else 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_reverie_logo),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(if (compact) 36.dp else 44.dp),
            )
            Column(
                verticalArrangement = Arrangement.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "ReveriePaint",
                        color = colors.text,
                        fontSize = if (compact) 22.sp else 28.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    )
                    if (version != null) RevoBadge(text = version, dense = true)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = colors.subText,
                    fontSize = if (compact) 11.sp else 13.sp,
                    fontWeight = FontWeight.Normal,
                )
            }
        }
    }

    SettingsSection(stringResource(Res.string.settings_group_project_community))
    val website = stringResource(Res.string.settings_website)
    val contributors = stringResource(Res.string.settings_contributors)
    val sponsors = stringResource(Res.string.settings_sponsors)
    RevoSettingGroup {
        settingsRow(website, highlight == website) { title ->
            RevoSettingNavigation(
                title = title,
                summary = stringResource(Res.string.settings_website_sub),
                icon = { Icon(Icons.Rounded.Language, null) },
                onClick = { open(PROJECT_URL) },
            )
        }
        if (about != null) settingsRow(contributors, highlight == contributors) { title ->
            RevoSettingNavigation(
                title = title,
                summary = stringResource(Res.string.settings_contributors_sub),
                icon = { Icon(Icons.Rounded.People, null) },
                onClick = { showContributors = true },
            )
        }
        if (onSponsors != null || about != null) settingsRow(sponsors, highlight == sponsors) { title ->
            RevoSettingNavigation(
                title = title,
                summary = stringResource(Res.string.settings_sponsors_sub),
                icon = { Icon(Icons.Rounded.Favorite, null) },
                onClick = onSponsors ?: { open(SUPPORT_URL) },
            )
        }
    }
    if (showContributors && about != null) ContributorsDialog(about, ::open) { showContributors = false }
    unopened?.let { link -> UnavailableAboutLink(link) { unopened = null } }
}

@Composable
internal fun UnavailableAboutLink(link: String, dismiss: () -> Unit) {
    val colors = RevoTheme.colors
    RevoDialogSurface(onDismissRequest = dismiss) {
        Text(stringResource(Res.string.about_link_unavailable), color = colors.text)
        Spacer(Modifier.height(10.dp))
        SelectionContainer { Text(link, color = colors.accent) }
        RevoTextButton(onClick = dismiss, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(Res.string.common_close))
        }
    }
}
