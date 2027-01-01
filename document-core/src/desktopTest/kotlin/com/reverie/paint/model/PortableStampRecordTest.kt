// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.json.JSONObject

class PortableStampRecordTest {
    private val digest = PortableStampRecord.hash("picture".encodeToByteArray())
    private val main = PortableStampRecord.resourceKey(false, digest, "png")
    private val mask = "brushes/" + PortableStampRecord.resourceKey(false, digest, "gih")
    private val texture = "patterns/" + PortableStampRecord.resourceKey(true, digest, "png")
    private val settings = Base64.encode(ByteArray(14).also { it[12] = 1 })

    private fun entry() = PortableStampRecord(
        "叶片", main, mapOf(mask to "Mask", texture to "Paper"), digest, settings,
    ).toJson()

    @Test fun onlyKnownFieldsAndContentAddressedPathsRoundTrip() {
        val record = assertNotNull(PortableStampRecord.decode(entry().put("id", "local")))
        assertEquals("叶片", record.name)
        assertEquals(setOf("brushes/$main", mask, texture), record.paths)
        assertEquals(settings, record.settings)
        assertEquals("Mask", record.labels[mask])
        assertFalse(record.toJson().has("id"))
        assertNotNull(PortableStampRecord.decode(record.toJson()))
    }

    @Test fun animatedPrimariesUseADistinctVersionWithoutReinterpretingOldImages() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val file = PortableStampRecord.resourceKey(false, "d".repeat(64), "gih")
        val pipe = source.copy(tip = file)
        assertEquals(1, source.toJson().getInt("version"))
        assertEquals(2, pipe.toJson().getInt("version"))
        assertEquals(pipe, PortableStampRecord.decode(pipe.toJson()))
        assertEquals(setOf("brushes/$file", mask, texture), pipe.paths)
        assertNull(PortableStampRecord.decode(pipe.toJson().put("version", 1)))
        assertNull(PortableStampRecord.decode(pipe.toJson().put("tip", "../$file")))
    }

    @Test fun compositeSettingsNeedTheirOwnVersionAndAPresetBodyForBothTipTypes() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val prefix = PortableStampRecord.EXTENDED_PREFIX
        val body = Base64.encode(ByteArray(96).also { it[13] = 1 })
        for (tip in listOf(main, main.removeSuffix(".png") + ".gih")) {
            val record = source.copy(tip = tip, settings = prefix + body)
            assertEquals(3, record.toJson().getInt("version"))
            assertEquals(record, PortableStampRecord.decode(record.toJson()))
            assertNull(PortableStampRecord.decode(record.toJson().put("version", 1)))
            assertNull(PortableStampRecord.decode(record.toJson().put("version", 2)))
            assertNull(PortableStampRecord.decode(record.toJson().put("settings", body)))
            assertNull(PortableStampRecord.decode(record.toJson().put("settings", prefix + settings)))
        }
    }

    @Test fun curveSettingsRequireVersionFourAndCannotMasqueradeAsALegacyComposite() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val body = Base64.encode(ByteArray(96).also { it[13] = 1 })
        for (tip in listOf(main, main.removeSuffix(".png") + ".gih")) {
            val record = source.copy(tip = tip, settings = PortableStampRecord.CURVE_PREFIX + body)
            assertEquals(4, record.toJson().getInt("version"))
            assertEquals(record, PortableStampRecord.decode(record.toJson()))
            for (version in 1..3) assertNull(PortableStampRecord.decode(record.toJson().put("version", version)))
            for (invalid in listOf(body, "RPT8.$body", "RPT9.$settings", "RPT9.RPT8.$body")) {
                assertNull(PortableStampRecord.decode(record.toJson().put("settings", invalid)))
            }
        }
    }

    @Test fun wetPresetsHaveADistinctVersionEvenWithAnAnimatedTip() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val body = Base64.encode(ByteArray(96).also { it[13] = 1 })
        for (tip in listOf(main, main.removeSuffix(".png") + ".gih")) {
            val record = source.copy(tip = tip, settings = PortableStampRecord.SMUDGE_PREFIX + body)
            assertEquals(5, record.toJson().getInt("version"))
            assertEquals(record, PortableStampRecord.decode(record.toJson()))
            for (version in 1..4) assertNull(PortableStampRecord.decode(record.toJson().put("version", version)))
            for (invalid in listOf(body, "RPT10.$body", "RPT9.$body", "RPT11.RPT9.$body")) {
                assertNull(PortableStampRecord.decode(record.toJson().put("settings", invalid)))
            }
        }
    }

    @Test fun tiltRecordsUseTheirOwnVersionWithEitherStaticOrAnimatedTips() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val body = Base64.encode(ByteArray(96).also { it[13] = 1 })
        for (tip in listOf(main, main.removeSuffix(".png") + ".gih")) {
            val record = source.copy(tip = tip, settings = PortableStampRecord.TILT_PREFIX + body)
            assertEquals(6, record.toJson().getInt("version"))
            assertEquals(record, PortableStampRecord.decode(record.toJson()))
            for (version in 1..5) assertNull(PortableStampRecord.decode(record.toJson().put("version", version)))
            for (invalid in listOf(body, "RPT11.$body", "RPT12.RPT11.$body", "RPT12.$settings")) {
                assertNull(PortableStampRecord.decode(record.toJson().put("settings", invalid)))
            }
        }
    }

    @Test fun motionUsesVersionSevenWithRoomForCombinedCurvesOnlyOnThatVersion() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val body = Base64.encode(ByteArray(19_000).also { it[13] = 1 })
        for (tip in listOf(main, main.removeSuffix(".png") + ".gih")) {
            val record = source.copy(tip = tip, settings = PortableStampRecord.MOTION_PREFIX + body)
            assertEquals(7, record.toJson().getInt("version"))
            assertEquals(record, PortableStampRecord.decode(record.toJson()))
            for (version in 1..6) assertNull(PortableStampRecord.decode(record.toJson().put("version", version)))
            val old = record.copy(settings = PortableStampRecord.TILT_PREFIX + body)
            assertNull(PortableStampRecord.decode(old.toJson()))
            val excess = record.copy(settings = record.settings + body)
            assertNull(PortableStampRecord.decode(excess.toJson()))
            for (invalid in listOf(body, "RPT12.$body", "RPT13.RPT11.$body", "RPT13.$settings")) {
                assertNull(PortableStampRecord.decode(record.toJson().put("settings", invalid)))
            }
        }
    }

    @Test fun normalSettingsCanCarryAMotionTableButCannotBeMisreadAsAnEarlierRecord() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val body = Base64.encode(ByteArray(19_000).also { it[13] = 1 })
        val normal = source.copy(settings = PortableStampRecord.TANGENT_PREFIX + body)
        assertEquals(8, normal.toJson().getInt("version"))
        assertEquals(normal, PortableStampRecord.decode(normal.toJson()))
        for (version in 1..7) assertNull(PortableStampRecord.decode(normal.toJson().put("version", version)))
        assertNull(PortableStampRecord.decode(normal.copy(settings = normal.settings + body).toJson()))
        assertNull(PortableStampRecord.decode(normal.toJson().put("settings", "RPT13.$body")))
    }

    @Test fun lineBrushHeadersRequireTheirExactManifestVersionAndStayWithinTheLargerBudget() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val body = Base64.encode(ByteArray(19_000).also { it[13] = 1 })
        for ((prefix, version) in mapOf(
            PortableStampRecord.HATCH_PREFIX to 10, PortableStampRecord.CURVE_BRUSH_PREFIX to 11,
        )) {
            val tip = source.copy(settings = prefix + body)
            assertEquals(version, tip.toJson().getInt("version"))
            assertEquals(tip, PortableStampRecord.decode(tip.toJson()))
            for (v in 1 until version) assertNull(PortableStampRecord.decode(tip.toJson().put("version", v)))
            assertNull(PortableStampRecord.decode(tip.copy(settings = tip.settings + body).toJson()))
            assertNull(PortableStampRecord.decode(tip.toJson().put("settings", "RPT15.$body")))
        }
    }

    @Test fun sketchHeaderCannotBeConfusedWithANormalOrDryBrush() {
        val source = assertNotNull(PortableStampRecord.decode(entry()))
        val body = Base64.encode(ByteArray(19_000).also { it[13] = 1 })
        val sketch = source.copy(settings = PortableStampRecord.SKETCH_PREFIX + body)
        assertEquals(9, sketch.toJson().getInt("version"))
        assertEquals(sketch, PortableStampRecord.decode(sketch.toJson()))
        for (version in 1..8) assertNull(PortableStampRecord.decode(sketch.toJson().put("version", version)))
        assertNull(PortableStampRecord.decode(sketch.copy(settings = sketch.settings + body).toJson()))
        assertNull(PortableStampRecord.decode(sketch.toJson().put("settings", "RPT14.$body")))
    }

    @Test fun rejectUnsafeLabelsAndUnknownShapes() {
        for ((key, value) in listOf(
            "version" to 2, "version" to "1", "tip" to "../$main", "name" to "", "name" to "x".repeat(81),
            "labels" to JSONObject().put(mask, "a/b"), "labels" to JSONObject().put(mask, "\nab"),
            "labels" to JSONObject().put("patterns/$main", "Paper"),
            "labels" to JSONObject().put(mask, "Mask").put("brushes/$main", "Another"),
            "kpp_sha256" to digest.uppercase(), "settings" to "AA!=", "settings" to "AAAA",
            "settings" to Base64.encode(ByteArray(14).also { it[13] = 1 }),
            "settings" to Base64.encode(ByteArray(15)),
            "settings" to "A".repeat(PortableStampRecord.MAX_SETTING_CHARS + 4),
        )) {
            assertNull(PortableStampRecord.decode(entry().put(key, value)), key)
        }
        assertNull(PortableStampRecord.decode(null))
    }
}
