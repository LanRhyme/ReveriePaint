/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class StarPromptPolicyTest {

    @Test
    fun `fresh install records baseline version without showing dialog`() {
        val decision = StarPromptPolicy.evaluate(
            currentVersionCode = 100,
            lastSeenVersionCode = StarPromptPolicy.UNSET_VERSION_CODE,
            suppressed = false,
            launchCount = 1,
            legacyInstalledVersionCode = StarPromptPolicy.UNSET_VERSION_CODE,
            sponsorPromptShowing = false,
        )
        assertEquals(StarPromptDecision.RECORD_BASELINE_ONLY, decision)
    }

    @Test
    fun `relaunch on same version skips dialog`() {
        val decision = StarPromptPolicy.evaluate(
            currentVersionCode = 100,
            lastSeenVersionCode = 100,
            suppressed = false,
            launchCount = 12,
            legacyInstalledVersionCode = 100,
            sponsorPromptShowing = false,
        )
        assertEquals(StarPromptDecision.SKIP, decision)
    }

    @Test
    fun `version upgrade shows star prompt dialog`() {
        val decision = StarPromptPolicy.evaluate(
            currentVersionCode = 101,
            lastSeenVersionCode = 100,
            suppressed = false,
            launchCount = 20,
            legacyInstalledVersionCode = 101,
            sponsorPromptShowing = false,
        )
        assertEquals(StarPromptDecision.SHOW, decision)
    }

    @Test
    fun `existing user upgrading from version without baseline shows star prompt dialog`() {
        val byLegacyVersion = StarPromptPolicy.evaluate(
            currentVersionCode = 101,
            lastSeenVersionCode = StarPromptPolicy.UNSET_VERSION_CODE,
            suppressed = false,
            launchCount = 1,
            legacyInstalledVersionCode = 100,
            sponsorPromptShowing = false,
        )
        assertEquals(StarPromptDecision.SHOW, byLegacyVersion)

        val byLaunchCount = StarPromptPolicy.evaluate(
            currentVersionCode = 101,
            lastSeenVersionCode = StarPromptPolicy.UNSET_VERSION_CODE,
            suppressed = false,
            launchCount = 5,
            legacyInstalledVersionCode = StarPromptPolicy.UNSET_VERSION_CODE,
            sponsorPromptShowing = false,
        )
        assertEquals(StarPromptDecision.SHOW, byLaunchCount)
    }

    @Test
    fun `sponsor prompt conflict defers star prompt to next launch`() {
        val decision = StarPromptPolicy.evaluate(
            currentVersionCode = 101,
            lastSeenVersionCode = 100,
            suppressed = false,
            launchCount = 25,
            legacyInstalledVersionCode = 101,
            sponsorPromptShowing = true,
        )
        assertEquals(StarPromptDecision.DEFER_FOR_HIGHER_PRIORITY, decision)
    }

    @Test
    fun `suppressed flag permanently skips star prompt even across upgrades`() {
        val decision = StarPromptPolicy.evaluate(
            currentVersionCode = 200,
            lastSeenVersionCode = 100,
            suppressed = true,
            launchCount = 50,
            legacyInstalledVersionCode = 100,
            sponsorPromptShowing = false,
        )
        assertEquals(StarPromptDecision.SKIP, decision)
    }
}
