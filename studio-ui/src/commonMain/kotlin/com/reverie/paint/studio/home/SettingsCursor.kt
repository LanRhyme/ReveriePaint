// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class CursorPreferences(
    val brushMode: Int = 3,
    val eraserMode: Int = 3,
    val style: Int = 5,
    val reflectSize: Boolean = true,
)

@Composable
fun CursorSettings(
    value: CursorPreferences,
    onBrushMode: (Int) -> Unit,
    onEraserMode: (Int) -> Unit,
    onStyle: (Int) -> Unit,
    onReflectSize: (Boolean) -> Unit,
    supportsOutline: Boolean = false,
    extra: RevoSettingGroupScope.() -> Unit = {},
) {
    val highlight = LocalSettingsSelection.current?.highlightTitle
    val cursorModeOptions = listOf(
        stringResource(Res.string.stylus_cursor_mode_none),
        stringResource(Res.string.stylus_cursor_mode_drawing),
        stringResource(Res.string.stylus_cursor_mode_hover),
        stringResource(Res.string.stylus_cursor_mode_both),
    )
    val cursorStyleOptions = listOf(
        stringResource(Res.string.stylus_cursor_shape_circle),
        stringResource(Res.string.stylus_cursor_shape_crosshair),
        stringResource(Res.string.stylus_cursor_shape_dot),
        stringResource(Res.string.stylus_cursor_shape_none),
        stringResource(Res.string.stylus_cursor_shape_system),
        stringResource(Res.string.stylus_cursor_shape_circle_crosshair),
        stringResource(Res.string.stylus_cursor_shape_brush_outline),
    ).let { if (supportsOutline) it else it.dropLast(1) }
    SettingsSection(stringResource(Res.string.stylus_category_cursor))
    val brush = stringResource(Res.string.stylus_brush_cursor)
    val eraser = stringResource(Res.string.stylus_eraser_cursor)
    val style = stringResource(Res.string.stylus_cursor_style)
    val outline = stringResource(Res.string.stylus_cursor_outline_actual_size)
    RevoSettingGroup {
        settingsRow(brush, highlight == brush) { title ->
            RevoSettingDropdown(
                icon = { Icon(Icons.Rounded.Brush, null) },
                title = title,
                summary = stringResource(Res.string.stylus_brush_cursor_desc),
                selectedIndex = value.brushMode,
                placeholder = cursorModeOptions.first(),
                options = cursorModeOptions,
                onSelect = onBrushMode,
            )
        }
        settingsRow(eraser, highlight == eraser) { title ->
            RevoSettingDropdown(
                icon = { Icon(Icons.Rounded.AutoFixHigh, null) },
                title = title,
                summary = stringResource(Res.string.stylus_eraser_cursor_desc),
                selectedIndex = value.eraserMode,
                placeholder = cursorModeOptions.last(),
                options = cursorModeOptions,
                onSelect = onEraserMode,
            )
        }
        settingsRow(style, highlight == style) { title ->
            RevoSettingDropdown(
                icon = { Icon(Icons.Rounded.ControlCamera, null) },
                title = title,
                summary = stringResource(Res.string.stylus_cursor_style_desc),
                selectedIndex = value.style.coerceIn(cursorStyleOptions.indices),
                placeholder = cursorStyleOptions.first(),
                options = cursorStyleOptions,
                onSelect = onStyle,
            )
        }
        settingsRow(outline, highlight == outline) { title ->
            RevoSettingSwitch(
                icon = { Icon(Icons.Rounded.RadioButtonUnchecked, null) },
                title = title,
                summary = stringResource(Res.string.stylus_cursor_outline_actual_size_desc),
                checked = value.reflectSize,
                onCheckedChange = onReflectSize,
            )
        }
        extra()
    }
}
