/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class AnimationAudioClipsTest {
    @Test
    fun `位置元数据可编解码并忽略损坏条目`() {
        val clips = listOf(
            AudioClip("a.mp3", 12, 48),
            AudioClip("b.wav", 90, 120),
        )

        assertEquals(clips, AnimationAudioClips.decode(AnimationAudioClips.encode(clips).decodeToString()))
        assertEquals(
            listOf(AudioClip("valid.mp3", 3, 9)),
            AnimationAudioClips.decode("broken\nvalid.mp3\t3\t9\nempty\t-1\t2"),
        )
    }

    @Test
    fun `对齐工程资源时保留已有位置并给旧音频补默认长度`() {
        val result = AnimationAudioClips.reconcile(
            clips = listOf(AudioClip("kept.mp3", 24, 60), AudioClip("gone.mp3", 99, 99)),
            names = listOf("kept.mp3", "legacy.wav"),
            fps = 12,
        )

        assertEquals(
            listOf(AudioClip("kept.mp3", 24, 60), AudioClip("legacy.wav", 0, 48)),
            result,
        )
    }

    @Test
    fun `拖动只改变指定音频并且起始帧不小于零`() {
        val original = listOf(AudioClip("a.mp3", 10, 20), AudioClip("b.wav", 40, 30))

        assertEquals(
            listOf(AudioClip("a.mp3", 0, 20), AudioClip("b.wav", 40, 30)),
            AnimationAudioClips.withStart(original, "a.mp3", -4),
        )
        assertEquals(listOf(original.last()), AnimationAudioClips.without(original, "a.mp3"))
    }

    @Test
    fun `空音频列表编码为换行符以兼容原生资源写入并可解码回空列表`() {
        val encoded = AnimationAudioClips.encode(emptyList())
        assertEquals("\n", encoded.decodeToString())
        assertEquals(emptyList<AudioClip>(), AnimationAudioClips.decode(encoded.decodeToString()))
    }

    @Test
    fun `7列TSV完整往返编解码保留裁切静音与音量`() {
        val clips = listOf(
            AudioClip(
                name = "bgm.mp3",
                startFrame = 10,
                durationFrames = 30,
                sourceDurationFrames = 60,
                trimOffsetFrames = 12,
                muted = true,
                volume = 0.65f,
            ),
            AudioClip(
                name = "sfx.wav",
                startFrame = 0,
                durationFrames = 8,
                sourceDurationFrames = 8,
                trimOffsetFrames = 0,
                muted = false,
                volume = 1.0f,
            ),
        )

        val encoded = AnimationAudioClips.encode(clips).decodeToString()
        assertEquals(clips, AnimationAudioClips.decode(encoded))
    }

    @Test
    fun `旧版3列TSV与非法扩展字段可安全兼容解码`() {
        val raw = listOf(
            "legacy.mp3\t5\t24",
            "clamped.wav\t2\t10\t5\t4\t1\t1.8",
            "neg_trim.ogg\t0\t12\t20\t-3\t0\t-0.5",
        ).joinToString("\n")

        val decoded = AnimationAudioClips.decode(raw)
        assertEquals(
            listOf(
                AudioClip("legacy.mp3", 5, 24, sourceDurationFrames = 24, trimOffsetFrames = 0, muted = false, volume = 1.0f),
                AudioClip("clamped.wav", 2, 10, sourceDurationFrames = 14, trimOffsetFrames = 4, muted = true, volume = 1.0f),
                AudioClip("neg_trim.ogg", 0, 12, sourceDurationFrames = 20, trimOffsetFrames = 0, muted = false, volume = 0.0f),
            ),
            decoded,
        )
    }

    @Test
    fun `左裁切联动起始帧与裁切偏移并保持右边界与非负约束`() {
        val base = listOf(AudioClip("a.mp3", startFrame = 10, durationFrames = 20, sourceDurationFrames = 20, trimOffsetFrames = 0))

        // 向右裁切 5 帧
        val trimmedIn = AnimationAudioClips.withTrimLeft(base, "a.mp3", 5)
        assertEquals(
            listOf(AudioClip("a.mp3", startFrame = 15, durationFrames = 15, sourceDurationFrames = 20, trimOffsetFrames = 5)),
            trimmedIn,
        )

        // 向左还原 3 帧
        val restored = AnimationAudioClips.withTrimLeft(trimmedIn, "a.mp3", -3)
        assertEquals(
            listOf(AudioClip("a.mp3", startFrame = 12, durationFrames = 18, sourceDurationFrames = 20, trimOffsetFrames = 2)),
            restored,
        )

        // 向左超界还原受 trimOffsetFrames >= 0 限制
        val clampedAtTrimZero = AnimationAudioClips.withTrimLeft(trimmedIn, "a.mp3", -20)
        assertEquals(
            listOf(AudioClip("a.mp3", startFrame = 10, durationFrames = 20, sourceDurationFrames = 20, trimOffsetFrames = 0)),
            clampedAtTrimZero,
        )

        // 向左还原受 startFrame >= 0 限制
        val nearZero = listOf(AudioClip("a.mp3", startFrame = 2, durationFrames = 15, sourceDurationFrames = 20, trimOffsetFrames = 5))
        assertEquals(
            listOf(AudioClip("a.mp3", startFrame = 0, durationFrames = 17, sourceDurationFrames = 20, trimOffsetFrames = 3)),
            AnimationAudioClips.withTrimLeft(nearZero, "a.mp3", -5),
        )

        // 向右过度裁切保持 durationFrames >= 1
        assertEquals(
            listOf(AudioClip("a.mp3", startFrame = 29, durationFrames = 1, sourceDurationFrames = 20, trimOffsetFrames = 19)),
            AnimationAudioClips.withTrimLeft(base, "a.mp3", 100),
        )
    }

    @Test
    fun `右裁切受最小1帧与剩余源时长约束`() {
        val base = listOf(AudioClip("a.mp3", startFrame = 5, durationFrames = 10, sourceDurationFrames = 20, trimOffsetFrames = 6))

        assertEquals(1, AnimationAudioClips.withTrimRight(base, "a.mp3", 0).first().durationFrames)
        assertEquals(12, AnimationAudioClips.withTrimRight(base, "a.mp3", 12).first().durationFrames)
        // 最大可用时长 = 20 - 6 = 14
        assertEquals(14, AnimationAudioClips.withTrimRight(base, "a.mp3", 30).first().durationFrames)
    }

    @Test
    fun `静音切换与音量限幅只作用于目标片段`() {
        val base = listOf(AudioClip("a.mp3", 0, 10), AudioClip("b.wav", 10, 10))

        val muted = AnimationAudioClips.withMuted(base, "a.mp3", true)
        assertEquals(true, muted[0].muted)
        assertEquals(false, muted[1].muted)

        val volHigh = AnimationAudioClips.withVolume(base, "a.mp3", 2.5f)
        assertEquals(1.0f, volHigh[0].volume)
        assertEquals(1.0f, volHigh[1].volume)

        val volLow = AnimationAudioClips.withVolume(base, "b.wav", -0.2f)
        assertEquals(1.0f, volLow[0].volume)
        assertEquals(0.0f, volLow[1].volume)

        val volNaN = AnimationAudioClips.withVolume(volLow, "a.mp3", Float.NaN)
        assertEquals(1.0f, volNaN[0].volume)
    }
}
