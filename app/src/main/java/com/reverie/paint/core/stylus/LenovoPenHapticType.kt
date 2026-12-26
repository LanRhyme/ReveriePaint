/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.stylus

/**
 * Lenovo ZUI Notes continuous haptic IDs for supported pen types.
 *
 * The numeric [id] values match the IDs consumed by Lenovo's ZUI Notes
 * pen-haptic service. Keep them stable; they are part of the external
 * system contract.
 *
 * [ART_PEN] and [PAINT_PEN] are accepted by the service but have no haptic
 * feedback on current firmware; [LenovoPenTypeMapper] falls back to verified
 * profiles instead of emitting them.
 */
enum class LenovoPenHapticType(val id: Int) {
    BALL_POINT_PEN(32),
    PENCIL(33),
    CHISEL_MARKER(34),
    ERASER(35),
    LENOVO_PEN(36),
    ART_PEN(42),
    FINE_TIP_MARKER(43),
    CALLIGRAPHY_PEN(44),
    PAINT_PEN(45),
}
