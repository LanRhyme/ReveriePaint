// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.json.JSONObject

fun StrokeFilterOptions.writeTo(json: JSONObject) {
    json.put("stroke_mass", mass)
    json.put("stroke_drag", drag)
    json.put("stroke_samples", samples)
    json.put("stroke_delay", delay)
    json.put("stroke_finish_curve", finishCurve)
    json.put("stroke_stabilize_sensors", stabilizeSensors)
    json.put("stroke_weighted_speed", weightedSpeed)
}

fun StrokeFilterOptions.Companion.readFrom(json: JSONObject): StrokeFilterOptions {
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

fun BrushSmoothing.toProfileJson(): JSONObject = JSONObject().apply {
    put("mode", mode)
    put("strength", strength)
    put("min_distance", minDistance)
    put("max_distance", maxDistance)
    put("linked", linked)
    put("pressure", pressure)
    put("scalable", scalable)
    put("tail", tail)
    options.writeTo(this)
}

fun BrushSmoothing.Companion.fromProfileJson(o: JSONObject): BrushSmoothing? {
    val mode = o.optInt("mode", -1)
    if (mode !in OFF..PIXEL) return null
    fun number(key: String, default: Double) = o.optDouble(key, default).takeIf { it.isFinite() } ?: default
    val min = number("min_distance", 30.0).coerceIn(MIN_DISTANCE, MAX_DISTANCE)
    val linked = o.optBoolean("linked", true)
    return BrushSmoothing(
        mode, number("strength", 0.0).coerceIn(0.0, 1.0), StrokeFilterOptions.readFrom(o),
        min, if (linked) min else number("max_distance", min).coerceIn(MIN_DISTANCE, MAX_DISTANCE),
        linked, o.optBoolean("pressure", true), o.optBoolean("scalable", true),
        number("tail", 0.5).coerceIn(0.0, 1.0),
    )
}
