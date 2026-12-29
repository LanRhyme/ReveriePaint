// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.abs

@Stable
class GalleryCardMotion internal constructor(
    val tilt: GalleryCardTilt,
    press: State<Float>,
    selection: State<Float>,
    lift: State<Float>,
    hover: State<Float>,
    source: State<Float>,
    opacity: State<Float>,
    fan: State<Float>,
    selectionRing: State<Dp>,
    holdRing: State<Dp>,
    tint: State<Color>,
) {
    private val press by press
    private val selection by selection
    private val lift by lift
    private val hover by hover
    private val source by source
    private val holdRing by holdRing
    val opacity by opacity
    val fan by fan
    val selectionRing by selectionRing
    val tint by tint
    val artworkRing get() = maxOf(selectionRing, holdRing)
    val scale get() = press * selection * hover * lift * source
}

/** Keep independent springs when a lifted artwork crosses a folder or a merge target. */
@Composable
fun rememberGalleryCardMotion(
    interaction: InteractionSource,
    accent: Color,
    selected: Boolean,
    lifted: Boolean,
    dragging: Boolean,
    source: Boolean,
    folderHover: Boolean,
    artworkHover: Boolean,
): GalleryCardMotion {
    val motion = RevoTheme.motion
    val tilt = rememberGalleryCardTilt()
    val pressed by interaction.collectIsPressedAsState()
    val scaleSpec = motion.springSpec<Float>(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)
    val ringSpec = motion.springSpec<Dp>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
    val press = animateFloatAsState(
        if (pressed) .955f else 1f, motion.springSpec(.76f, 520f), label = "CardScaleAnim",
    )
    val selection = animateFloatAsState(if (selected) .96f else 1f, scaleSpec, label = "CardSelectScale")
    val lift = animateFloatAsState(if (lifted) 1.045f else 1f, scaleSpec, label = "CardHoldLift")
    val hover = animateFloatAsState(if (folderHover) 1.07f else 1f, scaleSpec, label = "FolderHoverScale")
    val drag = animateFloatAsState(if (source) .92f else 1f, motion.springSoft, label = "DragSourceScale")
    val opacity = animateFloatAsState(
        when {
            source -> .22f
            dragging && !folderHover && !artworkHover -> .8f
            else -> 1f
        },
        motion.exitTween(150), label = "DragFocusAlpha",
    )
    val fan = animateFloatAsState(
        if (pressed || folderHover) 1f else 0f, motion.springSpec(.62f, 360f), label = "FanPress",
    )
    val selectionRing = animateDpAsState(if (selected) 2.5.dp else 0.dp, ringSpec, label = "CardBorderWidth")
    val holdRing = animateDpAsState(if (lifted) 2.dp else 0.dp, ringSpec, label = "CardHoldRing")
    val tint = animateColorAsState(
        if (selected) accent.copy(alpha = .16f) else Color.Transparent, motion.exitTween(180), label = "CardSelectTint",
    )
    return remember(tilt, press, selection, lift, hover, drag, opacity, fan, selectionRing, holdRing, tint) {
        GalleryCardMotion(tilt, press, selection, lift, hover, drag, opacity, fan, selectionRing, holdRing, tint)
    }
}

/** Read transforms during layer updates so motion alone does not recompose the card content. */
fun Modifier.galleryCardLayer(
    key: String,
    entrance: Animatable<Float, AnimationVector1D>,
    card: GalleryCardMotion,
): Modifier {
    val angle = (abs(key.hashCode() % 5) - 2) * 1.1f
    return graphicsLayer {
        val enter = entrance.value.coerceIn(0f, 1f)
        alpha = (enter * 1.35f).coerceIn(0f, 1f) * card.opacity
        scaleX = (.9f + .1f * enter) * card.scale
        scaleY = scaleX
        rotationZ = (1f - enter) * angle
        rotationX = card.tilt.rotationX
        rotationY = card.tilt.rotationY
        cameraDistance = 12f * density
        translationY = (1f - enter) * 16.dp.toPx()
    }
}
