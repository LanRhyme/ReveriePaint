/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenericStylusProtocolTest {

    @Test
    fun `palm contact and rejection preserve the pen but pinch and pen cancellation interrupt a stroke`() {
        with(GenericStylusProtocol) {
            assertFalse(interruptsStroke(ACTION_POINTER_DOWN, 1, 0, 0, 33))
            assertFalse(interruptsStroke(ACTION_POINTER_UP, 0, 1, FLAG_CANCELED, 33))
            assertTrue(interruptsStroke(ACTION_POINTER_DOWN, 1, -1, 0, 33))
            assertTrue(interruptsStroke(ACTION_POINTER_DOWN, 1, 1, 0, 33))
            assertTrue(interruptsStroke(ACTION_POINTER_UP, 1, 1, FLAG_CANCELED, 33))
            assertFalse(interruptsStroke(ACTION_POINTER_UP, 1, 1, 0, 33))
            assertTrue(interruptsStroke(ACTION_CANCEL, 0, 1, 0, 30))
        }
    }

    @Test
    fun `stylus channel separates three barrel buttons and never treats tip touch as side button`() {
        val touchOnly = GenericStylusProtocol.BUTTON_PRIMARY
        assertFalse(GenericStylusProtocol.hasAnySideButtonBit(touchOnly))
        for (kind in GenericButtonKind.entries) {
            assertFalse(
                GenericStylusProtocol.isMotionButtonDown(
                    kind = kind,
                    buttonState = touchOnly,
                    actionMasked = 0,
                    actionButton = 0,
                    useStylusChannel = false,
                ),
            )
            assertFalse(
                GenericStylusProtocol.isMotionButtonDown(
                    kind = kind,
                    buttonState = touchOnly,
                    actionMasked = 0,
                    actionButton = 0,
                    useStylusChannel = true,
                ),
            )
        }

        // 标准手写笔模式下: STYLUS_PRIMARY -> 1, STYLUS_SECONDARY -> 2, TERTIARY/BACK/FORWARD -> 3
        val stylusThird = GenericStylusProtocol.BUTTON_TERTIARY
        val rememberedChannel = GenericStylusProtocol.isStylusSpecificChannel(
            buttonState = stylusThird,
            actionButton = 0,
            rememberedStylusChannel = true,
        )
        assertTrue(rememberedChannel)
        assertFalse(GenericStylusProtocol.isMotionButtonDown(GenericButtonKind.PRIMARY, stylusThird, 0, 0, rememberedChannel))
        assertFalse(GenericStylusProtocol.isMotionButtonDown(GenericButtonKind.SECONDARY, stylusThird, 0, 0, rememberedChannel))
        assertTrue(GenericStylusProtocol.isMotionButtonDown(GenericButtonKind.TERTIARY, stylusThird, 0, 0, rememberedChannel))
    }

    @Test
    fun `mouse fallback channel maps secondary, tertiary and back-forward to three side buttons`() {
        val useStylus = GenericStylusProtocol.isStylusSpecificChannel(
            buttonState = GenericStylusProtocol.BUTTON_SECONDARY,
            actionButton = 0,
            rememberedStylusChannel = false,
        )
        assertFalse(useStylus)

        assertTrue(
            GenericStylusProtocol.isMotionButtonDown(
                GenericButtonKind.PRIMARY,
                GenericStylusProtocol.BUTTON_SECONDARY,
                0,
                0,
                useStylus,
            ),
        )
        assertTrue(
            GenericStylusProtocol.isMotionButtonDown(
                GenericButtonKind.SECONDARY,
                GenericStylusProtocol.BUTTON_TERTIARY,
                0,
                0,
                useStylus,
            ),
        )
        assertTrue(
            GenericStylusProtocol.isMotionButtonDown(
                GenericButtonKind.TERTIARY,
                GenericStylusProtocol.BUTTON_FORWARD,
                0,
                0,
                useStylus,
            ),
        )
    }

    @Test
    fun `tail is only a key and never aliases a motion button`() {
        with(GenericStylusProtocol) {
            for (stylus in listOf(false, true)) {
                for (bit in listOf(1, 2, 4, 8, 16, 32, 64)) {
                    assertFalse(isMotionButtonDown(GenericButtonKind.TAIL, bit, ACTION_BUTTON_PRESS, bit, stylus))
                    assertFalse(isMotionButtonRelease(GenericButtonKind.TAIL, ACTION_BUTTON_RELEASE, bit, stylus))
                }
            }
        }
    }

    @Test
    fun `keycodes classify three side buttons, tail and stylus double-tap independently`() {
        assertEquals(
            GenericStylusSlot.PRIMARY,
            GenericStylusProtocol.classifyKeyCode(GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_PRIMARY, false),
        )
        assertEquals(
            GenericStylusSlot.SECONDARY,
            GenericStylusProtocol.classifyKeyCode(GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_SECONDARY, false),
        )
        assertEquals(
            GenericStylusSlot.TERTIARY,
            GenericStylusProtocol.classifyKeyCode(GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_TERTIARY, false),
        )
        assertEquals(
            GenericStylusSlot.TAIL,
            GenericStylusProtocol.classifyKeyCode(GenericStylusProtocol.KEYCODE_STYLUS_BUTTON_TAIL, false),
        )
        assertEquals(
            GenericStylusSlot.TERTIARY,
            GenericStylusProtocol.classifyKeyCode(GenericStylusProtocol.KEYCODE_BUTTON_3, false),
        )

        // 硬件双击扩展键必须来自手写笔设备, 非手写笔设备放行给全局快捷键
        assertNull(GenericStylusProtocol.classifyKeyCode(GenericStylusProtocol.KEYCODE_F19, isStylusDevice = false))
        assertEquals(
            GenericStylusSlot.DOUBLE_TAP,
            GenericStylusProtocol.classifyKeyCode(GenericStylusProtocol.KEYCODE_F19, isStylusDevice = true),
        )
        assertEquals(
            GenericStylusSlot.DOUBLE_TAP,
            GenericStylusProtocol.classifyKeyCode(GenericStylusProtocol.KEYCODE_F20, isStylusDevice = true),
        )
    }

    @Test
    fun `tracker handles zero-delay single click, double click, long press, debounce and stroke suppression`() {
        val tracker = GenericSideButtonTracker()

        // 1. 未启用双击时, 松手零延迟触发单击
        assertTrue(tracker.onPressed(100L))
        assertEquals(
            GenericButtonReleaseOutcome.SINGLE_CLICK,
            tracker.onReleased(140L, holdToEraseEnabled = true, supportsDoubleClick = false, supportsLongPress = false),
        )

        // 2. 跨通道重复 ACTION_UP 在防抖窗口 (<80ms) 内被静默丢弃
        assertEquals(
            GenericButtonReleaseOutcome.IGNORED_DEBOUNCE,
            tracker.onReleased(165L, holdToEraseEnabled = true, supportsDoubleClick = false, supportsLongPress = false),
        )

        // 3. 启用双击时, 两次快速点击触发 DOUBLE_CLICK
        assertTrue(tracker.onPressed(300L))
        assertEquals(
            GenericButtonReleaseOutcome.PENDING_SINGLE_CLICK,
            tracker.onReleased(340L, holdToEraseEnabled = true, supportsDoubleClick = true, supportsLongPress = false),
        )
        assertTrue(tracker.onPressed(430L))
        assertEquals(
            GenericButtonReleaseOutcome.DOUBLE_CLICK,
            tracker.onReleased(470L, holdToEraseEnabled = true, supportsDoubleClick = true, supportsLongPress = false),
        )

        // 4. KeyEvent 按下 (NaN 坐标) 后首笔落笔应以首个接触点为基准, 小幅抖动不抑制单击, 实质运笔则抑制
        assertTrue(tracker.onPressed(700L))
        tracker.recordTouchMove(500f, 500f, 0.4f, isContact = true)
        tracker.recordTouchMove(505f, 504f, 0.5f, isContact = true)
        assertFalse(tracker.strokeHappened)
        tracker.recordTouchMove(540f, 500f, 0.5f, isContact = true)
        assertTrue(tracker.strokeHappened)
        assertEquals(
            GenericButtonReleaseOutcome.SUPPRESSED_BY_ERASE_STROKE,
            tracker.onReleased(780L, holdToEraseEnabled = true, supportsDoubleClick = true, supportsLongPress = true),
        )

        // 5. 长按超阈值 (>450ms) 且未画笔画时触发 LONG_PRESS
        assertTrue(tracker.onPressed(1000L))
        assertEquals(
            GenericButtonReleaseOutcome.LONG_PRESS,
            tracker.onReleased(1500L, holdToEraseEnabled = true, supportsDoubleClick = true, supportsLongPress = true),
        )
    }

    @Test
    fun `pointer cancel detects ACTION_CANCEL and API 33 plus ACTION_POINTER_UP with FLAG_CANCELED`() {
        assertTrue(GenericStylusProtocol.isPointerCanceled(GenericStylusProtocol.ACTION_CANCEL, 0, 29))
        assertFalse(
            GenericStylusProtocol.isPointerCanceled(
                GenericStylusProtocol.ACTION_POINTER_UP,
                GenericStylusProtocol.FLAG_CANCELED,
                32,
            ),
        )
        assertTrue(
            GenericStylusProtocol.isPointerCanceled(
                GenericStylusProtocol.ACTION_POINTER_UP,
                GenericStylusProtocol.FLAG_CANCELED,
                33,
            ),
        )
        assertFalse(
            GenericStylusProtocol.isPointerCanceled(
                GenericStylusProtocol.ACTION_POINTER_UP,
                0,
                34,
            ),
        )
    }
}
