/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class MirrorChyanCheckInPolicyTest {

    @Test
    fun `debug builds never check in`() {
        assertFalse(
            MirrorChyanCheckInPolicy.shouldCheckInToday(
                isDebugBuild = true,
                lastCheckedDay = null,
                today = "2026-12-14",
            ),
        )
    }

    @Test
    fun `release builds check in once per local day`() {
        assertTrue(
            MirrorChyanCheckInPolicy.shouldCheckInToday(
                isDebugBuild = false,
                lastCheckedDay = null,
                today = "2026-12-14",
            ),
        )
        assertFalse(
            MirrorChyanCheckInPolicy.shouldCheckInToday(
                isDebugBuild = false,
                lastCheckedDay = "2026-12-14",
                today = "2026-12-14",
            ),
        )
        assertTrue(
            MirrorChyanCheckInPolicy.shouldCheckInToday(
                isDebugBuild = false,
                lastCheckedDay = "2026-12-13",
                today = "2026-12-14",
            ),
        )
        assertFalse(
            MirrorChyanCheckInPolicy.shouldCheckInToday(
                isDebugBuild = false,
                lastCheckedDay = "2026-12-13",
                today = "",
            ),
        )
    }

    @Test
    fun `version tag is normalized with lowercase v prefix`() {
        assertEquals("v1.13.0", MirrorChyanCheckInPolicy.normalizeVersionTag("1.13.0"))
        assertEquals("v1.13.0", MirrorChyanCheckInPolicy.normalizeVersionTag("v1.13.0"))
        assertEquals("v1.13.0", MirrorChyanCheckInPolicy.normalizeVersionTag("V1.13.0"))
        assertEquals("v1.13.0-test", MirrorChyanCheckInPolicy.normalizeVersionTag(" 1.13.0-test "))
        assertEquals("", MirrorChyanCheckInPolicy.normalizeVersionTag("   "))
    }

    @Test
    fun `channel resolves to beta for beta package or test version`() {
        assertEquals(
            "stable",
            MirrorChyanCheckInPolicy.resolveChannel("com.reverie.paint", "1.13.0"),
        )
        assertEquals(
            "beta",
            MirrorChyanCheckInPolicy.resolveChannel("com.reverie.paint.beta", "1.13.0-test"),
        )
        assertEquals(
            "beta",
            MirrorChyanCheckInPolicy.resolveChannel("com.reverie.paint", "1.14.0-beta1"),
        )
        assertEquals(
            "beta",
            MirrorChyanCheckInPolicy.resolveChannel("com.reverie.paint", "1.0.0-Preview6"),
        )
    }

    @Test
    fun `check-in url carries expected query params and omits arch`() {
        val stableUrl = MirrorChyanCheckInPolicy.buildLatestCheckInUrl(
            currentVersion = "1.13.0",
            applicationId = "com.reverie.paint",
        )
        assertEquals(
            "https://mirrorchyan.com/api/resources/ReveriePaint/latest" +
                "?os=android&channel=stable&user_agent=ReveriePaint_Android&current_version=v1.13.0",
            stableUrl,
        )
        assertFalse(stableUrl.contains("arch="))
        assertFalse(stableUrl.contains("cdk="))

        val betaUrl = MirrorChyanCheckInPolicy.buildLatestCheckInUrl(
            currentVersion = "1.13.0-test",
            applicationId = "com.reverie.paint.beta",
        )
        assertTrue(betaUrl.contains("channel=beta"))
        assertTrue(betaUrl.contains("current_version=v1.13.0-test"))
    }

    @Test
    fun `local day key formats yyyy-MM-dd in given timezone`() {
        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        // 2026-12-14T16:30:00Z -> 2026-12-15 00:30:00+08:00
        val utcMs = 1797265800_000L
        assertEquals("2026-12-15", MirrorChyanCheckInPolicy.localDayKey(utcMs, tz))
        assertEquals("2026-12-14", MirrorChyanCheckInPolicy.localDayKey(utcMs, TimeZone.getTimeZone("UTC")))
    }

    @Test
    fun `response validation requires http 2xx and json code zero`() {
        assertTrue(
            MirrorChyanCheckInPolicy.isSuccessfulResponse(
                200,
                """{"code":0,"msg":"current resource latest version is v1.13.0"}""",
            ),
        )
        assertFalse(
            MirrorChyanCheckInPolicy.isSuccessfulResponse(
                200,
                """{"code":8001,"msg":"resource not found"}""",
            ),
        )
        assertFalse(
            MirrorChyanCheckInPolicy.isSuccessfulResponse(
                200,
                """{"code":01,"msg":"weird"}""",
            ),
        )
        assertFalse(
            MirrorChyanCheckInPolicy.isSuccessfulResponse(
                502,
                """{"code":0}""",
            ),
        )
        assertFalse(MirrorChyanCheckInPolicy.isSuccessfulResponse(200, null))
        assertFalse(MirrorChyanCheckInPolicy.isSuccessfulResponse(200, "<html>ok</html>"))
    }
}
