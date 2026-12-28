// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.json.JSONArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GradientMapSwatchCodecTest {
    private val android = """
        {"id":"swatch_42","name":"墨色","stops":[
            {"pos":0.125,"color":-2147483648},
            {"pos":0.3125,"color":1193046},
            {"pos":0.9375,"color":-1}
        ]}
    """.trimIndent()
    private val swatch = GradientMapSwatch(
        "swatch_42", "墨色",
        listOf(
            GradientColorStop(.125f, Int.MIN_VALUE),
            GradientColorStop(.3125f, 0x00123456),
            GradientColorStop(.9375f, -1),
        ),
    )

    @Test fun androidBackupKeysPositionsAndSignedArgbRoundTrip() {
        assertEquals(listOf(swatch), GradientMapSwatchCodec.decode("[$android]"))
        val encoded = GradientMapSwatchCodec.encode(listOf(swatch))
        val item = JSONArray(encoded).getJSONObject(0)
        assertEquals(swatch.id, item.getString("id"))
        assertEquals(swatch.name, item.getString("name"))
        val stops = item.getJSONArray("stops")
        assertEquals(swatch.stops.size, stops.length())
        swatch.stops.forEachIndexed { i, stop ->
            assertEquals(stop.position.toDouble(), stops.getJSONObject(i).getDouble("pos"))
            assertEquals(stop.colorArgb, stops.getJSONObject(i).getInt("color"))
        }
    }

    @Test fun legacyImportsKeepDenseStopsPrecisionAndEscapedNames() {
        val dense = List(100) { GradientColorStop(.12345679f + it * .000125f, Int.MAX_VALUE - it) }
        val items = listOf(
            swatch.copy(id = "dense", name = "夜色 \"🌊\"\n[1]", stops = dense),
            swatch.copy(name = ""),
        )
        assertEquals(items, GradientMapSwatchCodec.decode(GradientMapSwatchCodec.encode(items)))
    }

    @Test fun invalidRecordsAndDuplicateIdsLeaveOtherSwatchesIntact() {
        val bad = android.replace("swatch_42", "next")
        val json = listOf(
            android, "null", "{}", "42", android.replace("墨色", "duplicate"),
            bad.replace("0.125", "-0.001"), bad.replace("0.9375", "1.01"),
            bad.replace("0.3125", "0.125"), bad.replace("0.3125", "0.01"),
            bad.replace("1193046", "2147483648"), bad.replace("1193046", "0.5"),
            bad.replace("1193046", "null"), bad.replace("0.125", "\"NaN\""),
            bad.replace("\"墨色\"", "false"), bad.replace("next", " "), bad,
        ).joinToString(prefix = "[", postfix = "]")
        assertEquals(listOf(swatch, swatch.copy(id = "next")), GradientMapSwatchCodec.decode(json))
    }

    @Test fun malformedPreferencesAndInvalidPositionsDoNotThrow() {
        for (json in listOf("", "{}", "[{", "[] trailing", "[".repeat(1000) + "]".repeat(1000))) {
            assertTrue(GradientMapSwatchCodec.decode(json).isEmpty())
        }
        val malformed = swatch.copy(stops = listOf(GradientColorStop(Float.NaN, 0), GradientColorStop(1f, -1)))
        val single = swatch.copy(stops = swatch.stops.take(1))
        val encoded = GradientMapSwatchCodec.encode(listOf(malformed, single, swatch))
        assertEquals(listOf(swatch), GradientMapSwatchCodec.decode(encoded))
    }
}
