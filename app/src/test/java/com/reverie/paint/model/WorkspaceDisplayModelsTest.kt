/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceDisplayModelsTest {
    @Test
    fun `first install and previous setup each prompt once per revision`() {
        assertEquals(WorkspaceSetupStage.FIRST_RUN, WorkspaceSetupStage.fromPrefs(false, false))
        assertEquals(WorkspaceSetupStage.UPGRADE, WorkspaceSetupStage.fromPrefs(true, false))
        assertEquals(WorkspaceSetupStage.DONE, WorkspaceSetupStage.fromPrefs(false, true))
        assertEquals(WorkspaceSetupStage.DONE, WorkspaceSetupStage.fromPrefs(true, true))
    }

    @Test
    fun `confirming the upgrade preserves the selected startup tab`() {
        for (mode in HomeEntryMode.entries) {
            assertEquals(mode, mode.withHomeVisible(mode.studioHomeVisible))
            assertEquals(HomeEntryMode.HIDDEN, mode.withHomeVisible(false))
        }
        assertEquals(HomeEntryMode.STUDIO, HomeEntryMode.HIDDEN.withHomeVisible(true))
    }


    @Test
    fun `scale config clamps and snaps to 5 percent steps`() {
        assertEquals(1.0f, AppScaleConfig.sanitizeUiScale(Float.NaN), 0.001f)
        assertEquals(AppScaleConfig.UI_MIN, AppScaleConfig.sanitizeUiScale(0.4f), 0.001f)
        assertEquals(AppScaleConfig.UI_MAX, AppScaleConfig.sanitizeUiScale(1.8f), 0.001f)
        assertEquals(1.10f, AppScaleConfig.sanitizeUiScale(1.08f), 0.001f)

        assertEquals(AppScaleConfig.FONT_MIN, AppScaleConfig.sanitizeFontScale(0.5f), 0.001f)
        assertEquals(AppScaleConfig.FONT_MAX, AppScaleConfig.sanitizeFontScale(2.0f), 0.001f)
        assertEquals(1.15f, AppScaleConfig.sanitizeFontScale(1.14f), 0.001f)
    }

    @Test
    fun `home entry mode resolves studio gallery and hidden modes`() {
        assertEquals(HomeEntryMode.STUDIO, HomeEntryMode.fromPrefs(studioHomeVisible = true, defaultTab = 0))
        assertEquals(HomeEntryMode.GALLERY, HomeEntryMode.fromPrefs(studioHomeVisible = true, defaultTab = 1))
        assertEquals(HomeEntryMode.HIDDEN, HomeEntryMode.fromPrefs(studioHomeVisible = false, defaultTab = 0))

        assertEquals(1, HomeEntryMode.HIDDEN.sanitizeSelectedTab(0))
        assertEquals(1, HomeEntryMode.HIDDEN.sanitizeSelectedTab(1))
        assertEquals(2, HomeEntryMode.HIDDEN.sanitizeSelectedTab(2))
        assertEquals(1, HomeEntryMode.HIDDEN.backTargetTab())
        assertEquals(0, HomeEntryMode.STUDIO.backTargetTab())
    }

    @Test
    fun `device shader precheck rejects low memory power save and constrained high res devices`() {
        assertFalse(
            HomeShaderPerfPolicy.isDeviceCapableForDefaultShader(
                totalMemoryMb = 3072L,
                cpuCores = 8,
                isLowRamDevice = false,
                isPowerSaveMode = false,
                maxDisplayEdgePx = 2000,
                sdkInt = 34,
            ),
        )
        assertFalse(
            HomeShaderPerfPolicy.isDeviceCapableForDefaultShader(
                totalMemoryMb = 8192L,
                cpuCores = 8,
                isLowRamDevice = false,
                isPowerSaveMode = true,
                maxDisplayEdgePx = 2160,
                sdkInt = 35,
            ),
        )
        assertFalse(
            HomeShaderPerfPolicy.isDeviceCapableForDefaultShader(
                totalMemoryMb = 6144L,
                cpuCores = 8,
                isLowRamDevice = false,
                isPowerSaveMode = false,
                maxDisplayEdgePx = 2560,
                sdkInt = 34,
            ),
        )
        assertTrue(
            HomeShaderPerfPolicy.isDeviceCapableForDefaultShader(
                totalMemoryMb = 8192L,
                cpuCores = 8,
                isLowRamDevice = false,
                isPowerSaveMode = false,
                maxDisplayEdgePx = 2160,
                sdkInt = 35,
            ),
        )
    }

    @Test
    fun `precheck evaluator rejects laggy startup samples`() {
        val smooth = List(12) { 16.6f }
        assertTrue(HomeShaderPerfPolicy.evaluatePrecheckSamples(smooth, 16.67f))

        val laggy = listOf(16f, 16f, 38f, 41f, 35f, 39f, 18f, 17f, 19f, 33f, 16f, 16f)
        assertFalse(HomeShaderPerfPolicy.evaluatePrecheckSamples(laggy, 16.67f))
    }

    @Test
    fun `runtime watchdog ignores warmup and triggers on sustained drops`() {
        val watchdog = ShaderFrameWatchdog(expectedFrameMs = 16.67f)
        repeat(HomeShaderPerfPolicy.WARMUP_FRAMES) {
            assertFalse(watchdog.recordFrameMs(80f))
        }
        var triggered = false
        repeat(HomeShaderPerfPolicy.CONSECUTIVE_SLOW_TRIGGER) {
            if (watchdog.recordFrameMs(42f)) {
                triggered = true
            }
        }
        assertTrue(triggered)
    }
}
