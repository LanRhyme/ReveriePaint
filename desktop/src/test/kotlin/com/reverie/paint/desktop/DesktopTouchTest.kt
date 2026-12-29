// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.reverie.paint.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import com.reverie.paint.desktop.core.ReverieCoreBridge
import java.awt.event.MouseEvent.*
import kotlin.test.*

class DesktopTouchTest {
    private val times = mutableListOf<Long>()
    private val types = mutableListOf<PointerEventType>()
    private val pointers = mutableListOf<List<Pair<Long, Boolean>>>()
    private val positions = mutableListOf<List<Offset>>()
    private var cancellations = 0
    private val contacts = DesktopContacts({ type, points, time ->
        assertTrue(points.all { it.type == PointerType.Touch })
        times += time
        types += type
        pointers += points.map { it.id.value to it.pressed }
        positions += points.map { it.position }
    }, { cancellations++ })

    @Test fun eachFrameIncludesStationaryPeersAndTheLiftingFingerExactlyOnce() {
        contacts.accept(0, 10, 20, -11, 1)
        contacts.accept(-1, 22, 30, -1, 1)
        contacts.accept(-1, 24, 30, 5, 2)
        contacts.accept(0, -2, 5, 8, 3)
        contacts.accept(-1, 24, 30, 7, 3)
        assertTrue(contacts.empty)
        assertEquals(listOf(0L, 10L, 16L, 19L, 19L), times.map { it - times.first() })
        assertEquals(listOf(1L to true, 4294967296L to true), pointers[1])
        assertEquals(listOf(Offset(10f, 20f), Offset(24f, 30f)), positions[2])
        assertEquals(listOf(1L to false, 4294967296L to true), pointers[3])
        assertEquals(Offset(-2f, 5f), positions[3].first())
        assertEquals(listOf(4294967296L to false), pointers.last())
        assertEquals(listOf(PointerEventType.Press, PointerEventType.Press, PointerEventType.Move,
            PointerEventType.Release, PointerEventType.Release), types)
    }

    @Test fun cancellationDiscardsTheGroupAndOrphanPacketsCannotRestartIt() {
        contacts.accept(1, 0, 0, 0, 1)
        contacts.accept(2, 0, 0, 0, 1)
        contacts.accept(1, 0, 0, 1, 4)
        contacts.cancel()
        contacts.accept(2, 0, 0, 1, 2)
        contacts.accept(1, 0, 0, 1, 3)
        assertEquals(1, cancellations)
        assertEquals(2, types.size)
        contacts.accept(1, 3, 4, 4, 1)
        contacts.accept(1, 3, 4, 5, 3)
        assertEquals(PointerEventType.Release, types.last())
        assertTrue(contacts.empty)
    }

    @Test fun invalidFramesNeverLeaveAStuckContact() {
        contacts.accept(11, 1, 2, 0, 1)
        contacts.accept(11, 1, 2, 0, 1)
        assertTrue(contacts.empty)
        repeat(33) { contacts.accept(it, 5, 6, it, 1) }
        assertTrue(contacts.empty)
        contacts.accept(1, 1, 2, 0, 1)
        contacts.accept(1, 1, 2, 0, -1)
        assertTrue(contacts.empty)
        assertEquals(3, cancellations)
    }

    @Test fun primaryMouseCopyIsFilteredThroughDragAndClickOnlyOnce() {
        val gate = TouchMouseFilter()
        gate.down(100, 90, 1024L)
        assertFalse(gate.filter(MOUSE_PRESSED, BUTTON3, 1025, 100, 90))
        assertTrue(gate.filter(MOUSE_PRESSED, BUTTON1, 1020, 102, 91))
        assertTrue(gate.filter(MOUSE_DRAGGED, NOBUTTON, 1500, 301, 303))
        assertTrue(gate.filter(MOUSE_RELEASED, BUTTON1, 1550, 303, 303))
        assertTrue(gate.filter(MOUSE_CLICKED, BUTTON1, 1550, 303, 303))
        assertFalse(gate.filter(MOUSE_PRESSED, BUTTON1, 1560, 100, 90))
        assertFalse(gate.filter(MOUSE_RELEASED, BUTTON1, 1590, 100, 90))
    }

    @Test fun unmatchedPressNeverConsumesAnOrdinaryMouseStroke() {
        for ((offset, age) in listOf(4 to 0L, 0 to 65L, 0 to -65L, Int.MAX_VALUE to 0L)) {
            val gate = TouchMouseFilter()
            gate.down(0, 45, 200L)
            assertFalse(gate.filter(MOUSE_PRESSED, BUTTON1, 200 + age, offset, 45))
            assertFalse(gate.filter(MOUSE_DRAGGED, NOBUTTON, 300, 0, 45))
            assertFalse(gate.filter(MOUSE_RELEASED, BUTTON1, 305, 0, 45))
        }
    }

    @Test fun nativeDeviceRejectsAbsentSurfaceAndInvalidReads() {
        assertEquals(0L, ReverieCoreBridge.openTouch(0))
        assertEquals(-1, ReverieCoreBridge.readTouch(0L, IntArray(320)))
        assertEquals(-1, ReverieCoreBridge.readTouch(-1L, IntArray(319)))
        assertEquals(-1, ReverieCoreBridge.readTouch(-1L, IntArray(320)))
        ReverieCoreBridge.closeTouch(-1L)
    }
}
