// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StudioAutoSaveTest {
    @Test
    fun idleCheckpointsUpdateRecoveryWithoutShowingThePeriodicNotice() = runBlocking {
        val state = StudioState()
        var notices = 0
        val listener = launch(start = CoroutineStart.UNDISPATCHED) {
            state.autoSaveNotices.collect { notices++ }
        }
        try {
            state.autoSaveToastEnabled = true
            state.checkpointSaved(periodic = false)
            yield()
            assertTrue(state.hasCheckpoint)
            assertEquals(0, notices)
            state.checkpointSaved()
            yield()
            assertEquals(1, notices)
            state.autoSaveToastEnabled = false
            state.checkpointSaved()
            yield()
            assertEquals(1, notices)
        } finally {
            listener.cancel()
        }
    }
}
