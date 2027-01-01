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
