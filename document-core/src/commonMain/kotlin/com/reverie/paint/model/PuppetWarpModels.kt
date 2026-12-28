/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Pure Kotlin models and geometry utilities for Plan B Puppet Warp
 * (alpha silhouette triangulated mesh + ARAP pins with rotation and Z-depth).
 */
data class PuppetPin(
    val restX: Float,
    val restY: Float,
    val curX: Float,
    val curY: Float,
    val rotationRad: Float = 0f,
    val rotationLocked: Boolean = false,
    val depth: Int = 0,
) {
    fun isMoved(eps: Float = 0.25f): Boolean =
        hypot(curX - restX, curY - restY) > eps ||
            (rotationLocked && abs(rotationRad) > 0.005f) ||
            depth != 0
}

class PuppetMeshData(
    val numVerts: Int,
    val numTris: Int,
    val restVerts: FloatArray,
    val triIndices: IntArray,
)

object PuppetWarpGeometry {
    const val PIN_STRIDE = 7
    const val DENSITY_SPARSE = 0
    const val DENSITY_NORMAL = 1
    const val DENSITY_DENSE = 2
    const val DEFAULT_EXPANSION = 5f

    const val PIN_HIT_RADIUS_DP = 18f
    const val ROT_RING_RADIUS_DP = 32f
    const val ROT_RING_TOLERANCE_DP = 12f

    fun unpackMesh(packed: FloatArray?): PuppetMeshData? {
        if (packed == null || packed.size < 2) return null
        val numVerts = packed[0].toInt()
        val numTris = packed[1].toInt()
        if (numVerts <= 0 || numTris <= 0 || packed[0] != numVerts.toFloat() || packed[1] != numTris.toFloat()) return null
        if (packed.size < 2L + numVerts * 2L + numTris * 3L) return null

        val restVerts = packed.copyOfRange(2, 2 + numVerts * 2)
        if (restVerts.any { !it.isFinite() }) return null

        val triIndices = IntArray(numTris * 3)
        val triBase = 2 + numVerts * 2
        for (i in 0 until numTris * 3) {
            val idx = packed[triBase + i].toInt()
            if (idx !in 0 until numVerts || packed[triBase + i] != idx.toFloat()) return null
            triIndices[i] = idx
        }
        return PuppetMeshData(numVerts, numTris, restVerts, triIndices)
    }

    fun packPins(pins: List<PuppetPin>, reuseBuf: FloatArray? = null): FloatArray {
        val needed = pins.size * PIN_STRIDE
        val out = if (reuseBuf != null && reuseBuf.size >= needed) reuseBuf else FloatArray(needed)
        for (i in pins.indices) {
            val p = pins[i]
            val b = i * PIN_STRIDE
            out[b] = p.restX
            out[b + 1] = p.restY
            out[b + 2] = p.curX
            out[b + 3] = p.curY
            out[b + 4] = p.rotationRad
            out[b + 5] = if (p.rotationLocked) 1f else 0f
            out[b + 6] = p.depth.toFloat()
        }
        return out
    }

    fun hitTestPin(
        pins: List<PuppetPin>,
        docX: Float,
        docY: Float,
        hitRadiusDoc: Float,
    ): Int {
        if (pins.isEmpty() || hitRadiusDoc <= 0f) return -1
        var bestIdx = -1
        var bestDist = hitRadiusDoc
        for (i in pins.indices) {
            val p = pins[i]
            val d = hypot(p.curX - docX, p.curY - docY)
            if (d <= bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun hitTestRotationRing(
        pin: PuppetPin,
        docX: Float,
        docY: Float,
        ringRadiusDoc: Float,
        toleranceDoc: Float,
    ): Boolean {
        if (ringRadiusDoc <= 0f || toleranceDoc <= 0f) return false
        val d = hypot(docX - pin.curX, docY - pin.curY)
        return abs(d - ringRadiusDoc) <= toleranceDoc
    }

    fun pointInAnyTriangle(
        mesh: PuppetMeshData,
        docX: Float,
        docY: Float,
        verts: FloatArray = mesh.restVerts,
    ): Boolean = deformedToRestPoint(mesh, verts, null, docX, docY, marginDoc = 0f) != null

    /**
     * Map a document point on the deformed mesh (checking top-Z triangles first) back to its
     * exact rest-pose coordinate via barycentric interpolation. Falls back within [marginDoc] to
     * the closest deformed triangle edge/vertex when slightly outside contours.
     */
    fun deformedToRestPoint(
        mesh: PuppetMeshData,
        deformedVerts: FloatArray,
        triOrder: IntArray?,
        docX: Float,
        docY: Float,
        marginDoc: Float = 0f,
    ): Pair<Float, Float>? {
        val nv = mesh.numVerts
        val nt = mesh.numTris
        if (nt <= 0 || deformedVerts.size < nv * 2 || mesh.restVerts.size < nv * 2) return null
        val tris = mesh.triIndices
        val rest = mesh.restVerts
        val orderCount = if (triOrder != null && triOrder.size >= nt) nt else nt

        for (oi in orderCount - 1 downTo 0) {
            val ti = if (triOrder != null && triOrder.size >= nt) triOrder[oi] else oi
            if (ti !in 0 until nt) continue
            val i0 = tris[ti * 3] * 2
            val i1 = tris[ti * 3 + 1] * 2
            val i2 = tris[ti * 3 + 2] * 2
            val ax = deformedVerts[i0]; val ay = deformedVerts[i0 + 1]
            val bx = deformedVerts[i1]; val by = deformedVerts[i1 + 1]
            val cx = deformedVerts[i2]; val cy = deformedVerts[i2 + 1]
            val area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            if (kotlin.math.abs(area) < 1e-4f) continue
            val w0 = ((bx - docX) * (cy - docY) - (by - docY) * (cx - docX)) / area
            val w1 = ((cx - docX) * (ay - docY) - (cy - docY) * (ax - docX)) / area
            val w2 = ((ax - docX) * (by - docY) - (ay - docY) * (bx - docX)) / area
            if (w0 >= -1e-3f && w1 >= -1e-3f && w2 >= -1e-3f) {
                val sum = (maxOf(0f, w0) + maxOf(0f, w1) + maxOf(0f, w2)).coerceAtLeast(1e-6f)
                val b0 = maxOf(0f, w0) / sum
                val b1 = maxOf(0f, w1) / sum
                val b2 = maxOf(0f, w2) / sum
                val rx = b0 * rest[i0] + b1 * rest[i1] + b2 * rest[i2]
                val ry = b0 * rest[i0 + 1] + b1 * rest[i1 + 1] + b2 * rest[i2 + 1]
                return rx to ry
            }
        }
        if (marginDoc > 0f) {
            var bestD = marginDoc
            var bestV = -1
            for (v in 0 until nv) {
                val dx = deformedVerts[v * 2] - docX
                val dy = deformedVerts[v * 2 + 1] - docY
                val d = hypot(dx, dy)
                if (d <= bestD) {
                    bestD = d
                    bestV = v
                }
            }
            if (bestV >= 0) {
                return rest[bestV * 2] to rest[bestV * 2 + 1]
            }
        }
        return null
    }

    fun hasMeaningfulDeformation(pins: List<PuppetPin>, eps: Float = 0.25f): Boolean =
        pins.any { it.isMoved(eps) }

    fun normalizeAngleRad(rad: Float): Float {
        if (!rad.isFinite()) return 0f
        val twoPi = (2.0 * PI).toFloat()
        var a = rad % twoPi
        if (a > PI.toFloat()) a -= twoPi
        if (a < -PI.toFloat()) a += twoPi
        return a
    }
}
