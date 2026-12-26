// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.json.JSONObject

internal fun StrokeFilterOptions.writeTo(json: JSONObject) {
    json.put("stroke_mass", mass)
    json.put("stroke_drag", drag)
    json.put("stroke_samples", samples)
    json.put("stroke_delay", delay)
    json.put("stroke_finish_curve", finishCurve)
    json.put("stroke_stabilize_sensors", stabilizeSensors)
    json.put("stroke_weighted_speed", weightedSpeed)
}

internal fun StrokeFilterOptions.Companion.readFrom(json: JSONObject): StrokeFilterOptions {
    val defaults = StrokeFilterOptions()
    return StrokeFilterOptions(
        mass = json.optDouble("stroke_mass", defaults.mass),
        drag = json.optDouble("stroke_drag", defaults.drag),
        samples = json.optInt("stroke_samples", defaults.samples),
        delay = json.optDouble("stroke_delay", defaults.delay),
        finishCurve = json.optBoolean("stroke_finish_curve", defaults.finishCurve),
        stabilizeSensors = json.optBoolean("stroke_stabilize_sensors", defaults.stabilizeSensors),
        weightedSpeed = json.optDouble("stroke_weighted_speed", defaults.weightedSpeed),
    ).bounded()
}
