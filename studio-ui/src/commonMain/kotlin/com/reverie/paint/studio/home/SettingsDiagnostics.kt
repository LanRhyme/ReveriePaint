/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import top.reverienook.revo.ui.revoDialogSurface

@Composable
fun DiagnosticsPreview(
    report: String?,
    onDismiss: () -> Unit,
    save: (String) -> Unit,
    secondary: (String) -> Unit,
    description: String = stringResource(Res.string.diagnostics_dialog_desc),
    saveLabel: String = stringResource(Res.string.diagnostics_save_downloads_btn),
    secondaryLabel: String = stringResource(Res.string.diagnostics_share_btn),
) {
    val colors = RevoTheme.colors
    var showFullLog by remember(report) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 580.dp)
                .heightIn(max = 700.dp)
                .fillMaxWidth()
                .revoDialogSurface(
                    containerColor = colors.panel,
                )
                .padding(22.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 顶部标题栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Article,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.diagnostics_dialog_title),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.text,
                        )
                        Text(
                            text = description,
                            fontSize = 12.sp,
                            color = colors.subText,
                            lineHeight = 16.sp,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(colors.panelHi.copy(alpha = 0.5f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(Res.string.common_cancel),
                            tint = colors.icon,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                if (report == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(32.dp),
                                color = colors.accent,
                                strokeWidth = 3.dp,
                            )
                            Text(
                                text = stringResource(Res.string.diagnostics_dialog_generating),
                                fontSize = 13.sp,
                                color = colors.subText,
                            )
                        }
                    }
                } else {
                    val content = report
                    val lineCount = remember(content) { content.lines().size }

                    // 日志内容预览区域
                    val logBoxShape = RevoSmoothCornerShape(RevoTheme.corners.md)
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .clip(logBoxShape)
                            .background(colors.panelHi.copy(alpha = 0.35f))
                            .border(1.dp, colors.hairline, logBoxShape)
                            .padding(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(Res.string.diagnostics_line_count, lineCount),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text,
                            )
                            if (lineCount > 50) Text(
                                text = stringResource(
                                    if (showFullLog) Res.string.diagnostics_summary_only
                                    else Res.string.diagnostics_expand_full,
                                ),
                                fontSize = 12.sp,
                                color = colors.accent,
                                modifier = Modifier
                                    .clickable { showFullLog = !showFullLog }
                                    .padding(4.dp),
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        val scrollState = rememberScrollState()
                        val horizScrollState = rememberScrollState()
                        val omitted = stringResource(
                            Res.string.diagnostics_omitted_lines, (lineCount - 50).coerceAtLeast(0),
                        )
                        val displayContent = remember(content, showFullLog, omitted) {
                            val lines = content.lines()
                            if (showFullLog || lines.size <= 50) {
                                content
                            } else {
                                val head = lines.take(25).joinToString("\n")
                                val tail = lines.takeLast(25).joinToString("\n")
                                "$head\n\n$omitted\n\n$tail"
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 140.dp, max = if (showFullLog) 360.dp else 220.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(scrollState)
                                    .horizontalScroll(horizScrollState),
                            ) {
                                Text(
                                    text = displayContent,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = colors.subText,
                                    lineHeight = 15.sp,
                                )
                            }
                            RevoTopRightScrollIndicator(
                                scrollState = scrollState, topPadding = 4.dp, endPadding = 2.dp,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RevoTextButton(
                            onClick = { save(content) }, modifier = Modifier.weight(1f), contentColor = colors.text,
                        ) { Text(saveLabel, fontSize = 13.sp) }
                        RevoTextButton(
                            onClick = { secondary(content) }, modifier = Modifier.weight(1f),
                            contentColor = colors.accent,
                        ) { Text(secondaryLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}
