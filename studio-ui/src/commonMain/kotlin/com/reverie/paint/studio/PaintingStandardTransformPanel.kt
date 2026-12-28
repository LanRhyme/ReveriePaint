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
fun PaintingTransformFinishActions(
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onApply: () -> Unit,
    canApply: Boolean = true,
) {
    PaintingToolActionButton(
        painterResource(Res.drawable.ic_refresh), stringResource(Res.string.settings_shortcut_reset),
        onClick = onReset,
    )
    PaintingToolActionButton(
        painterResource(Res.drawable.ic_x), stringResource(Res.string.common_cancel),
        danger = true, onClick = onCancel,
    )
    PaintingToolActionButton(
        painterResource(Res.drawable.ic_check), stringResource(Res.string.common_done),
        primary = true, enabled = canApply, onClick = onApply,
    )
}

@Composable
internal fun StudioTransformPanel(
    draft: TransformDraft,
    source: CanvasArea,
    allowAdvanced: Boolean,
    canApply: Boolean,
    onDetails: () -> Unit,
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
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                        if (draft.value.affine) PaintingToolItem(
                            null, Res.drawable.ic_sliders, stringResource(Res.string.transform_numeric),
                        ) else null,
                    ),
                    selected = draft.mode,
                    onSelect = { if (it == null) onDetails() else draft.selectMode(it, source) },
                    active = true,
                )
                PaintingTransformTools(
                    showNudge = showNudge,
                    snap = draft.snap,
                    onFlip = { draft.flip(it, source) },
                    onRotate = { draft.rotate(it, source) },
                    onToggleNudge = { showNudge = !showNudge },
                    onToggleSnap = { draft.snap = !draft.snap },
                )
                PaintingTransformFinishActions(draft::reset, onCancel, onApply, canApply)
            }
        }
    }
}
