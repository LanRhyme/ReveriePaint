/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class PuppetWarpModelsTest {

    @Test
    fun `unpackMesh parses valid packed mesh and rejects malformed inputs`() {
        assertNull(PuppetWarpGeometry.unpackMesh(null))
        assertNull(PuppetWarpGeometry.unpackMesh(floatArrayOf(0f, 0f)))
        assertNull(PuppetWarpGeometry.unpackMesh(floatArrayOf(3f, 1f, 0f, 0f))) // truncated

        // Out-of-bounds triangle index
        val invalidIdx = floatArrayOf(3f, 1f, 0f, 0f, 10f, 0f, 0f, 10f, 0f, 1f, 3f)
        assertNull(PuppetWarpGeometry.unpackMesh(invalidIdx))

        val valid = floatArrayOf(
            3f, 1f,
            10f, 20f, 110f, 20f, 10f, 120f,
            0f, 1f, 2f,
        )
        val mesh = PuppetWarpGeometry.unpackMesh(valid)
        assertNotNull(mesh)
        mesh!!
        assertEquals(3, mesh.numVerts)
        assertEquals(1, mesh.numTris)
        assertEquals(110f, mesh.restVerts[2], 1e-4f)
        assertEquals(2, mesh.triIndices[2])
    }

    @Test
    fun `packPins serializes all 7 fields cleanly`() {
        val pins = listOf(
            PuppetPin(10f, 20f, 15f, 25f, rotationRad = 0.5f, rotationLocked = true, depth = 2),
            PuppetPin(100f, 200f, 100f, 200f, rotationRad = 0f, rotationLocked = false, depth = -1),
        )
        val packed = PuppetWarpGeometry.packPins(pins)
        assertEquals(14, packed.size)
        assertEquals(10f, packed[0], 1e-6f)
        assertEquals(15f, packed[2], 1e-6f)
        assertEquals(0.5f, packed[4], 1e-6f)
        assertEquals(1f, packed[5], 1e-6f)
        assertEquals(2f, packed[6], 1e-6f)
        assertEquals(0f, packed[12], 1e-6f)
        assertEquals(-1f, packed[13], 1e-6f)
    }

    @Test
    fun `hitTestPin and hitTestRotationRing select accurately`() {
        val pins = listOf(
            PuppetPin(50f, 50f, 50f, 50f),
            PuppetPin(150f, 150f, 150f, 150f),
        )
        assertEquals(0, PuppetWarpGeometry.hitTestPin(pins, 54f, 53f, 12f))
        assertEquals(1, PuppetWarpGeometry.hitTestPin(pins, 145f, 152f, 12f))
        assertEquals(-1, PuppetWarpGeometry.hitTestPin(pins, 100f, 100f, 12f))

        assertTrue(PuppetWarpGeometry.hitTestRotationRing(pins[0], 82f, 50f, 32f, 10f))
        assertFalse(PuppetWarpGeometry.hitTestRotationRing(pins[0], 50f, 50f, 32f, 10f))
        assertFalse(PuppetWarpGeometry.hitTestRotationRing(pins[0], 120f, 50f, 32f, 10f))
    }

    @Test
    fun `pointInAnyTriangle detects inside vs outside triangle mesh`() {
        val mesh = PuppetWarpGeometry.unpackMesh(
            floatArrayOf(
                3f, 1f,
                0f, 0f, 100f, 0f, 0f, 100f,
                0f, 1f, 2f,
            )
        )!!
        assertTrue(PuppetWarpGeometry.pointInAnyTriangle(mesh, 20f, 20f))
        assertFalse(PuppetWarpGeometry.pointInAnyTriangle(mesh, 80f, 80f))
    }

    @Test
    fun `deformedToRestPoint maps deformed triangle point back to rest pose`() {
        val mesh = PuppetWarpGeometry.unpackMesh(
            floatArrayOf(
                3f, 1f,
                0f, 0f, 100f, 0f, 0f, 100f,
                0f, 1f, 2f,
            )
        )!!
        // Deformed triangle translated by (+50, +30)
        val deformed = floatArrayOf(50f, 30f, 150f, 30f, 50f, 130f)
        val mapped = PuppetWarpGeometry.deformedToRestPoint(mesh, deformed, intArrayOf(0), 75f, 55f)
        assertNotNull(mapped)
        assertEquals(25f, mapped!!.first, 1e-3f)
        assertEquals(25f, mapped.second, 1e-3f)
        assertNull(PuppetWarpGeometry.deformedToRestPoint(mesh, deformed, intArrayOf(0), 200f, 200f))
    }

    @Test
    fun `hasMeaningfulDeformation and normalizeAngleRad behave cleanly`() {
        assertFalse(PuppetWarpGeometry.hasMeaningfulDeformation(emptyList()))
        assertFalse(PuppetWarpGeometry.hasMeaningfulDeformation(listOf(PuppetPin(10f, 10f, 10f, 10f))))
        assertTrue(PuppetWarpGeometry.hasMeaningfulDeformation(listOf(PuppetPin(10f, 10f, 15f, 10f))))
        assertTrue(
            PuppetWarpGeometry.hasMeaningfulDeformation(
                listOf(PuppetPin(10f, 10f, 10f, 10f, rotationRad = 0.2f, rotationLocked = true))
            )
        )
        val norm = PuppetWarpGeometry.normalizeAngleRad((3.0 * PI).toFloat())
        assertTrue(norm in -PI.toFloat()..PI.toFloat())
    }
}
