// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.PuppetWarpGeometry
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Both hosts keep their own transform session and expose the same ordered actions in a scrollable row. */
@Composable
fun PaintingTransformTools(
    showNudge: Boolean,
    snap: Boolean,
    onFlip: (horizontal: Boolean) -> Unit,
    onRotate: (degrees: Float) -> Unit,
    onToggleNudge: () -> Unit,
    onToggleSnap: () -> Unit,
) {
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) },
        items = listOf(
            PaintingToolItem(true, Res.drawable.ic_flip_h, stringResource(Res.string.transform_flip_h)),
            PaintingToolItem(false, Res.drawable.ic_flip_v, stringResource(Res.string.transform_flip_v)),
        ),
        labelOverride = stringResource(Res.string.transform_flip),
        onSelect = onFlip,
    )
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) },
        items = listOf(
            PaintingToolItem(90f, Res.drawable.ic_rotate_cw, stringResource(Res.string.transform_rotate_cw)),
            PaintingToolItem(-90f, Res.drawable.ic_rotate_ccw, stringResource(Res.string.transform_rotate_ccw)),
            PaintingToolItem(180f, Res.drawable.ic_refresh, stringResource(Res.string.transform_rotate_180)),
        ),
        labelOverride = stringResource(Res.string.transform_rotate),
        onSelect = onRotate,
    )
    PaintingTransformNudgeToggle(showNudge, onClick = onToggleNudge)
    PaintingToolActionButton(
        painterResource(Res.drawable.ic_grid), stringResource(Res.string.transform_snap_label),
        active = snap, onClick = onToggleSnap,
    )
}

@Composable
fun PaintingTransformActionRow(
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    canApply: Boolean = true,
    options: @Composable () -> Unit,
) {
    val spacing = Arrangement.spacedBy(4.dp)
    Row(horizontalArrangement = spacing, verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
            horizontalArrangement = spacing,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options()
            PaintingToolActionButton(
                painterResource(Res.drawable.ic_refresh), stringResource(Res.string.settings_shortcut_reset),
                onClick = onReset,
            )
        }
        PaintingToolActionButton(
            painterResource(Res.drawable.ic_x), stringResource(Res.string.common_cancel),
            danger = true, onClick = onCancel,
        )
        PaintingToolActionButton(
            painterResource(Res.drawable.ic_check), stringResource(Res.string.common_done),
            primary = true, enabled = canApply, onClick = onApply,
        )
    }
}

@Composable
internal fun StudioTransformPanel(
    draft: TransformDraft,
    source: CanvasArea,
    allowAdvanced: Boolean,
    canApply: Boolean,
    onDetails: () -> Unit,
    onValues: () -> Unit,
    input: StudioTransformInput,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
    opacity: Float = 0.94f,
    panelModifier: Modifier = Modifier,
) {
    var showNudge by remember(draft) { mutableStateOf(false) }
    val motion = RevoTheme.motion
    Column(
        modifier, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PaintingTransformHint(input.operation, input.centered)
        // Measure the action row first, so it stays reachable in a short dock.
        AnimatedVisibility(
            visible = showNudge, modifier = Modifier.weight(1f, fill = false),
            enter = motion.expandEnter(), exit = motion.collapseExit(),
        ) {
            PaintingTransformNudge(
                onPressStart = draft::beginGesture, onNudge = draft::nudge,
                onPressEnd = { draft.endGesture() },
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        }
        PaintingToolFloatPanel(
            modifier = panelModifier, opacity = opacity, hover = Modifier.blockPainting(),
            background = toolPanelGlass(LocalToolGlass.current, opacity),
        ) {
            PaintingTransformActionRow(draft::reset, onCancel, onApply, canApply) {
                PaintingToolBubbleDropdown<TransformMode?, DrawableResource>(
                    iconPainter = { painterResource(it) },
                    items = listOfNotNull(
                        PaintingToolItem(
                            TransformMode.STANDARD, Res.drawable.ic_tf_standard,
                            stringResource(Res.string.transform_mode_standard),
                        ),
                        PaintingToolItem(
                            TransformMode.FREE, Res.drawable.ic_tf_free, stringResource(Res.string.transform_mode_free),
                        ),
                        if (allowAdvanced) PaintingToolItem(
                            TransformMode.PERSPECTIVE, Res.drawable.ic_tf_perspective,
                            stringResource(Res.string.transform_mode_perspective),
                        ) else null,
                        if (allowAdvanced) PaintingToolItem(
                            TransformMode.DISTORT, Res.drawable.ic_tf_distort,
                            stringResource(Res.string.transform_mode_distort),
                        ) else null,
                        if (allowAdvanced) PaintingToolItem(
                            TransformMode.PUPPET, Res.drawable.ic_tf_puppet,
                            stringResource(Res.string.transform_mode_puppet),
                        ) else null,
                        if (draft.value.affine) PaintingToolItem(
                            null, Res.drawable.ic_sliders, stringResource(Res.string.transform_numeric),
                        ) else null,
                    ),
                    selected = draft.mode,
                    onSelect = { if (it == null) onDetails() else draft.selectMode(it, source) },
                    active = true,
                )
                if (draft.value.hasFrame) {
                    PaintingToolActionButton(
                        painterResource(Res.drawable.ic_sliders), stringResource(Res.string.transform_values),
                        enabled = input.published == null, onClick = onValues,
                    )
                }
                val puppet = draft.value.puppet
                if (puppet != null) {
                    PaintingPuppetTools(
                        draft.showPuppetMesh, puppet.density, draft.selectedPin in puppet.pins.indices,
                        onToggleMesh = { draft.showPuppetMesh = !draft.showPuppetMesh },
                        onDensity = draft::setPuppetDensity,
                        onDepth = draft::changePinDepth,
                        onDelete = draft::deletePin,
                    )
                } else PaintingTransformTools(
                    showNudge = showNudge,
                    snap = draft.snap,
                    onFlip = { draft.flip(it, source) },
                    onRotate = { draft.rotate(it, source) },
                    onToggleNudge = { showNudge = !showNudge },
                    onToggleSnap = { draft.snap = !draft.snap },
                )
            }
        }
    }
}

@Composable
fun PaintingPuppetTools(
    showMesh: Boolean,
    density: Int,
    hasSelection: Boolean,
    onToggleMesh: () -> Unit,
    onDensity: (Int) -> Unit,
    onDepth: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    PaintingToolActionButton(
        painterResource(Res.drawable.ic_grid), stringResource(Res.string.transform_puppet_show_mesh),
        active = showMesh, onClick = onToggleMesh,
    )
    val icon = Res.drawable.ic_tf_puppet
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) },
        items = listOf(
            PaintingToolItem(
                PuppetWarpGeometry.DENSITY_SPARSE, icon, stringResource(Res.string.transform_puppet_density_sparse),
            ),
            PaintingToolItem(
                PuppetWarpGeometry.DENSITY_NORMAL, icon, stringResource(Res.string.transform_puppet_density_normal),
            ),
            PaintingToolItem(
                PuppetWarpGeometry.DENSITY_DENSE, icon, stringResource(Res.string.transform_puppet_density_dense),
            ),
        ),
        selected = density,
        labelOverride = stringResource(Res.string.transform_puppet_density),
        onSelect = onDensity,
    )
    if (!hasSelection) return
    PaintingToolActionButton(
        painterResource(Res.drawable.ic_arrow_up), stringResource(Res.string.transform_puppet_pin_forward),
        onClick = { onDepth(1) },
    )
    PaintingToolActionButton(
        painterResource(Res.drawable.ic_arrow_down), stringResource(Res.string.transform_puppet_pin_backward),
        onClick = { onDepth(-1) },
    )
    PaintingToolActionButton(
        painterResource(Res.drawable.ic_trash), stringResource(Res.string.transform_puppet_pin_delete),
        danger = true, onClick = onDelete,
    )
}
