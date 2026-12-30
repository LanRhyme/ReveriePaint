// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtImportException
import com.reverie.paint.model.SrtStoryboard
import kotlin.test.*

class RasterStoryboardTest {
    private val cues = listOf(SrtCue(0, 1000, "A"), SrtCue(2000, 3000, "B"), SrtCue(4000, 5000, "C"))
    private val board = RasterStoryboard(cues, listOf(0, 1, 2), 24, 1, true)

    private fun timeline(vararg times: Int) = RasterTimeline(
        12, 0, 10, 1, listOf(RasterTrack(1, times.map { RasterKeyframe(it) }, lastHold = 3)), storyboard = board,
    )

    @Test fun strictUnicodeAndTimingSurviveSharedImportAndStoredRoundTrip() {
        assertEquals("中", SrtStoryboard.decode(byteArrayOf(-1, -2, 45, 78)))
        assertEquals("中", SrtStoryboard.decode(byteArrayOf(-2, -1, 78, 45)))
        for (bytes in listOf(byteArrayOf(-61, 40), byteArrayOf(-1, -2, 1), byteArrayOf(-2, -1, -40, 0))) {
            assertFailsWith<SrtImportException> { SrtStoryboard.decode(bytes) }
        }
        val source = "\uFEFF00:00:02.003 --> 00:00:03,004\r\n中\r\n文\r\n \r\n" +
            "2\r\n00:00:00,001 --> 00:00:01,004\r\nfirst"
        val parsed = SrtStoryboard.parseImport(source)
        assertEquals(listOf(SrtCue(1, 1004, "first"), SrtCue(2003, 3004, "中\n文")), parsed)
        assertEquals("01:02:03,004", SrtStoryboard.timestamp(3_723_004))
        assertEquals(parsed, SrtStoryboard.parseStored(SrtStoryboard.decode(SrtStoryboard.encode(parsed))))
        assertFailsWith<SrtImportException> { SrtStoryboard.parseMapped(source) }
        assertFailsWith<SrtImportException> { SrtStoryboard.parseImport("line --> broken") }
    }

    @Test fun plainTextUsesOneShotPerNonblankLineAndRetainsBlankSplitDrafts() {
        val parsed = SrtStoryboard.parseImport("\uFEFFleft\r\n \r\nright")
        assertEquals(listOf(SrtCue(0, 1000, "left"), SrtCue(1000, 2000, "right")), parsed)
        val drafts = assertNotNull(SrtStoryboard.splitCue(parsed, 0, "left", ""))
        assertEquals(listOf("left", "", "right"), drafts.map { it.text })
        assertTrue(board.copy(cues = drafts).valid())
        assertEquals(listOf(0, 1, 2), SrtStoryboard.oneFrameShots(drafts).map { it.start })
        val script = SrtStoryboard.encode(drafts).decodeToString()
        assertEquals(drafts, SrtStoryboard.parseStored(script))
        assertFailsWith<SrtImportException> { SrtStoryboard.parse(script) }
    }

    @Test fun boundedParserHandlesLongSeparatorsAndRejectsExcessCues() {
        val text = SrtStoryboard.encode(cues).decodeToString().replace("\n\n", "\n".repeat(20_000))
        assertEquals(cues, SrtStoryboard.parse(text))
        for (value in listOf("x\n".repeat(1001), "x".repeat(SrtStoryboard.MAX_BYTES + 1))) {
            val error = assertFailsWith<SrtImportException> { SrtStoryboard.parseImport(value) }
            assertEquals(SrtImportException.Reason.TOO_LARGE, error.reason)
        }
    }

    @Test fun singleFrameModeFollowsResizedKeysAndSkipsDeletedCaptions() {
        val clip = timeline(0, 5, 6)
        val shots = board.shots(clip)
        assertEquals(cues, shots.map { it.cue })
        assertEquals(listOf(0, 5, 6), shots.map { it.start })
        assertEquals(listOf(5, 6, 9), shots.map { it.endExclusive })
        assertEquals(0, SrtStoryboard.findActiveFrameIndex(shots, 4))
        assertEquals(1, SrtStoryboard.findActiveFrameIndex(shots, 5))
        assertEquals(-1, SrtStoryboard.findActiveFrameIndex(shots, 9))
        val deleted = board.copy(frames = listOf(0, -1, 6))
        assertEquals(listOf(0, 2), deleted.visibleIndices)
        // An extra key does not resurrect a deleted caption or split a held shot.
        assertEquals(listOf(6, 9), deleted.shots(clip).map { it.endExclusive })
        assertEquals(listOf(0, 7), deleted.shots(timeline(0, 7)).map { it.start })
        val hidden = board.copy(frames = listOf(-1, -1, -1))
        assertTrue(hidden.valid())
        assertEquals(cues, hidden.cues)
        assertTrue(hidden.visibleIndices.isEmpty() && hidden.shots(clip).isEmpty())
    }

    @Test fun incompleteMappingKeepsTextWithoutMisdirectingJumps() {
        val clip = timeline(0, 4)
        for (script in listOf(board, board.copy(frames = emptyList()), board.copy(layer = null))) {
            assertEquals(listOf(0, 1, 2), script.visibleIndices)
            assertTrue(script.shots(clip).isEmpty())
        }
        assertTrue(board.copy(layer = null).shots(timeline(0, 1, 2)).isEmpty())
        val legacy = board.copy(frames = emptyList())
        assertEquals(listOf(0, 5, 7), legacy.shots(timeline(0, 5, 7)).map { it.start })
    }

    @Test fun timedLegacyReferencesUseStoredFpsAndKeepGapsEvenOutsidePlaybackRange() {
        val timed = board.copy(singleFrame = false, layer = null, frames = emptyList())
        val shots = timed.shots(timeline(0))
        assertEquals(listOf(0, 48, 96), shots.map { it.start })
        assertEquals(-1, SrtStoryboard.findActiveFrameIndex(shots, 24))
        val collision = timed.copy(cues = listOf(SrtCue(0, 1, "a"), SrtCue(1, 2, "b")))
        assertTrue(collision.shots(timeline(0)).isEmpty())
        val late = timed.copy(cues = listOf(SrtCue(86_399_000, 86_399_999, "end")))
        assertTrue(late.valid())
        assertTrue(late.shots(timeline(0)).isEmpty())
    }

    @Test fun rejectAmbiguousOrLossyEditsBeforeSaving() {
        assertTrue(board.valid())
        for (frames in listOf(listOf(0), listOf(0, 0, 1), listOf(2, -1, 1), listOf(-2, 1, 2), listOf(0, 1, 1000001))) {
            assertFalse(board.copy(frames = frames).valid())
        }
        for (text in listOf(
            "a\n\nb", "a\u0000b", "a\rb", "a\uD800b", " a", "a ", "x".repeat(SrtStoryboard.MAX_BYTES),
        )) {
            assertFalse(board.copy(cues = cues.dropLast(1) + cues.last().copy(text = text)).valid())
        }
        assertFalse(board.copy(cues = cues.reversed()).valid())
        assertFalse(board.copy(cues = emptyList(), frames = emptyList()).valid())
        assertFalse(board.copy(layer = -1).valid())
        assertFalse(board.copy(singleFrame = false).valid())
        assertFalse(board.copy(fps = 241).valid())
    }
}
