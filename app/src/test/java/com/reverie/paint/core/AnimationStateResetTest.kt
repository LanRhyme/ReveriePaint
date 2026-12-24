/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.reverie.paint.model.AnimationLayerOps
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.TimelineViewMode
import java.io.File

class AnimationStateResetTest {
    @Test
    fun `long timelines load visible cards and held rows independently of the playhead`() {
        val refresh = FrameThumbRefresh()
        val times = List(80) { it * 10 }
        val cache = mapOf(1 to times, 2 to times)
        refresh.flipbookTrack = 2
        refresh.flipbookIndices = 78..80 // 末尾还有一个添加按钮
        refresh.sheetRows = 455..463
        fun visible(mode: TimelineViewMode) = refresh.visibleFrames(cache, mode, 124..135, 32).toSet()
        val pinned = setOf(1 to 0, 2 to 0, 1 to 30, 2 to 30)
        assertEquals(pinned + setOf(2 to 780, 2 to 790), visible(TimelineViewMode.FLIPBOOK))
        assertEquals(pinned + setOf(1 to 450, 2 to 450, 1 to 460, 2 to 460), visible(TimelineViewMode.XSHEET))
        assertEquals(pinned + setOf(1 to 120, 2 to 120, 1 to 130, 2 to 130), visible(TimelineViewMode.TIMELINE))
        refresh.flipbookIndices = 88..92
        assertEquals(pinned, visible(TimelineViewMode.FLIPBOOK))
    }

    @Test
    fun `overlapping thumbnail requests wait for publication and merge into one refresh`() {
        val anim = AnimationState()
        val first = anim.thumbRefresh
        assertTrue(first.begin())
        assertFalse(first.begin())
        assertFalse(first.begin())
        assertTrue(first.finish())
        assertTrue(first.begin())
        assertFalse(first.finish())

        assertTrue(first.begin())
        anim.reset()
        assertTrue(anim.thumbRefresh.begin())
        assertFalse(first.finish())
        assertFalse(anim.thumbRefresh.begin())
        assertTrue(anim.thumbRefresh.finish())
    }

    @Test
    fun `AnimationState reset returns all animation properties to clean defaults`() {
        val anim = AnimationState()

        // Simulate dirty animation state from a previous project
        anim.enabled = true
        anim.panelOpen = true
        anim.currentTime = 15
        anim.length = 48
        anim.framerate = 24
        anim.playbackStart = 5
        anim.playbackEnd = 30
        anim.isPlaying = true
        anim.playbackMode = AnimationPlaybackMode.PING_PONG
        anim.playbackDirection = -1
        anim.timelineViewMode = TimelineViewMode.FLIPBOOK
        anim.hasCustomPlaybackRange = true
        anim.selectedTrack = 2
        anim.selectedFrames = setOf(1, 2, 3)
        anim.isMultiSelectMode = true
        anim.scrollPx = 500f
        anim.emptyKeyframes = setOf(frameThumbKey(1, 3), frameThumbKey(2, 5))
        anim.layerOnionModes = mapOf(1 to 1, 2 to -1)
        anim.thumbRevision = 5
        anim.onionSkin = true
        anim.shiftTraceActive = true
        anim.audioAssets = listOf("bgm.mp3")
        anim.audioWaveforms = mapOf("bgm.mp3" to listOf(0.2f, 0.8f))
        anim.cachedAudioFiles = mapOf("bgm.mp3" to File("/tmp/bgm.mp3"))
        anim.keyframeCache = mapOf(1 to listOf(0, 5, 10))
        anim.lastFrameHold = mapOf(1 to 5)
        anim.keyframeTags = mapOf(1L to 2)
        anim.isTemporaryOnionSkin = true
        anim.isFlipPeeking = true
        anim.flipOriginalTime = 4
        anim.backgroundLayerId = 4242L
        anim.foregroundLayerId = 4343L
        anim.backgroundMarkerIndex = 7
        anim.foregroundMarkerIndex = 8
        anim.revision = 12
        anim.storyboard.cues = listOf(com.reverie.paint.model.SrtCue(0, 1000, "shot"))
        anim.storyboard.importing = true
        anim.storyboard.probed = true
        anim.storyboard.fps = 24
        anim.storyboard.singleFrameMode = true
        anim.storyboard.trackId = 123L
        anim.storyboard.trackIndex = 2
        anim.storyboard.frames = com.reverie.paint.model.SrtStoryboard.oneFrameShots(anim.storyboard.cues)
        val oldStoryboardGeneration = anim.storyboard.generation
        val oldPlayGen = anim.playGen

        // Call reset
        anim.reset()

        // Verify all states are reset
        assertTrue(anim.storyboard.cues.isEmpty())
        assertFalse(anim.storyboard.importing)
        assertFalse(anim.storyboard.probed)
        assertFalse(anim.storyboard.singleFrameMode)
        assertEquals(0L, anim.storyboard.trackId)
        assertEquals(-1, anim.storyboard.trackIndex)
        assertTrue(anim.storyboard.frames.isEmpty())
        assertEquals(DEFAULT_ANIMATION_FPS, anim.storyboard.fps)
        assertEquals(oldStoryboardGeneration + 1, anim.storyboard.generation)
        assertFalse(anim.enabled)
        assertFalse(anim.panelOpen)
        assertEquals(0, anim.currentTime)
        assertEquals(1, anim.length)
        assertEquals(DEFAULT_ANIMATION_FPS, anim.framerate)
        assertEquals(0, anim.playbackStart)
        assertEquals(0, anim.playbackEnd)
        assertFalse(anim.isPlaying)
        assertEquals(AnimationPlaybackMode.LOOP, anim.playbackMode)
        assertTrue(anim.loopPlayback)
        assertEquals(1, anim.playbackDirection)
        assertEquals(TimelineViewMode.TIMELINE, anim.timelineViewMode)
        assertFalse(anim.hasCustomPlaybackRange)
        assertEquals(-1, anim.selectedTrack)
        assertTrue(anim.selectedFrames.isEmpty())
        assertFalse(anim.isMultiSelectMode)
        assertEquals(0f, anim.scrollPx, 0.001f)
        assertTrue(anim.emptyKeyframes.isEmpty())
        assertTrue(anim.layerOnionModes.isEmpty())
        assertEquals(0, anim.thumbRevision)
        assertFalse(anim.onionSkin)
        assertFalse(anim.shiftTraceActive)
        assertTrue(anim.audioAssets.isEmpty())
        assertTrue(anim.audioWaveforms.isEmpty())
        assertTrue(anim.cachedAudioFiles.isEmpty())
        assertTrue(anim.keyframeCache.isEmpty())
        assertTrue(anim.lastFrameHold.isEmpty())
        assertTrue(anim.keyframeTags.isEmpty())
        assertFalse(anim.isTemporaryOnionSkin)
        assertFalse(anim.isFlipPeeking)
        assertEquals(-1, anim.flipOriginalTime)
        // 前景/背景标记必须一起清: 漏掉的话会把上一个工程的图层 id 带进新工程,
        // 而 id 是节点指针 —— 新工程里那个地址可能正好是另一个图层。
        assertEquals(AnimationLayerOps.NO_LAYER, anim.backgroundLayerId)
        assertEquals(AnimationLayerOps.NO_LAYER, anim.foregroundLayerId)
        assertEquals(-1, anim.backgroundMarkerIndex)
        assertEquals(-1, anim.foregroundMarkerIndex)
        assertEquals(13, anim.revision)
        assertEquals(oldPlayGen + 1, anim.playGen)
    }
}
