/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerCompsTest {
    private val layers = mapOf(
        "group" to CompLayer(false, CompStyle(0, "normal")),
        "child" to CompLayer(true, CompStyle(127, "multiply")),
        "background" to CompLayer(true, CompStyle(255, "normal")),
    )
    private val comps = LayerComps()
        .capture("First", layers, false)
        .capture("Second 🖌", layers, true)

    @Test
    fun `visibility only preserves each flag and omits opacity and blend`() {
        assertFalse(comps.includeNew)
        val first = comps.items.first()
        assertFalse(first.recordsStyle)
        assertNull(first.layers.getValue("child").style)
        assertEquals(false, first.statesJson().get("group"))
        assertEquals(true, first.statesJson().get("child"))
        val styled = comps.items.last().statesJson().getJSONArray("child")
        assertEquals(127, styled.getInt(1))
        assertEquals("multiply", styled.getString(2))
    }

    @Test
    fun `project round trip retains order names and styles regardless of key order`() {
        val book = comps.copy(includeNew = true)
        assertEquals(book, LayerComps.fromJson(JSONObject(book.toJson().toString())))
        assertEquals(LayerComps(), LayerComps.fromJson(null))
    }

    @Test
    fun `replacement only changes the requested comp and can drop styles`() {
        val replaced = comps.capture("  New  ", layers.filterKeys { it != "group" }, false, 1)
        assertEquals(listOf("First", "New"), replaced.items.map { it.name })
        assertEquals(comps.items.first(), replaced.items.first())
        assertFalse(replaced.items.last().recordsStyle)
        assertTrue("group" !in replaced.items.last().layers)
        assertTrue(comps.items.last().recordsStyle)
    }

    @Test
    fun `auto add only extends enabled comps and undoing removal does not overwrite old state`() {
        val fresh = CompLayer(true, CompStyle(33, "screen"))
        val added = mapOf("copy" to fresh, "group" to fresh)
        assertEquals(comps, comps.addLayers(added))
        val joined = comps.copy(includeNew = true).addLayers(added)
        assertEquals(CompLayer(true), joined.items.first().layers["copy"])
        assertEquals(fresh, joined.items.last().layers["copy"])
        assertEquals(layers["group"], joined.items.last().layers["group"])
        assertEquals(joined, joined.addLayers(added))
    }

    @Test
    fun `bad entries are isolated and never applied partially`() {
        for (bad in listOf(JSONArray("[false,256,\"screen\"]"), JSONArray("[true]"), "true", true)) {
            val json = comps.toJson()
            json.getJSONArray("items").getJSONObject(1).getJSONObject("layers").put("child", bad)
            assertEquals(listOf(comps.items.first()), LayerComps.fromJson(json).items)
        }
    }

    @Test
    fun `an in-flight switch resolves newly added layers even with duplicate comp names`() {
        val book = comps.copy(includeNew = true).capture("First", layers, true)
        val old = book.items.last()
        val after = book.addLayers(mapOf("new" to layers.getValue("child")))
        assertEquals(layers["child"], after.current(old)?.layers?.get("new"))
        assertNull(after.capture("First", layers, true, 2).current(old))
        assertNull(after.copy(items = after.items.dropLast(1)).current(old))
    }

    @Test
    fun `legacy and repeated comp IDs are disambiguated on read`() {
        val json = comps.toJson()
        val items = json.getJSONArray("items")
        items.getJSONObject(0).remove("id")
        items.put(items.getJSONObject(1))
        val restored = LayerComps.fromJson(json)
        assertEquals(3, restored.items.map { it.id }.distinct().size)
        assertEquals(restored, LayerComps.fromJson(restored.toJson()))
    }

    @Test
    fun `new names reuse gaps without duplicating existing names`() {
        val book = LayerComps().capture("Comp 1", layers, false).capture("Comp 3", layers, true)
        assertEquals("Comp 2", book.nextName { "Comp $it" })
    }

    @Test
    fun `export names cannot create directories inside an archive`() {
        val comp = comps.items.first()
        assertEquals("_x_y.png", comp.copy(name = "../x\\y").fileName())
        assertEquals("comp.png", comp.copy(name = "...").fileName())
    }
}
