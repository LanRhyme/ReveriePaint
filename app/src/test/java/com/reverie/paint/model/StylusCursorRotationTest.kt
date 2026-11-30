/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class StylusCursorRotationTest {

    @Test
    fun `cursor angle always includes barrel roll, even for rotation-sensor brushes`() {
        // issue #262: 笔刷把 rotation sensor 设为 rotation 时, 引擎按动态曲线逐落印取角,
        // 但仍必须把实时侧旋写进光标朝向 —— 历史实现在这个分支把 roll 置零, 导致"转笔光标不转"。
        val angle = StylusCursorRotation.degrees(
            brushAngle = 30.0,
            brushRotation = 10.0,
            barrelRoll = -45.0,
            motionDegrees = 0f,
            canvasRotation = 0f,
        )
        assertEquals(-5f, angle, 0.001f)
    }

    @Test
    fun `motion direction and canvas rotation are additive`() {
        val angle = StylusCursorRotation.degrees(
            brushAngle = 0.0,
            brushRotation = 0.0,
            barrelRoll = 12.5,
            motionDegrees = 45f,
            canvasRotation = 90f,
        )
        assertEquals(147.5f, angle, 0.001f)
    }

    @Test
    fun `zero inputs keep the cursor axis aligned`() {
        assertEquals(
            0f,
            StylusCursorRotation.degrees(0.0, 0.0, 0.0, 0f, 0f),
            0.0001f,
        )
    }
}
