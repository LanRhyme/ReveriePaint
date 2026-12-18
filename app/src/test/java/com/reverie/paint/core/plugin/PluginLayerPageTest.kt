/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.SnapshotLayer
import com.reverie.paint.core.SnapshotPage
import com.reverie.paint.model.LayerNodeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginLayerPageTest {
    private fun layer(index: Int, id: Long, depth: Int = 0) = SnapshotLayer(
        index = index, id = id, name = "short", visible = true, locked = false, alphaLocked = false,
        isGroup = false, nodeType = LayerNodeType.PAINT, depth = depth, colorLabel = 0, clipped = false,
        alphaInherited = false, isBackground = index == 0, soloed = false, opacity = 0.75, blendMode = "normal",
        isStrokeLayer = false, strokeSize = 0, strokeColor = 0, strokePosition = 0, strokeOpacity = 0,
        fillColor = 0, passThrough = false,
    )

    @Test
    fun `list and tree keep full names and identities from one read after switching documents`() {
        val longName = "drawing-".repeat(12)
        var names = listOf("Background", "old")
        var uuids = listOf("a0", "a1")
        fun capture(layers: List<SnapshotLayer>) = PluginLayerPage(
            SnapshotPage(1, layers.lastIndex, false, layers),
            { names[it] }, { uuids[it] }, { error("not in solo mode") },
        )
        val old = capture(listOf(layer(0, 1), layer(1, 2)))
        names = listOf("Background", longName, longName)
        uuids = listOf("b0", "b1", "b2")
        val page = capture(
            listOf(
                layer(0, 3),
                layer(1, 4).copy(isGroup = true, nodeType = LayerNodeType.GROUP),
                layer(2, 5, depth = 1),
            ),
        )
        val list = page.listJson()
        val tree = buildTreeJson(page, setOf(5L), emptySet()).getJSONArray("layers")
        assertEquals(3, list.length())
        assertEquals(3, tree.length())
        for (i in names.indices) {
            val row = list.getJSONObject(i)
            assertEquals(i, row.getInt("index"))
            assertEquals(names[i], row.getString("name"))
            assertEquals(uuids[i], row.getString("uuid"))
            assertEquals(i == 2, row.getBoolean("current"))
            for (key in row.keys()) assertEquals(key, row.get(key), tree.getJSONObject(i).get(key))
        }
        assertEquals(1, tree.getJSONObject(2).getInt("parentIndex"))
        assertEquals(2, tree.getJSONObject(1).getJSONArray("childIndices").getInt(0))
        assertTrue(tree.getJSONObject(2).getBoolean("isText"))
        assertEquals("a1", old.listJson().getJSONObject(1).getString("uuid"))
    }

    @Test
    fun `solo keeps list visibility distinct from effective tree visibility`() {
        val snapshot = SnapshotPage(1, 0, true, listOf(layer(0, 1).copy(visible = false)))
        val page = PluginLayerPage(snapshot, { "Background" }, { "bg" }, { true })
        assertTrue(page.listJson().getJSONObject(0).getBoolean("visible"))
        val tree = buildTreeJson(page, emptySet(), emptySet()).getJSONArray("layers")
        assertFalse(tree.getJSONObject(0).getBoolean("visible"))
    }

    @Test
    fun `property targets follow reordered layers and reject removal or reused native ids`() {
        val ids = listOf(10L, 20L, 30L)
        val uuids = listOf("bg", "a", "b")
        val targets = capturePropsTargets(listOf(1, 2), ids.size, ids::get, uuids::get)
        val reordered = listOf(layer(0, 10), layer(1, 30), layer(2, 20))
        val liveUuids = listOf("bg", "b", "a")
        assertEquals(2, targets[0].resolve(reordered, liveUuids::get))
        assertEquals(1, targets[1].resolve(reordered, liveUuids::get))
        assertEquals(-1, targets[0].resolve(reordered.dropLast(1), liveUuids::get))
        assertEquals(-1, targets[0].resolve(reordered) { "replacement" })
    }

    @Test
    fun `out of range batch rejects all targets before any native lookup`() {
        for (indices in listOf(listOf(0, 2), listOf(-1), listOf(3))) {
            val targets = capturePropsTargets(indices, 2, { error("id lookup") }, { error("uuid lookup") })
            assertTrue(targets.isEmpty())
        }
    }
}
