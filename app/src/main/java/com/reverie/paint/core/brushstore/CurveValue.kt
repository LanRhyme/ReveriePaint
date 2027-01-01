/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

typealias CurveValue = com.reverie.paint.document.kpp.CurveValue

fun com.reverie.paint.model.DynamicOptionConfig.toCurveValue(): CurveValue =
    CurveValue(
        enabled = enabled,
        sensorId = sensorId.ifBlank { "pressure" },
        curve = toKritaCurveString(),
        strength = strength.toDouble(),
    )

fun com.reverie.paint.model.DynamicOptionConfig.toCurveXml(): String = toCurveValue().encode()

