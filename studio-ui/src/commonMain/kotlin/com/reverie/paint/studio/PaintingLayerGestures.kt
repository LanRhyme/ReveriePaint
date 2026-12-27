// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Select immediately. Delay only the detail page so a second tap can rename the row. */
@Composable
fun Modifier.layerNameGesture(
    id: Long, selected: Boolean, click: () -> Unit, rename: () -> Unit,
): Modifier = key(id) {
    val scope = rememberCoroutineScope()
    val latestClick by rememberUpdatedState(click)
    var pending by remember { mutableStateOf<Job?>(null) }
    clip(RevoSmoothCornerShape(RevoTheme.corners.xs)).clickable(interactionSource = null, indication = null) {
        if (pending?.isActive == true) {
            pending?.cancel()
            pending = null
            rename()
        } else {
            if (!selected) latestClick()
            pending = scope.launch {
                delay(260L)
                if (selected) latestClick()
            }
        }
    }
}

@Composable
fun PaintingLayerVisibility(
    visible: Boolean,
    effectiveVisible: Boolean,
    enabled: Boolean = true,
    panel: Color = RevoTheme.colors.panel,
    icon: Color = RevoTheme.colors.icon,
    subText: Color = RevoTheme.colors.subText,
    toggle: () -> Unit,
) {
    Box(
        modifier = Modifier.width(32.dp).fillMaxHeight()
            .background(if (visible) Color.Transparent else panel.copy(alpha = .35f))
            .clickable(enabled = enabled, interactionSource = null, indication = null, onClick = toggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (visible) Res.drawable.ic_eye else Res.drawable.ic_eye_off),
            stringResource(
                if (visible && !effectiveVisible) Res.string.layer_hidden_by_group else Res.string.layer_visibility,
            ),
            tint = when {
                !effectiveVisible -> subText.copy(alpha = .30f)
                visible -> icon
                else -> subText.copy(alpha = .35f)
            },
            modifier = Modifier.size(17.dp),
        )
    }
}
