// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import java.util.Locale

@Composable
fun CrashRecoveryContent(
    displayName: String,
    modifiedMillis: Long,
    sizeBytes: Long,
    colors: HomePalette,
    draftShape: Shape,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = Locale.getDefault()
    val formattedTime = remember(modifiedMillis, locale) { galleryDate(modifiedMillis, compact = false) }
    val sizeText = remember(sizeBytes, locale) { String.format(locale, "%.1f MB", sizeBytes / (1024.0 * 1024.0)) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = stringResource(Res.string.crash_recovery_title),
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(Res.string.crash_recovery_badge),
                    color = colors.accent,
                    fontSize = 12.sp,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = stringResource(Res.string.crash_recovery_desc),
            color = colors.subText,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )

        Spacer(Modifier.height(14.dp))

        // 草稿卡片
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(draftShape)
                .background(colors.panelHi)
                .padding(14.dp),
        ) {
            Text(
                text = displayName,
                color = colors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(Res.string.crash_recovery_time_prefix, formattedTime),
                color = colors.subText,
                fontSize = 12.sp,
            )
            Text(
                text = stringResource(Res.string.crash_recovery_size_prefix, sizeText),
                color = colors.subText,
                fontSize = 12.sp,
            )
        }

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RevoTextButton(onClick = onDismiss, primary = false, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.crash_recovery_dismiss))
            }
            RevoTextButton(onClick = onRestore, primary = true, modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.crash_recovery_confirm))
            }
        }
    }
}
