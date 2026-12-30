// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.community

import com.reverie.paint.model.StableRelease
import kotlin.test.*

class DesktopReleaseTest {
    @Test fun stableSupersedesItsPreviewButDoesNotDowngradeANewerBuild() {
        val release = DesktopRelease("v2.0.0", available = true)
        assertEquals("https://github.com/LanRhyme/ReveriePaint/releases/tag/v2.0.0", release.url)
        assertTrue(release.isNewerThan("2.0.0-Preview1"))
        assertTrue(release.isNewerThan("v2.0.0-rc.4"))
        assertTrue(release.isNewerThan("1.17.2"))
        assertFalse(release.isNewerThan("2.0.0"))
        assertFalse(release.isNewerThan("v2.0.1-Preview1"))
        assertFalse(release.isNewerThan("3.0.0"))
        val unavailable = release.copy(available = false)
        assertNull(unavailable.url)
        assertFalse(unavailable.isNewerThan("1.17.2"))
    }

    @Test fun malformedOrOverflowingVersionsCannotExposeLinksOrOfferAnUpdate() {
        val release = DesktopRelease("v2.0.0", available = true)
        for (tag in listOf(
            "", "v1.2", "v1.2.0/other", "v1.2.0?next", "v1.2.3#anchor", " v1.2.0",
            "v1.2.0 ", "v01.2.0", "v2147483648.1.0", "v2.2147483648.0", "v2.0.2147483648",
        )) {
            assertFailsWith<IllegalArgumentException>(tag) { release.copy(tag = tag) }
            assertFalse(release.isNewerThan(tag), tag)
        }
        for (version in listOf("2.0.0-", "2.0.0-Preview2147483648", "2.0.0-rc.1/", "not-a-version")) {
            assertFalse(release.isNewerThan(version), version)
        }
    }

    @Test fun desktopUsesPublishedTagsWhileAndroidKeepsItsLegacyAtomAndMirrorFormats() {
        for (tag in listOf("2.0.0", "V2.0.0")) {
            assertEquals(tag, StableRelease.tag(" $tag "))
            assertFailsWith<IllegalArgumentException> { DesktopRelease(tag, available = true) }
        }
        assertEquals("1.17.2", StableRelease.atomTag("1.17.2", ""))
        assertNull(StableRelease.atomTag("v2.0.0", "/releases/tag/v2.0.0-Preview1?view=details"))
    }
}
