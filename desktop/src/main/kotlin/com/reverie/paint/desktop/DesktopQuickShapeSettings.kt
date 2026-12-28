// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.QuickShapeStrokeCapture
import com.reverie.paint.studio.QuickShapeOptions
import org.json.JSONObject

/** Android stores these exact keys in the settings and layout category, outside the stylus group. */
internal fun QuickShapeOptions.backupValues(): Map<String, Any> = mapOf(
    "quickShapeEnabledV2" to enabled,
    "quickShapeHoldDelayMs" to delayMs,
    "quickShapeQuadrilateralEnabled" to quadrilaterals,
    "quickShapeCurveEnabled" to curves,
    "quickShapeArcEnabled" to arcs,
    "quickShapeRelaxedEnabled" to relaxed,
    "quickShapeAngleSnapEnabled" to snap,
    "quickShapePerPointPressureEnabled" to perPointPressure,
    "quickShapeBoxHandlesEnabled" to boxHandles,
    "quickShapeContourEnabled" to contour,
)

internal val quickShapeKeys = QuickShapeOptions().backupValues().keys

internal fun QuickShapeOptions.restored(values: Map<String, Any>): QuickShapeOptions = copy(
    enabled = values["quickShapeEnabledV2"] as? Boolean ?: enabled,
    delayMs = QuickShapeStrokeCapture.holdDelayMs(values["quickShapeHoldDelayMs"] as? Int ?: delayMs),
    quadrilaterals = values["quickShapeQuadrilateralEnabled"] as? Boolean ?: quadrilaterals,
    curves = values["quickShapeCurveEnabled"] as? Boolean ?: curves,
    arcs = values["quickShapeArcEnabled"] as? Boolean ?: arcs,
    relaxed = values["quickShapeRelaxedEnabled"] as? Boolean ?: relaxed,
    snap = values["quickShapeAngleSnapEnabled"] as? Boolean ?: snap,
    perPointPressure = values["quickShapePerPointPressureEnabled"] as? Boolean ?: perPointPressure,
    boxHandles = values["quickShapeBoxHandlesEnabled"] as? Boolean ?: boxHandles,
    contour = values["quickShapeContourEnabled"] as? Boolean ?: contour,
)

internal fun QuickShapeOptions.encodePreferences(): String = JSONObject(backupValues()).toString()

internal fun restoreQuickShapeOptions(raw: String?): QuickShapeOptions {
    val defaults = QuickShapeOptions()
    if (raw == null || raw.length > 2048) return defaults
    return runCatching {
        val saved = JSONObject(raw)
        defaults.restored(quickShapeKeys.filter(saved::has).associateWith(saved::get))
    }.getOrDefault(defaults)
}
