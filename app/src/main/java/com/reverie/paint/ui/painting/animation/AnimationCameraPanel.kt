/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationClearCamera
import com.reverie.paint.core.animationRemoveCameraKey
import com.reverie.paint.core.animationSetCameraKey
import com.reverie.paint.core.animationUpdateCameraKeyAtCurrent
import com.reverie.paint.core.cameraAtFrame
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.ReSwitch
import com.reverie.paint.ui.theme.Morandi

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

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Text(
            text = stringResource(R.string.anim_camera_hint),
            color = Morandi.subText,
            fontSize = 11.sp,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        val live = vm.cameraAtFrame(vm.anim.currentTime)
        Text(
            text = stringResource(R.string.anim_camera_current) +
                ": x${live?.tx?.toInt() ?: 0} y${live?.ty?.toInt() ?: 0}" +
                " ×${"%.2f".format(live?.scale ?: 1f)} ${"%.0f".format(live?.rotDeg ?: 0f)}°",
            color = Morandi.subText,
            fontSize = 11.sp,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            ReSwitch(
                checked = vm.anim.cameraEnabled,
                onChecked = {
                    vm.anim.cameraEnabled = it
                    com.reverie.paint.ui.painting.canvas.CanvasTouchView.activeTouchView?.invalidate()
                },
            )
            Text(
                text = stringResource(R.string.anim_camera_enable),
                color = Morandi.text,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        CameraSliderRow(stringResource(R.string.anim_camera_tx), tx, -1000f, 1000f, { tx = it }, { vm.animationUpdateCameraKeyAtCurrent(tx, ty, scale, rot) })
        CameraSliderRow(stringResource(R.string.anim_camera_ty), ty, -1000f, 1000f, { ty = it }, { vm.animationUpdateCameraKeyAtCurrent(tx, ty, scale, rot) })
        CameraSliderRow(stringResource(R.string.anim_camera_scale), scale, 0.2f, 4f, { scale = it }, { vm.animationUpdateCameraKeyAtCurrent(tx, ty, scale, rot) })
        CameraSliderRow(stringResource(R.string.anim_camera_rot), rot, -180f, 180f, { rot = it }, { vm.animationUpdateCameraKeyAtCurrent(tx, ty, scale, rot) })
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = { vm.animationSetCameraKey(tx, ty, scale, rot) }) {
                Text(
                    text = stringResource(R.string.anim_camera_set_key, vm.anim.currentTime + 1),
                    color = Morandi.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            TextButton(onClick = { vm.animationClearCamera() }) {
                Text(stringResource(R.string.anim_camera_clear), color = Morandi.subText, fontSize = 12.sp)
            }
        }
        if (vm.anim.cameraKeys.isNotEmpty()) {
            Text(
                text = stringResource(R.string.anim_camera_keys),
                color = Morandi.subText,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
            )
            vm.anim.cameraKeys.forEach { key ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                    TextButton(onClick = { vm.animationRemoveCameraKey(key.time) }) {
                        Text(
                            text = stringResource(R.string.anim_camera_remove),
                            color = Morandi.accent,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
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
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = Morandi.subText, fontSize = 12.sp, modifier = Modifier.width(52.dp))
        ReSlider(
            value = (value - min) / (max - min),
            onValue = { onValue(min + it * (max - min)) },
            onRelease = onRelease,
            modifier = Modifier.width(160.dp),
            height = 18,
        )
        Text(
            text = if (max > 10f) "${value.toInt()}" else "%.2f".format(value),
            color = Morandi.text,
            fontSize = 11.sp,
            modifier = Modifier.width(48.dp),
        )
    }
}