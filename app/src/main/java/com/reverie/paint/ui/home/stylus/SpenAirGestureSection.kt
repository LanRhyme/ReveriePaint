/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.stylus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.openSpenAirSystemSettings
import com.reverie.paint.core.resetSpenAirBindings
import com.reverie.paint.core.spenAirBindingFor
import com.reverie.paint.core.updateSpenAirBinding
import com.reverie.paint.model.SpenAirGesture
import top.reverienook.revo.ui.RevoTheme

/** 隔空挥动手势标签 (仅 6 个 motion 手势, 笔键类 CLICK/DOUBLE_CLICK 不在此区展示) */
private fun gestureLabelRes(gesture: SpenAirGesture): Int = when (gesture) {
    SpenAirGesture.SWIPE_LEFT -> R.string.spen_gesture_swipe_left
    SpenAirGesture.SWIPE_RIGHT -> R.string.spen_gesture_swipe_right
    SpenAirGesture.SWIPE_UP -> R.string.spen_gesture_swipe_up
    SpenAirGesture.SWIPE_DOWN -> R.string.spen_gesture_swipe_down
    SpenAirGesture.CIRCLE_CW -> R.string.spen_gesture_circle_cw
    SpenAirGesture.CIRCLE_CCW -> R.string.spen_gesture_circle_ccw
    else -> R.string.spen_gesture_click
}

/** 三星弹窗内的隔空挥动手势映射区 (系统设置入口 + 提示 + 6 个手势下拉 + 恢复默认) */
@Composable
internal fun SpenAirGestureSection(vm: PaintViewModel) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    val gestures = listOf(
        SpenAirGesture.SWIPE_LEFT,
        SpenAirGesture.SWIPE_RIGHT,
        SpenAirGesture.SWIPE_UP,
        SpenAirGesture.SWIPE_DOWN,
        SpenAirGesture.CIRCLE_CW,
        SpenAirGesture.CIRCLE_CCW,
    )

    StylusDialogSectionTitle(stringResource(R.string.spen_air_motion_title))

    // 系统设置入口
    StylusDialogCard {
        StylusDialogNavItem(
            iconRes = R.drawable.ic_settings,
            title = stringResource(R.string.spen_air_open_system_settings),
            onClick = { openSpenAirSystemSettings(context) },
        )
    }

    Spacer(Modifier.height(10.dp))

    // 提示卡片
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.md))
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
            text = stringResource(R.string.spen_air_hint),
            color = colors.subText,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
        )
    }

    Spacer(Modifier.height(6.dp))

    // 动作映射 (6 个挥动手势)
    StylusDialogCard {
        gestures.forEachIndexed { index, gesture ->
            if (index > 0) {
                StylusDialogDivider()
            }
            StylusActionRow(vm, gestureLabelRes(gesture), vm.spenAirBindingFor(gesture)) {
                vm.updateSpenAirBinding(gesture, it)
            }
        }
    }

    Spacer(Modifier.height(16.dp))

    // 恢复默认映射
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RevoTheme.corners.md))
            .background(colors.panelHi)
            .clickable { vm.resetSpenAirBindings() }
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.spen_air_reset_default),
            color = colors.subText,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
