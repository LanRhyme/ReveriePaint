/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.painting.canvas.activeTouchView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationClearCamera
import com.reverie.paint.core.animationRemoveCameraKey
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetCameraKey
import com.reverie.paint.core.animationUpdateCameraKeyAtCurrent
import com.reverie.paint.core.cameraAtFrame
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoSectionTitle
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

/**
 * 摄影机关键帧内容 (设置卡「摄影机」tab 内嵌, 不再单独浮卡)。
 * 平移/缩放/旋转滑杆 + 当前帧落键 + 键列表; 只影响播放预览与导出成片。
 */
@Composable
internal fun AnimationCameraContent(vm: PaintViewModel) {
    val initial = vm.cameraAtFrame(vm.anim.currentTime)
    var tx by remember { mutableFloatStateOf(initial?.tx ?: 0f) }
    var ty by remember { mutableFloatStateOf(initial?.ty ?: 0f) }
    var scale by remember { mutableFloatStateOf(initial?.scale ?: 1f) }
    var rot by remember { mutableFloatStateOf(initial?.rotDeg ?: 0f) }

    LaunchedEffect(vm.anim.currentTime, vm.anim.cameraKeys) {
        val k = vm.cameraAtFrame(vm.anim.currentTime)
        tx = k?.tx ?: 0f
        ty = k?.ty ?: 0f
        scale = k?.scale ?: 1f
        rot = k?.rotDeg ?: 0f
    }

    val infoShape = Theme.cornerShape(10.dp)
    val rowShape = Theme.cornerShape(8.dp)

    Column(modifier = Modifier.fillMaxWidth()) {
        RevoSectionTitle(
            text = stringResource(R.string.anim_camera_title),
            modifier = Modifier.padding(start = 12.dp),
        )
        CompactSettingRow(label = stringResource(R.string.anim_camera_enable)) {
            RevoSwitch(
                checked = vm.anim.cameraEnabled,
                onCheckedChange = {
                    vm.anim.cameraEnabled = it
                    vm.activeTouchView?.invalidate()
                },
            )
        }
        val live = vm.cameraAtFrame(vm.anim.currentTime)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(infoShape)
                .background(Morandi.panelHi.copy(alpha = 0.50f))
                .glassBorder(infoShape)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = stringResource(R.string.anim_camera_hint),
                color = Morandi.subText,
                fontSize = 11.sp,
            )
            Text(
                text = stringResource(R.string.anim_camera_current) +
                    ": X ${live?.tx?.toInt() ?: 0} · Y ${live?.ty?.toInt() ?: 0}" +
                    " · ${"%.2f".format(live?.scale ?: 1f)}× · ${"%.0f".format(live?.rotDeg ?: 0f)}°",
                color = Morandi.text,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        CameraSliderRow(stringResource(R.string.anim_camera_tx), tx, -1000f, 1000f, { tx = it }, { vm.animationUpdateCameraKeyAtCurrent(tx, ty, scale, rot) })
        CameraSliderRow(stringResource(R.string.anim_camera_ty), ty, -1000f, 1000f, { ty = it }, { vm.animationUpdateCameraKeyAtCurrent(tx, ty, scale, rot) })
        CameraSliderRow(stringResource(R.string.anim_camera_scale), scale, 0.2f, 4f, { scale = it }, { vm.animationUpdateCameraKeyAtCurrent(tx, ty, scale, rot) })
        CameraSliderRow(stringResource(R.string.anim_camera_rot), rot, -180f, 180f, { rot = it }, { vm.animationUpdateCameraKeyAtCurrent(tx, ty, scale, rot) })
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(
                primary = true,
                onClick = { vm.animationSetCameraKey(tx, ty, scale, rot) },
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.anim_camera_set_key, vm.anim.currentTime + 1), fontSize = 12.sp)
            }
            RevoTextButton(
                contentColor = Morandi.subText,
                enabled = vm.anim.cameraKeys.isNotEmpty(),
                onClick = { vm.animationClearCamera() },
            ) {
                Text(stringResource(R.string.anim_camera_clear), fontSize = 12.sp)
            }
        }
        if (vm.anim.cameraKeys.isNotEmpty()) {
            RevoSectionTitle(
                text = stringResource(R.string.anim_camera_keys),
                modifier = Modifier.padding(start = 12.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                vm.anim.cameraKeys.forEach { key ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(Morandi.panelHi.copy(alpha = 0.55f))
                            .glassBorder(rowShape)
                            .clickable { vm.animationSeek(key.time) }
                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.anim_camera_item,
                                key.time + 1,
                                key.scale,
                                key.rotDeg,
                            ),
                            color = Morandi.text,
                            fontSize = 12.sp,
                        )
                        PaintingIconButton(
                            icon = R.drawable.ic_trash,
                            description = stringResource(R.string.anim_camera_remove),
                            onClick = { vm.animationRemoveCameraKey(key.time) },
                            tint = Morandi.subText,
                            size = 26.dp,
                            iconSize = 14.dp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun CameraSliderRow(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    onValue: (Float) -> Unit,
    onRelease: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = Morandi.subText, fontSize = 12.sp, modifier = Modifier.width(52.dp))
        RevoSlider(
            value = (value - min) / (max - min),
            onValueChange = { onValue(min + it * (max - min)) },
            onValueChangeFinished = onRelease,
            modifier = Modifier.weight(1f).height(18.dp),
        )
        Text(
            text = if (max > 10f) "${value.toInt()}" else "%.2f".format(value),
            color = Morandi.subText,
            fontSize = 12.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.width(44.dp),
        )
    }
}