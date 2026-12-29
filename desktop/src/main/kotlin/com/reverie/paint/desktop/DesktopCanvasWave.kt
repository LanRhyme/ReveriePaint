// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toIntSize
import com.reverie.paint.model.DistortionWavePalette
import com.reverie.paint.model.DistortionWaveStyle
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.model.WaveFront
import com.reverie.paint.model.WaveOffset
import com.reverie.paint.model.WaveParticle
import com.reverie.paint.model.WaveRect
import com.reverie.paint.model.WaveRgb
import com.reverie.paint.model.WaveSize
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.WaveLoadingHint
import com.reverie.paint.studio.drawWaveFrame
import com.reverie.paint.studio.drawWaveParticles
import com.reverie.paint.studio.home.rememberGalleryGridState
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.project_creating_canvas
import com.reverie.paint.studio.resources.project_loading_progress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

internal fun StudioState.canvasWaveEnabled() = appearance.canvasOpenWaveEnabled &&
    appearance.speed != UiAnimationSpeed.OFF

internal fun Rect.inViewport(size: IntSize): Boolean = isFinite && !isEmpty &&
    left >= -24f && top >= -24f && right <= size.width + 24f && bottom <= size.height + 24f

internal enum class CanvasEntrance(val usesWave: Boolean) {
    Document(true), CreationPage(true), QuickCreate(false), Import(false), DirectOpen(false),
}

// Keep the opening rectangle as a fallback when the most recent save is not visible.
internal data class CanvasCard(val key: String, val openedAt: Rect, val focus: Offset? = null) {
    fun returnBounds(grid: LazyGridState, viewport: IntSize): Rect {
        // RevoUI measures the covered gallery but skips placement. boundsInRoot() still
        // refers to the old column after a resize. Read the latest measured grid instead.
        val layout = grid.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.key == key } ?: return openedAt
        val inset = (viewport.width - layout.viewportSize.width) / 2
        val left = (inset + item.offset.x).toFloat()
        val top = (item.offset.y - layout.viewportStartOffset).toFloat()
        val card = Rect(left, top, left + item.size.width, top + item.size.height)
        val visible = card.intersect(Rect(0f, 0f, viewport.width.toFloat(), viewport.height.toFloat()))
        return visible.takeUnless { it.isEmpty } ?: openedAt
    }
}

internal fun galleryReturnCard(opened: CanvasCard?, savedKey: String?): CanvasCard? =
    if (savedKey == null) opened else CanvasCard(savedKey, opened?.openedAt ?: Rect.Zero)

internal data class PendingCanvas(
    val entrance: CanvasEntrance, val card: Rect? = null, val focus: Offset? = null,
) {
    // A retry of the same card has identical geometry but needs a fresh frame clock.
    val token = Any()
}

private const val GALLERY_WAVE_TIMEOUT_NS = 18_000_000_000L
private const val SLOW_LOAD_HINT_MS = 600L

/** Android stops waiting for the gallery wave, but the engine still owns the load and its result. */
@Composable
internal fun rememberGalleryWaveTimeout(
    showingCanvas: Boolean, enabled: Boolean, request: () -> PendingCanvas?,
): Boolean {
    val pending = if (showingCanvas) null else request()
    var expired by remember { mutableStateOf<PendingCanvas?>(null, referentialEqualityPolicy()) }
    if (enabled && pending?.entrance == CanvasEntrance.Document) {
        LaunchedEffect(pending.token) {
            val start = withFrameNanos { it }
            // Unlike particle movement, this limit is measured in unscaled frame time.
            do {
                val elapsed = withFrameNanos { it } - start
            } while (elapsed < GALLERY_WAVE_TIMEOUT_NS)
            // A result published on the deadline frame takes precedence over the timeout.
            if (request() === pending) expired = pending
        }
    }
    // Carry the result across publication of the canvas, never across a failure or a new request.
    if (!showingCanvas && expired != null && expired !== pending) SideEffect { expired = null }
    return expired != null && (showingCanvas || expired === pending)
}

private fun IntSize.waveBounds(entrance: CanvasEntrance, card: Rect?, density: Float) =
    if (entrance == CanvasEntrance.CreationPage) creationWaveBounds(density) else card?.takeIf { it.inViewport(this) }

// Android tryCreateCanvas(null) uses a 120 x 48 dp button centered at 85% of the viewport.
// It is not a gallery card. Do not reuse its location when closing the canvas.
internal fun IntSize.creationWaveBounds(density: Float): Rect? {
    if (width < 16 || height < 16) return null
    val x = width / 2f
    val y = height * .85f
    return Rect(x - 60f * density, y - 24f * density, x + 60f * density, y + 24f * density)
}

/** Keep the document alive until RevoUI captures it or the outgoing canvas finishes fading. */
@Composable
internal fun DesktopCanvasStage(
    controller: DesktopController,
    background: @Composable (returning: Boolean, covered: Boolean, grid: LazyGridState) -> Unit,
    content: @Composable () -> Unit,
) {
    val state = controller.state
    val grid = rememberGalleryGridState(controller.prefs.galleryFolders.current)
    var leaving by remember { mutableStateOf(false) }
    var remeasuring by remember { mutableStateOf(false) }
    val activeGrid by rememberUpdatedState(grid)
    DisposableEffect(controller) {
        controller.requestCanvasReturn = {
            // Even an instant return needs the saved card in the right slot on the very first frame.
            val saved = controller.session.savedArtwork
            val scan = controller.galleryScan
            val updated = if (saved != null) scan.afterSave(controller.prefs.gallery, saved) else scan
            val gridChanged = updated != scan && controller.homeTab == 1
            if (gridChanged) activeGrid.beforeGalleryBatch()
            controller.galleryScan = updated
            if (state.appearance.speed == UiAnimationSpeed.OFF) {
                controller.session.returnHome()
            } else {
                state.busy = true
                if (gridChanged && state.canvasWaveEnabled()) remeasuring = true else leaving = true
            }
        }
        onDispose { controller.requestCanvasReturn = null }
    }
    if (remeasuring) LaunchedEffect(Unit) {
        // Save-and-return can happen in the same event. Let the covered grid measure the new keys first.
        withFrameNanos { }
        remeasuring = false
        leaving = true
    }
    var mounted by remember { mutableStateOf(false) }
    val creatingOverCanvas = controller.painting && controller.modal == Modal.New
    val showingCanvas = controller.painting && !creatingOverCanvas
    val pending = if (showingCanvas) null else controller.session.pendingCanvas
    val galleryTimedOut = rememberGalleryWaveTimeout(showingCanvas, state.canvasWaveEnabled()) {
        controller.session.pendingCanvas
    }
    var gatheringStart by remember { mutableStateOf<Long?>(null) }
    // Forget the previous clock on failure, cancellation, return or a different loading request.
    if (!showingCanvas) LaunchedEffect(pending?.token) { gatheringStart = null }
    if (leaving && !mounted) {
        LaunchedEffect(Unit) {
            state.busy = false
            controller.session.returnHome()
            snapshotFlow { state.busy }.first { !it }
            leaving = false
        }
    }
    Box(Modifier.fillMaxSize()) {
        DesktopCanvasReveal(
            state, showingCanvas && !leaving,
            creatingOverCanvas = creatingOverCanvas, canvasIdentity = controller.session.canvasIdentity,
            card = controller.session.canvasCard?.openedAt,
            focus = controller.session.canvasCard?.focus, galleryTimedOut = galleryTimedOut,
            gatheringStart = if (galleryTimedOut) null else gatheringStart,
            returnCard = if (leaving && controller.homeTab == 1) {
                { viewport ->
                    galleryReturnCard(controller.session.canvasCard, controller.session.savedArtwork?.key)
                        ?.returnBounds(grid, viewport)
                }
            } else null,
            retainBackground = true, entrance = controller.session.canvasEntrance,
            background = { exiting ->
                // The outgoing create page stays visible until the plain fade finishes.
                // Android suppresses the gallery card cascade only during a reverse wave.
                val waveReturn = leaving && state.canvasWaveEnabled()
                val covered = !creatingOverCanvas && mounted && !exiting && (!leaving || waveReturn)
                if (!covered || controller.homeTab == 1) background(waveReturn, covered, grid)
            },
        ) {
            DisposableEffect(Unit) {
                mounted = true
                onDispose { mounted = false }
            }
            content()
        }
        CanvasLoadingHint(
            state, pending, onGatheringStart = { gatheringStart = it },
            galleryTimedOut = galleryTimedOut,
            showingCanvas = showingCanvas,
            capturing = showingCanvas && !mounted && !leaving, returning = leaving || remeasuring,
        )
    }
}

@Composable
internal fun BoxScope.CanvasLoadingHint(
    state: StudioState, pending: PendingCanvas?, capturing: Boolean = false, returning: Boolean = false,
    galleryTimedOut: Boolean = false, showingCanvas: Boolean = false,
    onGatheringStart: (Long) -> Unit = {},
) {
    val waiting = pending != null
    // The old gallery remains clickable between publishing the tiles and mounting the canvas.
    // RevoUI takes over input blocking once its snapshot has been captured.
    if (waiting || capturing || returning) {
        Box(Modifier.matchParentSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        })
    }
    // Keep the outgoing light and message only for a successful handoff. On failure the
    // gallery is interactive again and must have no frozen card or pill over it.
    var last by remember { mutableStateOf<PendingCanvas?>(null, referentialEqualityPolicy()) }
    val request = pending ?: last?.takeIf { (capturing || showingCanvas) && !returning }
    if (last !== request) SideEffect { last = request }
    if (request != null) key(request.token) {
        var slow by remember { mutableStateOf(false) }
        val wave = state.canvasWaveEnabled() && request.entrance.usesWave
        if (wave && !galleryTimedOut) {
            val speed = state.appearance.speed
            val style = remember(speed) { DistortionWaveStyle.forSpeed(speed, cornerRadiusDp = 32f) }
            val active = waiting || capturing
            if (resumesWaveGathering) {
                if (active) CanvasGathering(request, style, true, onGatheringStart) { slow = true }
            } else {
                // 0.1.2 starts gathering again on mount. Fade the last frame using the
                // same smoothstep as its incoming glow, without advancing two clocks.
                val duration = (style.anticipation * 1000).toInt()
                AnimatedVisibility(
                    visible = active, modifier = Modifier.matchParentSize(), enter = EnterTransition.None,
                    exit = fadeOut(tween(duration, easing = { WaveFront.smooth(0f, 1f, it) })),
                ) {
                    CanvasGathering(request, style, active, onGatheringStart) { slow = true }
                }
            }
        } else if (!wave && waiting) LaunchedEffect(Unit) {
            // Direct opens and disabled animations don't have a gathering frame clock.
            delay(SLOW_LOAD_HINT_MS)
            slow = true
        }
        val colors = RevoTheme.colors
        WaveLoadingHint(waiting && slow, colors.panelHi, colors.accent, colors.text) {
            val creating = request.entrance == CanvasEntrance.CreationPage ||
                request.entrance == CanvasEntrance.QuickCreate
            stringResource(if (creating) Res.string.project_creating_canvas else Res.string.project_loading_progress)
        }
    }
}

/** Use the same pre-launch frame as Android until the engine publishes the first tiles. */
@Composable
private fun CanvasGathering(
    request: PendingCanvas, style: DistortionWaveStyle, active: Boolean, onStart: (Long) -> Unit, onSlow: () -> Unit,
) {
    val accent = RevoTheme.colors.accent
    val dark = RevoTheme.current.dark
    val palette = remember(accent, dark) {
        DistortionWavePalette.fromMorandiAccent(WaveRgb(accent.red, accent.green, accent.blue), dark)
    }
    val particles = remember(style) { List(style.particleCount) { WaveParticle(it, style) } }
    val path = remember { Path() }
    val position = remember { FloatArray(2) }
    var seconds by remember { mutableFloatStateOf(0f) }
    // On a fast load the outgoing content may already be fading before its first draw.
    // Freeze the last frame instead of starting a second gathering over the reveal.
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        val start = withFrameNanos { it }
        onStart(start)
        var announced = false
        do {
            val elapsed = withFrameNanos { it } - start
            if (!announced && elapsed >= SLOW_LOAD_HINT_MS * 1_000_000L) {
                announced = true
                onSlow()
            }
            if (scale > 0f) seconds = elapsed / 1_000_000_000f / scale
        } while (scale > 0f || !announced)
    }
    Canvas(Modifier.fillMaxSize()) {
        if (size.width < 16f || size.height < 16f || seconds <= 0f) return@Canvas
        val bounds = size.toIntSize().waveBounds(request.entrance, request.card, density)
        val rect = bounds?.let { WaveRect(it.left, it.top, it.right, it.bottom).scaleBy(1f / density) }
        val viewport = WaveSize(size.width / density, size.height / density)
        val focus = if (rect == null) null else request.focus?.let { WaveOffset(it.x / density, it.y / density) }
        val front = WaveFront.gathering(seconds, rect, viewport, style, focus)
        drawWaveFrame(size.width, size.height, density, front, style, palette, null, path)
        drawWaveParticles(particles, front, density, position)
    }
}

/** Reuse RevoUI for waves, switch pages for a fade, and reset both for an instant switch. */
private class RevealIdentity {
    data class Target(val host: Any, val page: Boolean, val wave: Boolean)

    private var host = Any()
    private var page = false
    private var coveredCanvas: Any? = null

    fun switch(creatingOverCanvas: Boolean, canvasIdentity: Any?, useWave: Boolean, animate: Boolean): Target {
        // Opening Ctrl+N or cancelling back to its original document is an immediate page swap.
        // Only a successful replacement should reveal the new canvas from the creation page.
        val instant = creatingOverCanvas || (coveredCanvas != null && coveredCanvas === canvasIdentity)
        coveredCanvas = if (creatingOverCanvas) canvasIdentity else null
        val wave = !instant && useWave
        val fade = !instant && !wave && animate
        // Reuse the outgoing slot when a fade is reversed before it finishes.
        if (fade) page = !page else if (!wave) host = Any()
        return Target(host, page, wave)
    }
}

@Composable
internal fun DesktopCanvasReveal(
    state: StudioState, visible: Boolean, card: Rect?, retainBackground: Boolean = false,
    entrance: CanvasEntrance = CanvasEntrance.Document,
    returnCard: ((IntSize) -> Rect?)? = null,
    focus: Offset? = null, gatheringStart: Long? = null,
    creatingOverCanvas: Boolean = false, canvasIdentity: Any? = null,
    galleryTimedOut: Boolean = false,
    background: @Composable (exiting: Boolean) -> Unit, content: @Composable () -> Unit,
) {
    val identity = remember { RevealIdentity() }
    // Only sample preferences on navigation. Toggling a setting must not remount the active page.
    val (host, page, wave) = remember(visible) {
        val lateOpen = visible && galleryTimedOut && entrance == CanvasEntrance.Document
        identity.switch(
            creatingOverCanvas, canvasIdentity,
            useWave = !lateOpen && state.canvasWaveEnabled() && (!visible || entrance.usesWave),
            animate = !lateOpen && state.appearance.speed != UiAnimationSpeed.OFF,
        )
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    key(host) {
        AnimatedContent(
            targetState = page,
            // The Android window background shows through while both pages are translucent.
            modifier = Modifier.background(Color(0xFF141416)),
            transitionSpec = {
                // Match MainActivity. Only the home/create page scales, keeping the drawing surface fixed.
                if (visible) {
                    (fadeIn(tween(160)) togetherWith (fadeOut(tween(180)) + scaleOut(tween(220), 1.08f))).using(null)
                } else {
                    val settle = scaleIn(
                        initialScale = 1.08f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                    ((fadeIn(tween(260)) + settle) togetherWith fadeOut(tween(180))).using(null)
                }
            },
        ) { current ->
            val exiting = current != page
            if (exiting && wave) return@AnimatedContent
            val painting = visible != exiting
            CanvasSceneTransition(
                focus = if (painting) focus else null, gatheringStart = if (painting) gatheringStart else null,
                creating = painting && entrance == CanvasEntrance.CreationPage,
                visible = painting, retainBackground = retainBackground,
                modifier = Modifier.fillMaxSize().onSizeChanged { viewport = it },
                sourceBounds = viewport.waveBounds(
                    if (painting) entrance else CanvasEntrance.Document,
                    returnCard?.invoke(viewport) ?: card, LocalDensity.current.density,
                ),
                background = {
                    // Never attach one retained gallery grid to two layouts during a page fade.
                    if (!painting || (!exiting && transition.currentState == EnterExitState.Visible)) {
                        background(exiting)
                    }
                },
                content = content,
            )
        }
    }
}
