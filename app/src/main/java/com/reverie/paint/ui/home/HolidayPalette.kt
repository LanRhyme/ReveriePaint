// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.collectHolidayGift
import com.reverie.paint.core.holidayGiftAction
import com.reverie.paint.core.updateHolidaySnow
import com.reverie.paint.model.HolidayGiftAction
import com.reverie.paint.model.StudioHoliday
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.AppColors
import top.reverienook.revo.ui.RevoButton
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoSettingSwitch
import top.reverienook.revo.ui.RevoTheme

internal enum class HolidayAnchor { GREETING, BOARD, GALLERY }

@Composable
internal fun HolidayPalette(
    vm: PaintViewModel,
    colors: AppColors,
    scene: HolidayScene,
    anchor: HolidayAnchor,
    isPhone: Boolean = false,
) {
    val inBoard = anchor == HolidayAnchor.BOARD
    val day = scene.day
    val name = stringResource(scene.title)
    val action = vm.holidayGiftAction(day)
    val saved = action == HolidayGiftAction.SAVED
    val loading = day.tip != null && vm.isBrushPresetsLoading
    var expanded by remember(scene) { mutableStateOf(false) }
    var busy by remember(scene) { mutableStateOf(false) }
    var failed by remember(scene) { mutableStateOf(false) }
    var wrapped by remember(scene) { mutableStateOf(day == StudioHoliday.SPRING && !saved) }
    Box {
        if (anchor == HolidayAnchor.GALLERY) {
            HolidayPixelGift(scene, colors, iconOnly = true) { expanded = true }
        } else {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.holiday_open, name)) {
                        expanded = true
                    }
                    .heightIn(min = if (inBoard) 15.dp else 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy((-2).dp)) {
                    for (i in 2..5) {
                        Box(Modifier.size(11.dp).background(scene.inks[i], CircleShape))
                    }
                }
                Text(
                    if (inBoard) stringResource(R.string.holiday_palette) else name,
                    color = colors.text, fontSize = if (inBoard) 11.sp else if (isPhone) 12.5.sp else 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    if (saved) Icons.Rounded.Check else Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(if (inBoard) 13.dp else 16.dp), tint = colors.text,
                )
            }
        }
        RevoDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(272.dp),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val theme = RevoTheme.colors
                Text(name, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = theme.text)
                if (wrapped) {
                    RevoButton(
                        onClick = { wrapped = false },
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = scene.inks[1],
                        contentColor = scene.inks[5],
                    ) { Text(stringResource(R.string.holiday_envelope)) }
                    return@Column
                }
                if (!inBoard) {
                    HolidayPixelCanvas(scene, colors, 17, Modifier.fillMaxWidth().height(96.dp))
                }
                Row(Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(RevoTheme.corners.md))) {
                    scene.inks.forEach { Box(Modifier.weight(1f).fillMaxHeight().background(it)) }
                }
                if (day == StudioHoliday.CHRISTMAS && vm.uiAnimationSpeed != UiAnimationSpeed.OFF) {
                    RevoSettingSwitch(
                        title = stringResource(R.string.holiday_snow),
                        checked = vm.holidaySnowEnabled,
                        onCheckedChange = vm::updateHolidaySnow,
                    )
                }
                scene.onReplayChase?.let { replay ->
                    RevoButton(
                        modifier = Modifier.fillMaxWidth(),
                        primary = false,
                        enabled = !busy,
                        onClick = {
                            expanded = false
                            replay()
                        },
                    ) { Text(stringResource(R.string.holiday_chase_replay)) }
                }
                if (saved) {
                    val message = if (day.tip == null) R.string.holiday_saved else R.string.holiday_tip_saved
                    Text(stringResource(message), color = theme.text, fontSize = 14.sp)
                } else {
                    if (action == HolidayGiftAction.SAVE_BRUSH || action == HolidayGiftAction.SAVE_BOTH) {
                        val tip = if (day == StudioHoliday.APRIL) R.string.holiday_paw else R.string.holiday_fireworks
                        Text(stringResource(tip), color = theme.subText, fontSize = 14.sp)
                    }
                    if (failed) Text(stringResource(R.string.holiday_failed), color = theme.error)
                    RevoButton(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && !loading,
                        onClick = {
                            busy = true
                            vm.collectHolidayGift(day, name) { success ->
                                failed = !success
                                busy = false
                            }
                        },
                    ) {
                        val label = when {
                            loading -> R.string.brush_presets_loading
                            action == HolidayGiftAction.SAVE_PALETTE -> R.string.holiday_collect
                            action == HolidayGiftAction.SAVE_BRUSH -> R.string.holiday_collect_brush
                            else -> R.string.holiday_bundle
                        }
                        Text(stringResource(label))
                    }
                }
            }
        }
    }
}
