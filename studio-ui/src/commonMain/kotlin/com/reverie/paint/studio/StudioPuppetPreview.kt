// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.PuppetMeshData
import com.reverie.paint.model.PuppetWarpGeometry

/** Mesh and stacking order belong to one rendered frame, including its exact pin positions. */
data class StudioPuppetPreview(
    val plan: StudioPuppet,
    val mesh: PuppetMeshData,
    val deformed: FloatArray,
    val order: IntArray,
) {
    companion object {
        fun unpack(plan: StudioPuppet, data: FloatArray): StudioPuppetPreview? {
            if (data.size == 2 && data[0] == 0f && data[1] == 0f) {
                val empty = PuppetMeshData(0, 0, floatArrayOf(), intArrayOf())
                return StudioPuppetPreview(plan, empty, floatArrayOf(), intArrayOf())
            }
            val mesh = PuppetWarpGeometry.unpackMesh(data) ?: return null
            if (data.size.toLong() != 2L + 4L * mesh.numVerts + 4L * mesh.numTris) return null
            val split = data.size - mesh.numTris
            val vertices = data.copyOfRange(split - mesh.restVerts.size, split)
            if (vertices.any { !it.isFinite() }) return null
            val seen = BooleanArray(mesh.numTris)
            val order = IntArray(mesh.numTris) { i ->
                val raw = data[split + i]
                val index = raw.toInt()
                if (index !in seen.indices || raw != index.toFloat() || seen[index]) return null
                seen[index] = true
                index
            }
            return StudioPuppetPreview(plan, mesh, vertices, order)
        }
    }
}
