/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.model.BUTTON_DOUBLE_MS
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.core.updateSamsungDoubleClickAction
import com.reverie.paint.core.updateSamsungLongPressAction
import com.reverie.paint.core.stylus.StylusBrand
import com.reverie.paint.core.updateSamsungSingleClickAction

@Composable
internal fun SamsungStylusConfigDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = Theme.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .reDialogSurface(
                    shape = RoundedCornerShape(Theme.corners.dialog),
                    containerColor = colors.panel,
                )
                .padding(20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                StylusDialogHeader(
                    iconRes = R.drawable.ic_pen_samsung,
                    title = stringResource(R.string.stylus_samsung_title),
                    onClose = onDismiss,
                )

                Spacer(Modifier.height(8.dp))

                // 侧键行为
                StylusDialogSectionTitle(stringResource(R.string.stylus_samsung_side_key))
                StylusDialogCard {
                    BrandHoldRow(vm, StylusBrand.SAMSUNG_SPEN)
                }

                // 侧键动作映射
                StylusDialogSectionTitle(stringResource(R.string.stylus_samsung_key_mapping))
                Text(
                    text = stringResource(R.string.spen_air_button_note),
                    color = colors.subText,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
                )
                StylusDialogCard {
                    StylusActionRow(
                        vm, R.string.stylus_samsung_click_action, vm.samsungSingleClickAction,
                        allowHold = true,
                    ) { vm.updateSamsungSingleClickAction(it) }
                    StylusDialogDivider()
                    StylusActionRow(
                        vm, R.string.stylus_samsung_double_click_action, vm.samsungDoubleClickAction,
                        delayMs = BUTTON_DOUBLE_MS,
                    ) { vm.updateSamsungDoubleClickAction(it) }
                    StylusDialogDivider()
                    StylusActionRow(
                        vm, R.string.stylus_samsung_long_press_action, vm.samsungLongPressAction,
                    ) { vm.updateSamsungLongPressAction(it) }
                }

                // 隔空挥动手势映射区
                SpenAirGestureSection(vm)

                Spacer(Modifier.height(14.dp))

                // 提示卡片
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Theme.corners.md))
                        .background(colors.accent.copy(alpha = 0.08f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_help_circle),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier
                            .size(16.dp)
                            .padding(top = 1.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.stylus_samsung_hint),
                        color = colors.subText,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )
                }

                Spacer(Modifier.height(18.dp))

                StylusDialogDoneButton(onClick = onDismiss)
            }
        }
    }
}
