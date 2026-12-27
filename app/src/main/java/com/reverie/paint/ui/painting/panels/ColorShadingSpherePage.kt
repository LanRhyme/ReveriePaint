// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.studio.LightingPin
import com.reverie.paint.studio.PaintingShadingSphere

@Composable
fun ColorShadingSpherePage(
    vm: PaintViewModel,
    onColorSelected: (String) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
    modifier: Modifier = Modifier,
    currentColorHex: String = vm.brushColor,
    isolatedBaseHex: Boolean = false,
) {
    val context = LocalContext.current

    var localBaseHex by remember { mutableStateOf(currentColorHex) }
    LaunchedEffect(isolatedBaseHex) {
        if (!isolatedBaseHex && vm.colorSphereBaseHex.isEmpty()) vm.updateColorSphereBaseHex(currentColorHex)
    }
    val updated = stringResource(R.string.color_sphere_base_updated)
    val reset = stringResource(R.string.color_sphere_reset_auto)
    PaintingShadingSphere(
        baseHex = if (isolatedBaseHex) localBaseHex else vm.colorSphereBaseHex.ifEmpty { currentColorHex },
        updateBase = {
            if (isolatedBaseHex) localBaseHex = currentColorHex else vm.updateColorSphereBaseHex(currentColorHex)
            Toast.makeText(context, updated, Toast.LENGTH_SHORT).show()
        },
        onColorSelected = onColorSelected, onInteractionStart = onInteractionStart, onInteractionEnd = onInteractionEnd,
        label = {
            stringResource(when (it) {
                LightingPin.Shadow -> R.string.color_sphere_edit_shadow
                LightingPin.Base -> R.string.color_sphere_base
                LightingPin.Light -> R.string.color_sphere_edit_light
            })
        },
        save = { SaveHarmonyColors(vm, it, sphere = true) },
        modifier = modifier,
        onReset = { Toast.makeText(context, reset, Toast.LENGTH_SHORT).show() },
    ) { title, color, dismiss, confirm, auto ->
        CompactColorPickerPopup(
            title = title, initialHex = color, onDismiss = dismiss, onColorConfirmed = confirm,
            onResetToAuto = auto, vm = vm, allowShadingSphere = false,
        )
    }
}
