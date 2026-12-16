/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.*
import org.junit.Test

class HostSlotTest {
    private data class Owner(val id: Int)

    @Test
    fun `late detach of an equal but replaced owner preserves the new binding`() {
        val slot = HostSlot<Owner, Any>()
        val first = Owner(1)
        val next = Owner(1)
        val service = Any()
        slot.attach(first, Any())
        slot.attach(next, service)
        assertFalse(slot.detach(first))
        assertSame(next, slot.current?.owner)
        assertSame(service, slot.current?.service)
        assertTrue(slot.detach(next))
        assertNull(slot.current)
    }

    @Test
    fun `reattach after repeated detach only publishes the fresh service`() {
        val slot = HostSlot<Owner, Any>()
        val owner = Owner(1)
        assertNull(slot.current)
        slot.attach(owner, Any())
        assertTrue(slot.detach(owner))
        assertFalse(slot.detach(owner))
        val fresh = Any()
        slot.attach(owner, fresh)
        assertSame(fresh, slot.current?.service)
    }
}
