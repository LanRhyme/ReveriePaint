// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

enum class CreateSection(val title: StringResource) {
    System(Res.string.create_tab_system_presets),
    Saved(Res.string.create_tab_my_presets),
    Custom(Res.string.create_custom_badge),
    Templates(Res.string.create_mode_templates),
}

@Composable
fun CanvasCreationTabs(
    wide: Boolean, current: CreateSection, modifier: Modifier,
    templatesAvailable: Boolean = true, onChange: (CreateSection) -> Unit,
) {
    val tabs = CreateSection.entries.filter {
        (!wide || it != CreateSection.Custom) && (templatesAvailable || it != CreateSection.Templates)
    }
    SegmentedTabSwitcher(
        tabs.map { stringResource(it.title) }, tabs.indexOf(current),
        onTabSelected = { onChange(tabs[it]) }, modifier = modifier,
    )
}

@Composable
fun CanvasImageAction(labels: Boolean, onImport: () -> Unit, enabled: Boolean = true) {
    val label = stringResource(Res.string.create_from_image)
    val icon = painterResource(Res.drawable.ic_image)
    if (labels) {
        RevoTextButton(onClick = onImport, enabled = enabled, contentColor = RevoTheme.colors.text) {
            Icon(icon, null, Modifier.size(17.dp))
            Text(label, fontSize = 13.sp)
        }
    } else {
        CreateIconAction(icon, label, onImport, enabled = enabled)
    }
}

@Composable
fun CreateIconAction(
    icon: Painter,
    label: String,
    onClick: () -> Unit,
    selected: Boolean? = null,
    enabled: Boolean = true,
) {
    val colors = RevoTheme.colors
    RevoIconButton(
        description = label,
        onClick = onClick,
        modifier = Modifier.background(if (selected == true) colors.accent else colors.panel, CircleShape),
        selected = selected,
        enabled = enabled,
        size = 40.dp,
        iconSize = 18.dp,
        tint = if (selected == true) colors.onAccent else colors.text,
    ) { tint, size ->
        Icon(icon, null, Modifier.size(size), tint)
    }
}
