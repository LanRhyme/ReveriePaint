// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoTextInput

@Composable
fun SettingsTextInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    clearable: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    inputGuard: @Composable () -> Modifier = { Modifier },
) {
    RevoTextInput(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).then(inputGuard()),
        label = label,
        placeholder = placeholder,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        visualTransformation = visualTransformation,
        trailingIcon = if (clearable && value.isNotEmpty()) {
            {
                RevoIconButton(
                    description = stringResource(Res.string.clear),
                    onClick = { onValueChange("") },
                    size = 32.dp,
                    iconSize = 16.dp,
                ) { tint, size ->
                    Icon(painterResource(Res.drawable.ic_x), null, Modifier.size(size), tint)
                }
            }
        } else null,
    )
}
