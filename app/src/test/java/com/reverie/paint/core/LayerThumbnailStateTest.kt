/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class LayerThumbnailStateTest {
    @Test fun `first partial refresh after eviction restores every layer but document changes reset eviction`() {
        val state = LayerThumbnailState<String>()
        val old = state.generation
        state.publish(old, 1L, "ink")
        state.clear(evicted = true)
        state.publish(old, 1L, "late")
        assertNull(state[1L])
        assertTrue(state.evicted)
        state.enqueue(setOf(2L))
        assertNull(state.consume())
        assertFalse(state.evicted)
        state.enqueue(setOf(1L))
        assertEquals(setOf(1L), state.consume())
        state.clear(evicted = true)
        state.clear()
        assertFalse(state.evicted)
    }

    @Test fun `partial requests merge and full refresh wins in either order`() {
        val state = LayerThumbnailState<String>()
        state.enqueue(setOf(1L, 2L))
        state.enqueue(setOf(2L, 3L))
        assertEquals(setOf(1L, 2L, 3L), state.consume())
        state.enqueue(setOf(1L))
        state.enqueue(null)
        state.enqueue(setOf(2L))
        assertNull(state.consume())
        state.enqueue(emptySet())
        assertEquals(emptySet<Long>(), state.consume())
    }

    @Test fun `old callbacks cannot replace or prune a new document using the same id`() {
        val state = LayerThumbnailState<String>()
        val old = state.generation
        state.publish(old, 1L, "first")
        state.clear()
        assertNull(state[1L])
        state.publish(state.generation, 1L, "second")
        state.publish(old, 1L, "late")
        state.retain(old, emptySet())
        assertEquals("second", state[1L])
        state.publish(state.generation, 2L, "other")
        state.retain(state.generation, setOf(2L))
        assertNull(state[1L])
        assertEquals("other", state[2L])
    }

    @Test fun `clear only cancels the owning session and resets pending work`() {
        val first = LayerThumbnailState<String>()
        val second = LayerThumbnailState<String>()
        val job = Job()
        first.enqueue(null)
        first.deferred = job
        second.deferred = Job()
        first.refreshing = true
        first.pending = true
        first.clear()
        assertTrue(job.isCancelled)
        assertTrue(second.deferred!!.isActive)
        assertFalse(first.refreshing)
        assertFalse(first.pending)
        first.enqueue(setOf(3L))
        assertEquals(setOf(3L), first.consume())
        second.clear()
    }
}
