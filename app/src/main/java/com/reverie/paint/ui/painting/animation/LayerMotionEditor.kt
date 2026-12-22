/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.animation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.ui.painting.layers.layerDisplayName
import com.reverie.paint.core.*
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.CanvasViewTransform
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.MotionEase
import com.reverie.paint.model.Point2D
import com.reverie.paint.ui.components.*
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

@Composable
internal fun MotionTrackButton(vm: PaintViewModel) {
    GlyphTextButton(
        text = stringResource(R.string.anim_motion),
        active = vm.anim.motionEditor,
        onClick = {
            vm.animationPause()
            vm.anim.motionEditor = !vm.anim.motionEditor
        },
    ) {
        rotate(45f) {
            drawRect(Morandi.text, center * 0.45f, size * 0.55f, style = Stroke(1.5.dp.toPx()))
        }
    }
}

private fun parentsOf(vm: PaintViewModel, layer: PaintViewModel.LayerUiState, time: Int): List<LayerPose> {
    var depth = layer.depth
    val parents = mutableListOf<LayerPose>()
    for (i in layer.index - 1 downTo 0) {
        if (depth == 0) break
        val parent = vm.layers.getOrNull(i) ?: break
        if (!parent.isGroup || parent.depth >= depth) continue
        depth = parent.depth
        AnimationMotionModel.at(vm.anim.motionTracks[parent.id].orEmpty(), time)?.let { parents.add(it) }
    }
    return parents
}

@Composable
internal fun LayerMotionEditor(
    vm: PaintViewModel, zoom: State<Float>, rotation: State<Float>, panX: State<Float>, panY: State<Float>,
    fitScale: Float, top: Dp, modifier: Modifier,
) {
    val frame = vm.anim.currentTime
    val layer = vm.layers.getOrNull(vm.currentLayerIndex) ?: return
    // Scope pointer callbacks and slider state to the exact key being edited.
    key(layer.id, frame) {
        MotionKeyEditor(vm, layer, frame, zoom, rotation, panX, panY, fitScale, top, modifier)
    }
}

@Composable
private fun MotionKeyEditor(
    vm: PaintViewModel, layer: PaintViewModel.LayerUiState, frame: Int,
    zoom: State<Float>, rotation: State<Float>, panX: State<Float>, panY: State<Float>,
    fitScale: Float, top: Dp, modifier: Modifier,
) {
    val keys = vm.anim.motionTracks[layer.id].orEmpty()
    val saved = AnimationMotionModel.at(keys, frame)
    var center by remember(layer.id, frame) { mutableStateOf(Point2D(vm.docWidth / 2f, vm.docHeight / 2f)) }
    LaunchedEffect(layer.id, frame) {
        if (keys.isEmpty()) vm.motionCenter(layer.id) { center = it }
    }
    val editable = !layer.locked && !layer.isBackground && (layer.isGroup || layer.nodeType == 0) &&
        !layer.isStrokeLayer
    var local by remember(layer.id, frame) { mutableStateOf<LayerPose?>(null) }
    val pose = local ?: saved ?: LayerPose(frame, px = center.x, py = center.y)
    val keyed = keys.binarySearchBy(frame) { it.frame } >= 0
    LaunchedEffect(saved, keyed) {
        if (saved == local) local = null
    }
    fun edit(next: LayerPose?) {
        if (!editable || next != null && !next.valid()) return
        if (!keyed && keys.size >= AnimationMotionModel.LIMIT) {
            vm.showActionToast(R.string.anim_motion_error)
            return
        }
        local = next
        vm.setLayerPose(layer.id, frame, next)
    }
    val close = { vm.anim.motionEditor = false }
    BackHandler(onBack = close)
    Box(modifier) {
        if (editable) {
            val parents = parentsOf(vm, layer, frame)
            val transform = remember { CanvasViewTransform() }
            var bounds by remember { mutableStateOf(IntSize.Zero) }
            val tmp = remember { FloatArray(2) }
            val fit by rememberUpdatedState(fitScale)
            fun update() = transform.update(bounds.width, bounds.height, panX.value, panY.value, zoom.value,
                fit, rotation.value, vm.renderW, vm.renderH, vm.docWidth, vm.docHeight, vm.viewFlipX, vm.viewFlipY)
            fun screen(p: LayerPose): Offset {
                var anchor = Point2D(p.px + p.tx, p.py + p.ty)
                for (parent in parents) anchor = parent.map(anchor)
                transform.docToScreen(anchor.x, anchor.y, tmp)
                return Offset(tmp[0], tmp[1])
            }
            fun document(offset: Offset): Point2D {
                transform.screenToDoc(offset.x, offset.y, tmp)
                var p = Point2D(tmp[0], tmp[1])
                for (i in parents.indices.reversed()) p = parents[i].inverse(p)
                return p
            }
            val current by rememberUpdatedState(pose)
            val submit by rememberUpdatedState<(LayerPose) -> Unit> { edit(it) }
            Canvas(Modifier.fillMaxSize().onSizeChanged { bounds = it }.pointerInput(layer.id, frame, parents) {
                var movingAnchor = false
                var origin = Offset.Zero
                var start = current
                detectDragGestures(onDragStart = {
                    update()
                    start = current
                    origin = it
                    movingAnchor = (screen(start) - it).getDistance() < 24.dp.toPx()
                }) { change, _ ->
                    change.consume()
                    update()
                    val d = document(change.position) - document(origin)
                    val target = Point2D(start.px + start.tx, start.py + start.ty) + d
                    val moved = if (movingAnchor) start.anchorAt(target)
                        else start.copy(tx = start.tx + d.x, ty = start.ty + d.y)
                    submit(moved)
                }
            }) {
                update()
                val p = screen(pose)
                drawCircle(Morandi.panel, 11.dp.toPx(), p)
                drawCircle(Morandi.accent, 10.dp.toPx(), p, style = Stroke(2.dp.toPx()))
                val dx = Offset(6.dp.toPx(), 0f)
                val dy = Offset(0f, dx.x)
                drawLine(Morandi.accent, p - dx, p + dx, 1.5.dp.toPx())
                drawLine(Morandi.accent, p - dy, p + dy, 1.5.dp.toPx())
            }
        }
        val corners = RoundedCornerShape(Theme.corners.panel)
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = top, start = 12.dp, end = 12.dp)
                .widthIn(max = 470.dp).fillMaxWidth().background(Morandi.panel, corners)
                .glassBorder(corners).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    layerDisplayName(layer.name), Modifier.weight(1f),
                    color = Morandi.text, maxLines = 1, fontSize = 12.sp,
                )
                if (editable) {
                    val prev = keys.lastOrNull { it.frame < frame }
                    val next = keys.firstOrNull { it.frame > frame }
                    PaintingIconButton(
                        R.drawable.ic_arrow_left,
                        stringResource(R.string.anim_motion_prev),
                        { prev?.let { vm.animationSeek(it.frame) } },
                        enabled = prev != null,
                    )
                    RevoTextButton(onClick = { edit(if (keyed) null else pose) }) {
                        Icon(
                            painterResource(if (keyed) R.drawable.ic_trash else R.drawable.ic_plus),
                            null,
                            Modifier.size(16.dp),
                        )
                        Text(
                            stringResource(
                                if (keyed) R.string.anim_motion_delete else R.string.anim_motion_add,
                                frame + 1,
                            ),
                            fontSize = 12.sp,
                        )
                    }
                    PaintingIconButton(
                        R.drawable.ic_arrow_left,
                        stringResource(R.string.anim_motion_next),
                        { next?.let { vm.animationSeek(it.frame) } },
                        Modifier.rotate(180f),
                        enabled = next != null,
                    )
                }
                PaintingIconButton(R.drawable.ic_x, stringResource(R.string.common_close), close)
            }
            if (editable) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.anim_motion_pose, pose.tx.roundToInt(), pose.ty.roundToInt()),
                        Modifier.weight(1f), color = Morandi.subText, fontSize = 11.sp)
                    PaintingIconButton(
                        R.drawable.ic_rotate_ccw,
                        stringResource(R.string.anim_motion_reset),
                        { edit(pose.copy(tx = 0f, ty = 0f)) },
                        size = 26.dp,
                        iconSize = 15.dp,
                    )
                    MotionCurveMenu(pose) { edit(it) }
                }
                MotionSlider(stringResource(R.string.anim_motion_scale, (pose.scale * 100).roundToInt()),
                    pose.scale, 0.05f..5f, 1f) { edit(pose.copy(scale = it)) }
                MotionSlider(stringResource(R.string.anim_motion_rotate, pose.angle.roundToInt()),
                    pose.angle, -360f..360f, 0f) { edit(pose.copy(angle = it)) }
            } else {
                Text(stringResource(R.string.anim_motion_unavailable), color = Morandi.subText, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun MotionSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>,
                         reset: Float, change: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(96.dp), color = Morandi.text, fontSize = 12.sp)
        RevoSlider(value, change, modifier = Modifier.weight(1f).height(20.dp), valueRange = range)
        PaintingIconButton(
            R.drawable.ic_rotate_ccw,
            stringResource(R.string.common_reset),
            { change(reset) },
            size = 26.dp,
            iconSize = 15.dp,
        )
    }
}

@Composable
private fun MotionCurveMenu(pose: LayerPose, onSelect: (LayerPose) -> Unit) {
    val ease = pose.ease
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        MotionCurveDialog(pose.curve, dismiss = { editing = false }) {
            editing = false
            onSelect(pose.copy(ease = MotionEase.CUSTOM, curve = it))
        }
    }
    var open by remember { mutableStateOf(false) }
    val labels = listOf(R.string.anim_motion_linear, R.string.anim_motion_in, R.string.anim_motion_out,
        R.string.anim_motion_smooth, R.string.anim_motion_hold, R.string.anim_motion_custom)
    Box {
        RevoTextButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_chevron_down), null, Modifier.size(16.dp))
            Text(stringResource(labels[ease.ordinal]), fontSize = 12.sp)
        }
        RevoDropdownMenu(open, { open = false }) {
            for (item in MotionEase.entries) {
                RevoDropdownMenuItem(stringResource(labels[item.ordinal]), {
                    open = false
                    if (item == MotionEase.CUSTOM) editing = true else onSelect(pose.copy(ease = item))
                },
                    selected = item == ease, leadingIcon = {
                        Canvas(Modifier.size(22.dp)) {
                            var p = Offset(0f, size.height)
                            for (i in 1..24) {
                                val t = i / 24f
                                val next = Offset(size.width * t, size.height * (1f - item.map(t.toDouble(), pose.curve)))
                                drawLine(Morandi.accent, p, next, 1.6.dp.toPx())
                                p = next
                            }
                        }
                    })
            }
        }
    }
}
