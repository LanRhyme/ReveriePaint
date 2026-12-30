// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import kotlin.test.*

class AnimationMotionCodecTest {
    private val model = AnimationMotionModel
    private val pose = LayerPose(0x010203, 1f, -2.5f, 0.5f, 360f, Float.fromBits(Int.MIN_VALUE), 2f, MotionEase.HOLD)
    private val fields = "03020100 0000803f 000020c0 0000003f 0000b443 00000080 00000040"

    private fun hex(value: String) =
        value.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun bothLittleEndianLayoutsMatchIndependentAndroidRecordsIncludingNegativeZero() {
        val v1 = hex("01 $fields 04000000")
        assertContentEquals(v1, model.encode(listOf(pose)))
        assertEquals(listOf(pose), model.decode(v1))
        val custom = pose.copy(ease = MotionEase.CUSTOM, curve = MotionBezier(.25f, .75f, 1f, 0f))
        val v2 = hex("02 $fields 05000000 0000803e 0000403f 0000803f 00000000")
        assertContentEquals(v2, model.encode(listOf(custom)))
        assertEquals(listOf(custom), model.decode(v2))
        val preset = custom.copy(ease = MotionEase.IN)
        assertEquals(listOf(preset), model.decode(model.encode(listOf(preset))))
        assertEquals(2, model.encode(listOf(preset)).first().toInt())
    }

    @Test fun rejectDamagedRecordsWithoutSkippingKeysOrReordering() {
        val bytes = model.encode(listOf(pose))
        for (invalid in listOf(
            null, byteArrayOf(), bytes.copyOf(1), bytes.copyOf(32), bytes.copyOf(34),
            hex("01 $fields 05000000"), hex("01 $fields ffffffff"), hex("03 $fields 03000000"),
            hex("02 $fields 05000000 0000803e 0000403f 0000803f 0000c07f"),
            model.encode(listOf(pose, pose)), model.encode(listOf(pose, pose.copy(frame = 1))),
            ByteArray(model.MAX_BYTES + 48).apply { this[0] = 2 },
        )) assertTrue(model.decode(invalid).isEmpty())
        for (bad in listOf(
            pose.copy(frame = -1), pose.copy(frame = 1_000_001), pose.copy(tx = Float.POSITIVE_INFINITY),
            pose.copy(px = Float.NaN), pose.copy(scale = .009f), pose.copy(angle = -1_000_001f),
            pose.copy(curve = MotionBezier(y1 = -0.1f)),
        )) {
            assertFalse(model.valid(listOf(bad)))
            assertTrue(model.decode(model.encode(listOf(bad))).isEmpty())
        }
    }

    @Test fun editingAtCapacityAllowsReplacementAndRemovalButNeverAnUnorderedAppend() {
        val keys = List(model.LIMIT) { pose.copy(frame = it, ease = MotionEase.CUSTOM) }
        val bytes = model.encode(keys)
        assertEquals(model.MAX_BYTES, bytes.size)
        assertEquals(keys, model.decode(bytes))
        assertSame(keys, model.edit(keys, pose.frame, pose))
        val replacement = pose.copy(frame = 1, tx = 9f)
        val edited = model.edit(keys, 1, replacement)
        assertEquals(replacement, edited[1])
        assertEquals(model.LIMIT - 1, model.edit(edited, 1, null).size)
        assertEquals(1f, keys[1].tx)
    }

    @Test fun leftCurvePreservesMultipleTurnsAndReanchoringInParentSpace() {
        val a = LayerPose(0, px = 8f, py = 7f, ease = MotionEase.CUSTOM, curve = MotionBezier(0f, 1f, 0f, 1f))
        val b = a.copy(frame = 8, tx = 16f, ty = -24f, angle = 720f, scale = 3f, px = 0f, py = 15f)
        val sample = assertNotNull(model.at(listOf(a, b), 1))
        assertEquals(LayerPose(1, 14f, -21f, 2.75f, 630f, 1f, 14f, a.ease, a.curve), sample)
        val anchor = Point2D(25f, -19f)
        val parent = pose.copy(angle = 33f)
        val edited = sample.anchorAt(parent.inverse(anchor))
        val point = Point2D(10f, 8f)
        assertTrue(parent.map(sample.map(point)).distanceTo(parent.map(edited.map(point))) < .001f)
        assertTrue(parent.map(edited.map(Point2D(edited.px, edited.py))).distanceTo(anchor) < .001f)
    }

    @Test fun previewResamplesInterpolatedIntervalsAndReusesHeldAndStaticExposures() {
        val start = LayerPose(3, px = 2f, py = 1f, ease = MotionEase.HOLD)
        val middle = start.copy(frame = 5, tx = 1f, ease = MotionEase.SMOOTH)
        val end = middle.copy(frame = 9, tx = 4f)
        val track = listOf(start, middle, end, end.copy(frame = 12), end.copy(frame = 14, tx = 5f))
        val timeline = RasterTimeline(12, 0, 16, 8, emptyList(), motion = mapOf(2 to track))
        assertEquals(listOf(0, 5, 6, 7, 8, 9, 13, 14), timeline.changeTimes())
        assertEquals(start.copy(frame = 0), timeline.motionAt(2, 0))
        assertEquals(start.copy(frame = 4), timeline.motionAt(2, 4))
        assertEquals(2.5f, timeline.motionAt(2, 7)?.tx)
        assertEquals(5f, timeline.motionAt(2, 16)?.tx)
        assertNull(timeline.motionAt(1, 4))
        val other = listOf(middle.copy(frame = 7), end.copy(frame = 11))
        val nested = timeline.copy(
            first = 7, last = 13, tracks = listOf(RasterTrack(1, listOf(RasterKeyframe(12)))),
            motion = timeline.motion + (1 to other),
        )
        assertEquals((7..13).toList(), nested.changeTimes())
    }
}
