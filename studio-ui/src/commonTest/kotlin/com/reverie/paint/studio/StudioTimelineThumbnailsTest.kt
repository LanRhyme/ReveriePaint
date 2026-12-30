// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioTimelineThumbnailsTest {
    private val requests = mutableListOf<ThumbnailKey>()
    private val replies = mutableListOf<(TimelineThumbnail?) -> Unit>()
    private val cache = TimelineThumbnailCache({ id, time, callback ->
        requests += ThumbnailKey(id, time)
        replies += callback
    }, capacity = 2)
    private val a = ThumbnailKey(1, 4)
    private val b = ThumbnailKey(2, 4)
    private val c = ThumbnailKey(1, 12)
    private val blank = TimelineThumbnail(null, true)

    @Test fun queuedObserversShareOneReadAndOffscreenKeysAreSkipped() {
        val results = mutableListOf<TimelineThumbnail?>()
        cache.watch(a) { results += it }
        cache.watch(a) { results += it }
        val detach = cache.watch(b) { fail("Scrolled out of view") }
        cache.watch(c) { results += it }
        assertEquals(listOf(a), requests)
        detach()
        replies[0](blank)
        assertEquals(listOf(a, c), requests)
        assertEquals(2, results.size)
        assertSame(blank, results.first())
        replies[0](null)
        assertEquals(2, results.size)
        replies[1](null)
        assertNull(results.last())
        assertNull(cache.peek(c))
        cache.watch(c) { results += it }
        assertEquals(listOf(a, c, c), requests)
        replies[2](blank)
        assertSame(blank, results.last())
    }

    @Test fun lateAnswersNeverOverwriteAReplacementCacheOrNotifyDetachedObservers() {
        val detach = cache.watch(a) { fail("Stale observer") }
        detach()
        val results = mutableListOf<TimelineThumbnail?>()
        cache.watch(a) { results += it }
        assertEquals(listOf(a), requests)
        replies.single()(blank)
        assertSame(blank, results.single())
        cache.watch(b) { fail("Old revision") }
        cache.watch(c) { fail("Old revision") }
        cache.close()
        replies.last()(blank)
        cache.watch(a) { fail("Closed cache") }
        assertNull(cache.peek(a))
        assertNull(cache.peek(b))
        assertEquals(listOf(a, b), requests)
    }

    @Test fun synchronousReadsAreBoundedAndRecentlyWatchedKeysStayCached() {
        val immediate = TimelineThumbnailCache({ id, time, callback ->
            requests += ThumbnailKey(id, time)
            callback(blank)
        }, capacity = 2)
        listOf(a, b, a, c).forEach { key -> immediate.watch(key) { assertSame(blank, it) } }
        assertEquals(listOf(a, b, c), requests)
        assertSame(blank, immediate.peek(a))
        assertNull(immediate.peek(b))
        assertSame(blank, immediate.peek(c))
    }
}
