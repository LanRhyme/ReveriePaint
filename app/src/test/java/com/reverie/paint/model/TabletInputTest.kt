/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.model

import com.reverie.paint.model.TabletInputRoute.CONSUME
import com.reverie.paint.model.TabletInputRoute.MAP
import com.reverie.paint.model.TabletInputRoute.PASS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabletInputTest {
    private val pen = TabletInputNode(21, 0x056a, 100, pen = true, mouse = false, absolute = true)
    private val alias = pen.copy(id = 22, pen = false, mouse = true)
    private val other = pen.copy(id = 31, product = 101)
    private val devices = TabletInputs(listOf(other, alias, pen), pen.vendor, pen.product)

    @Test
    fun `system mode uses the paired pen ranges and ignores its compatibility mouse`() {
        assertEquals(pen, devices.primary)
        assertEquals(MAP, devices.route(pen.id, true, false))
        assertEquals(CONSUME, devices.route(alias.id, true, false))
        assertEquals(PASS, devices.route(other.id, true, false))
        val mouseOnly = TabletInputs(listOf(alias), pen.vendor, pen.product)
        assertEquals(MAP, mouseOnly.route(alias.id, true, false))
    }

    @Test
    fun `USB excludes only the same board even if claiming the interface removed the pen node`() {
        assertEquals(CONSUME, devices.route(pen.id, true, true))
        assertEquals(CONSUME, devices.route(alias.id, true, true))
        assertEquals(PASS, devices.route(other.id, true, true))
        val remaining = TabletInputs(listOf(other, alias.copy(absolute = false)), pen.vendor, pen.product)
        assertNull(remaining.primary)
        assertEquals(CONSUME, remaining.route(alias.id, true, true))
        assertEquals(PASS, remaining.route(other.id, true, true))
        assertEquals(PASS, remaining.route(0, true, true))
    }

    @Test
    fun `disabling adaptation or reconnecting with different ids never traps previous devices`() {
        for (id in listOf(pen.id, alias.id, other.id)) {
            assertEquals(PASS, devices.route(id, false, true))
            assertEquals(PASS, devices.route(id, false, false))
        }
        val fresh = TabletInputs(listOf(pen.copy(id = 40), alias.copy(id = 41)), pen.vendor, pen.product)
        assertEquals(PASS, fresh.route(pen.id, true, false))
        assertEquals(PASS, fresh.route(alias.id, true, true))
        assertEquals(MAP, fresh.route(40, true, false))
        assertEquals(CONSUME, fresh.route(41, true, false))
    }

    @Test
    fun `missing USB identity never pairs a generic mouse by zero ids`() {
        val inputs = TabletInputs(listOf(pen.copy(vendor = 0), alias.copy(vendor = 0)), 0, 0)
        assertEquals(MAP, inputs.route(pen.id, true, false))
        assertEquals(PASS, inputs.route(alias.id, true, false))
        assertEquals(PASS, inputs.route(pen.id, true, true))
    }

    private val transform = TabletMotionTransform()

    private fun point(x: Float, y: Float, expectedX: Float, expectedY: Float) {
        val out = FloatArray(4)
        transform.map(x, y, out)
        assertEquals(expectedX, out[0], .01f)
        assertEquals(expectedY, out[1], .01f)
    }

    private fun fullScreen(maxX: Float, maxY: Float, width: Float, height: Float) = transform.configure(
        0f, maxX, 0f, maxY, width, height, 0f, 0f, width, height, 1.6f,
        TabletRotationMode.DEG_0, TabletAspectMode.STRETCH_FILL,
    )

    @Test
    fun `half width landscape expands even at zero degrees and portrait restores system passthrough`() {
        assertTrue(fullScreen(1280f, 1600f, 2560f, 1600f))
        point(0f, 0f, 0f, 0f)
        point(320f, 800f, 640f, 800f)
        point(960f, 1200f, 1920f, 1200f)
        assertFalse(fullScreen(1599f, 2559f, 1600f, 2560f))
        assertTrue(fullScreen(1280f, 1600f, 2560f, 1600f))
        point(960f, 1200f, 1920f, 1200f)
    }

    @Test
    fun `bad ranges oversized HID units and empty windows do not rescale ordinary input`() {
        assertFalse(fullScreen(0f, Float.NaN, 1920f, 1080f))
        assertFalse(fullScreen(32767f, 20479f, 1920f, 1080f))
        assertFalse(fullScreen(1080f, 1920f, 0f, 0f))
        assertTrue(fullScreen(1080f, 1920f, 1920f, 1080f))
        point(540f, 540f, 960f, 540f)
    }

    @Test
    fun `rotation preserves the direction of a tilted pen across the angle wrap`() {
        assertTrue(transform.configure(
            0f, 1280f, 0f, 1600f, 2560f, 1600f, 0f, 0f, 2560f, 1600f, 1.6f,
            TabletRotationMode.DEG_90, TabletAspectMode.STRETCH_FILL,
        ))
        assertEquals(1.5708f, transform.rotateOrientation(0f), .001f)
        assertEquals(-1.5708f, transform.rotateOrientation(Math.PI.toFloat()), .001f)
        assertEquals(0f, transform.rotateOrientation(Float.NaN), 0f)
    }

    @Test
    fun `offset canvas and historical samples follow the USB mapper at all orientations and aspect modes`() {
        val out = FloatArray(4)
        for (rotation in TabletRotationMode.entries) for (aspect in TabletAspectMode.entries) {
            assertTrue(transform.configure(
                20f, 1020f, 40f, 640f, 1920f, 1080f, 300f, 60f, 600f, 960f, 1.6f, rotation, aspect,
            ))
            for ((x, y) in listOf(0f to 0f, .25f to .9f, .76f to .1f, 1f to 1f)) {
                GraphicsTabletMapper.mapNormalized(
                    x, y, 0f, 0f, 1.6f, 300f, 60f, 600f, 960f, rotation, aspect, out,
                )
                point(20f + x * 1000f, 40f + y * 600f, out[0], out[1])
            }
        }
    }
}
