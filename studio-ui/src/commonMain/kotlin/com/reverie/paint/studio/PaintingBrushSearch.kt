// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Search localized names as well as the stable preset and category names used by the engine. */
fun matchesBrushQuery(
    presetName: String,
    presetGroup: String,
    query: String,
    groupDisplayName: String = presetGroup,
    translatedName: String? = null,
): Boolean {
    val q = query.trim()
    return q.isEmpty() || presetName.contains(q, ignoreCase = true) ||
        translatedName?.contains(q, ignoreCase = true) == true ||
        presetGroup.contains(q, ignoreCase = true) ||
        groupDisplayName.contains(q, ignoreCase = true)
}

@Composable
fun PaintingBrushSearchButton(description: String, open: () -> Unit) {
    val colors = RevoTheme.colors
    Box(
        Modifier.size(28.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .background(colors.panelHi.copy(alpha = .5f)).clickable(onClick = open),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(Res.drawable.ic_search), description, Modifier.size(15.dp), colors.subText)
    }
}

@Composable
fun RowScope.PaintingBrushSearch(
    query: String,
    onChange: (String) -> Unit,
    onCancel: () -> Unit,
    placeholder: String,
    clearLabel: String,
    cancelLabel: String,
    fieldModifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    Row(
        Modifier.weight(1f).height(34.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .background(colors.panelHi.copy(alpha = .6f)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(Res.drawable.ic_search), null, Modifier.size(14.dp), colors.subText)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    placeholder, color = colors.subText.copy(alpha = .6f),
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 12.sp),
                cursorBrush = SolidColor(colors.accent),
                modifier = fieldModifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown || it.key != Key.Escape) false else {
                        onCancel()
                        true
                    }
                },
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(20.dp).clip(CircleShape).clickable {
                    onChange("")
                    focus.requestFocus()
                },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(Res.drawable.ic_x), clearLabel, Modifier.size(12.dp), colors.subText)
            }
        }
    }
    Spacer(Modifier.width(6.dp))
    Text(
        cancelLabel, color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            .clickable(onClick = onCancel).padding(horizontal = 4.dp, vertical = 6.dp),
    )
}

@Composable
fun PaintingBrushSearchEmpty(title: String, detail: String, searchAll: (() -> Unit)?) {
    val colors = RevoTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(painterResource(Res.drawable.ic_search), null, Modifier.size(36.dp), colors.subText.copy(alpha = .35f))
        Spacer(Modifier.height(8.dp))
        Text(title, color = colors.subText, fontSize = 13.sp)
        if (searchAll != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                detail, color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(colors.accent.copy(alpha = .12f)).clickable(onClick = searchAll)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        } else {
            Spacer(Modifier.height(4.dp))
            Text(detail, color = colors.subText.copy(alpha = .6f), fontSize = 11.sp)
        }
    }
}
