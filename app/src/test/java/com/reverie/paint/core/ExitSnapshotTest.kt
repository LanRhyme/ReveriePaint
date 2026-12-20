/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.model.Tool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitSnapshotTest {
    private val state = ExitSnapshot.State(
        Page.PAINTING, RenderPerformanceHints.Status.UNAVAILABLE, Tool.BRUSH,
        2048, 4096, 37, 42, 2, true,
    )
    private val sample = ExitSnapshot(1_000L, 86, state, 48, 152, 89, 100)

    @Test
    fun `all built-in tools and hint outcomes round trip within Android byte limit`() {
        for (tool in Tool.entries + null) {
            for (status in RenderPerformanceHints.Status.entries) {
                val snapshot = sample.copy(state = state.copy(tool = tool, adpf = status))
                val bytes = snapshot.encode()
                assertTrue(bytes.size <= 128)
                assertEquals(snapshot, ExitSnapshot.decode(bytes))
            }
        }
    }

    @Test
    fun `absent foreign and truncated summaries do not produce misleading history`() {
        val bytes = sample.encode()
        assertNull(ExitSnapshot.decode(null))
        for (length in bytes.indices) assertNull(ExitSnapshot.decode(bytes.copyOf(length)))
        assertNull(ExitSnapshot.decode(bytes.copyOf(129)))
        assertNull(ExitSnapshot.decode(bytes + 1.toByte()))
        bytes[3]++
        assertNull(ExitSnapshot.decode(bytes))
    }

    @Test
    fun `report identifies sample age and never attributes a canvas to the home page`() {
        val report = sample.describe(2_345)
        assertTrue(report.contains("ageMs=1345"))
        assertTrue(report.contains("ADPF=UNAVAILABLE"))
        assertTrue(report.contains("canvas=2048x4096 layers=37 tool=brush strokes=42 pending=2 autoSaving=true"))
        val home = sample.copy(state = state.copy(page = Page.HOME)).describe(999)
        assertFalse(home.contains("canvas="))
        assertTrue(home.contains("ageMs=unknown"))
    }

    @Test
    fun `retain system kill details without treating every OTHER as Binder exhaustion`() {
        assertEquals("OTHER", ProcessExitDiagnostics.reasonLabel(13))
        assertEquals("ANR", ProcessExitDiagnostics.reasonLabel(6))
        assertEquals("UNMAPPED", ProcessExitDiagnostics.reasonLabel(2026))
        assertEquals("<empty>", ProcessExitDiagnostics.description(null))
        val detail = ProcessExitDiagnostics.description("Too many Binders sent to SYSTEM\npassword=secret123")
        assertTrue(detail.startsWith("Too many Binders sent to SYSTEM"))
        assertFalse(detail.contains('\n'))
        assertFalse(detail.contains("secret123"))
        assertTrue(ProcessExitDiagnostics.description("x".repeat(1024)).length <= 512)
    }
}
