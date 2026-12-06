/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class RevpMetadataTimeTest {

    @Test
    fun `parses numeric epoch millis for current revp files`() {
        val ts = 1712345678901L
        assertEquals(ts, RevpMetadataTime.parseCreatedTimeMillis(ts))
        assertEquals(ts, RevpMetadataTime.parseCreatedTimeMillis(ts.toDouble()))
        assertEquals(ts, RevpMetadataTime.parseCreatedTimeMillis("1712345678901"))
    }

    @Test
    fun `parses ISO-8601 strings written by legacy C++ QDateTime`() {
        val localParsed = RevpMetadataTime.parseCreatedTimeMillis("2025-08-15T09:30:45")
        val expectedLocal = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getDefault()
        }.parse("2025-08-15T09:30:45")!!.time
        assertEquals(expectedLocal, localParsed)

        val utcParsed = RevpMetadataTime.parseCreatedTimeMillis("2025-08-15T09:30:45Z")
        val expectedUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).apply {
            isLenient = false
        }.parse("2025-08-15T09:30:45+0000")!!.time
        assertEquals(expectedUtc, utcParsed)

        val offsetParsed = RevpMetadataTime.parseCreatedTimeMillis("2025-08-15T17:30:45.123456+08:00")
        assertTrue(offsetParsed > 0L)
        assertEquals(expectedUtc + 123L, offsetParsed)
    }

    @Test
    fun `returns zero safely for missing or invalid legacy values`() {
        assertEquals(0L, RevpMetadataTime.parseCreatedTimeMillis(null))
        assertEquals(0L, RevpMetadataTime.parseCreatedTimeMillis(""))
        assertEquals(0L, RevpMetadataTime.parseCreatedTimeMillis("   "))
        assertEquals(0L, RevpMetadataTime.parseCreatedTimeMillis(0))
        assertEquals(0L, RevpMetadataTime.parseCreatedTimeMillis(-100L))
        assertEquals(0L, RevpMetadataTime.parseCreatedTimeMillis("not-a-timestamp"))
        assertEquals(0L, RevpMetadataTime.parseCreatedTimeMillis(Any()))
    }
}
