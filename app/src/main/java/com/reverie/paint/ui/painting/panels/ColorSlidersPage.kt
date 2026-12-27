/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import com.reverie.paint.model.rgbToHsvModel
import com.reverie.paint.model.hsvModelToRgb
import com.reverie.paint.studio.PaintingHsvSliders
import com.reverie.paint.studio.PaintingColorChannels
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AColor
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import kotlin.math.max

/**
 * Tab 3: Sliders / Numeric Tuning Page with:
 * - HSV, RGB, CMYK sliders with click-to-edit exact numeric values
 * - Hex code display with direct manual editing, quick paste from clipboard, and one-tap copy
 * - Complete Morandi theme styling without hardcoded dark colors
 */
@Composable
fun SlidersNumericPage(
    vm: PaintViewModel,
    hue: Float,
    sat: Float,
    valB: Float,
    onHsvChange: (Float, Float, Float) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit,
    embedded: Boolean = false,
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()

    var showHexInputDialog by remember { mutableStateOf(false) }

    val currentColorInt = remember(hue, sat, valB, vm.colorModel) {
        hsvModelToRgb(hue, sat, valB, vm.colorModel)
    }
    val hexStr = remember(currentColorInt) {
        "%06X".format(currentColorInt and 0xFFFFFF)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (embedded) Modifier.fillMaxHeight() else Modifier.heightIn(max = 340.dp))
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PaintingHsvSliders(
            hue, sat, valB, { onHsvChange(it, sat, valB) }, { onHsvChange(hue, it, valB) },
            { onHsvChange(hue, sat, it) }, onInteractionStart, onInteractionEnd,
            resolve = { s, v -> Color(hsvModelToRgb(hue, s, v, vm.colorModel)) },
        ) { name, value, max, suffix, change, dismiss ->
            NumericValueInputDialog(name, value, 0f, max, suffix, change, dismiss)
        }
        PaintingColorChannels(
            rgb = currentColorInt,
            onRgb = { rgb ->
                val channels = rgbToHsvModel(rgb, vm.colorModel)
                onHsvChange(channels[0], channels[1], channels[2])
            },
            onStart = onInteractionStart, onEnd = onInteractionEnd,
            numberInput = { name, value, max, suffix, change, dismiss ->
                NumericValueInputDialog(name, value, 0f, max, suffix, change, dismiss)
            },
        ) {
            // 3. Hex code row + Direct Edit + Paste + Copy buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Hex display & tap to edit
                Row(
                    modifier = Modifier
                        .clip(Theme.cornerShape(6.dp))
                        .background(Morandi.panelHi)
                        .clickable { showHexInputDialog = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_brush),
                        contentDescription = androidx.compose.ui.res.stringResource(R.string.color_edit_hex),
                        tint = Morandi.accent,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "# $hexStr",
                        color = Morandi.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Paste & Copy buttons
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Paste from clipboard
                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(6.dp))
                            .background(Morandi.panelHi)
                            .clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
                                if (!clip.isNullOrBlank()) {
                                    val clean = clip.removePrefix("#").filter { it.isLetterOrDigit() }.take(6).uppercase()
                                    if (clean.length == 6) {
                                        val formatted = "#$clean"
                                        try {
                                            val parsed = AColor.parseColor(formatted)
                                            val hsv = rgbToHsvModel(parsed, vm.colorModel)
                                            onHsvChange(hsv[0], hsv[1], hsv[2])
                                            Toast.makeText(context, context.getString(R.string.color_slider_applied, formatted), Toast.LENGTH_SHORT).show()
                                        } catch (e: Exception) {
                                            Toast.makeText(context, context.getString(R.string.color_slider_parse_failed), Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        Toast.makeText(context, context.getString(R.string.color_hex_no_valid), Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(context, context.getString(R.string.color_hex_empty), Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(text = androidx.compose.ui.res.stringResource(R.string.paste), color = Morandi.subText, fontSize = 11.sp)
                    }

                    // Copy to clipboard
                    Box(
                        modifier = Modifier
                            .clip(Theme.cornerShape(6.dp))
                            .background(Morandi.panelHi)
                            .clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("hex", "#$hexStr"))
                                Toast.makeText(context, context.getString(R.string.color_slider_copied, hexStr), Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(text = androidx.compose.ui.res.stringResource(R.string.copy), color = Morandi.subText, fontSize = 11.sp)
                    }
                }
            }
        }
    }

    if (showHexInputDialog) {
        HexInputDialog(
            initialHex = "#$hexStr",
            onColorConfirmed = { hex ->
                try {
                    val parsed = AColor.parseColor(hex)
                    val hsv = rgbToHsvModel(parsed, vm.colorModel)
                    onHsvChange(hsv[0], hsv[1], hsv[2])
                } catch (e: Exception) {
                    Toast.makeText(context, context.getString(R.string.color_slider_format_invalid), Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showHexInputDialog = false }
        )
    }
}
