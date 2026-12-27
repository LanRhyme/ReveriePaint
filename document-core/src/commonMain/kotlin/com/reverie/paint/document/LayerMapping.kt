// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.Point2D

/** Only editable controls go into the file. Rebuild the table at the engine boundary on edit and open. */
sealed interface LayerMapping {
    val filter: LayerAdjustment
    fun controls(): IntArray
    fun table(): IntArray

    data class Curves(
        val channels: List<List<Point2D>> = List(4) { listOf(Point2D(0f, 0f), Point2D(255f, 255f)) },
    ) : LayerMapping {
        override val filter get() = LayerAdjustment.Curves

        init {
            require(channels.size == 4 && channels.all { points ->
                points.size in 2..MAX_POINTS && points.indices.all { i ->
                    val p = points[i]
                    p.x in 0f..255f && p.y in 0f..255f && (i == 0 || points[i - 1].x < p.x)
                }
            })
        }

        override fun controls(): IntArray {
            val values = IntArray(4 + channels.sumOf { it.size * 2 })
            var offset = 0
            for (points in channels) {
                values[offset++] = points.size
                for (point in points) {
                    values[offset++] = point.x.toBits()
                    values[offset++] = point.y.toBits()
                }
            }
            return values
        }

        override fun table() = curveTable(channels)
    }

    data class Gradient(val stops: List<GradientColorStop>, val reverse: Boolean = false) : LayerMapping {
        override val filter get() = LayerAdjustment.GradientMap

        init {
            require(EditableGradient.validStops(stops))
        }

        override fun controls(): IntArray {
            val values = IntArray(1 + 2 * stops.size)
            // Include the count so a file truncated by one complete stop cannot silently change the ramp.
            values[0] = (stops.size shl 1) or if (reverse) 1 else 0
            for ((i, stop) in stops.withIndex()) {
                values[2 * i + 1] = stop.position.toBits()
                values[2 * i + 2] = stop.colorArgb
            }
            return values
        }

        override fun table() = gradientTable(stops, reverse)
    }

    companion object {
        const val MAX_POINTS = 256
        const val MAX_WORDS = 4 + 8 * MAX_POINTS

        fun defaultFor(filter: LayerAdjustment): LayerMapping? = when (filter) {
            LayerAdjustment.Curves -> Curves()
            LayerAdjustment.GradientMap -> Gradient(
                listOf(
                    GradientColorStop(0f, 0xff2c0b38.toInt()), GradientColorStop(.35f, 0xffb82e55.toInt()),
                    GradientColorStop(.7f, 0xffe88a35.toInt()), GradientColorStop(1f, 0xfffff6a5.toInt()),
                ),
            )
            else -> null
        }

        fun decode(filter: LayerAdjustment, values: IntArray): LayerMapping? {
            if (values.size !in 1..MAX_WORDS) return null
            return try {
                when (filter) {
                    LayerAdjustment.Curves -> {
                        var offset = 0
                        val channels = List(4) {
                            if (offset >= values.size) return null
                            val size = values[offset++]
                            if (size !in 2..MAX_POINTS || size * 2 > values.size - offset) return null
                            List(size) {
                                Point2D(Float.fromBits(values[offset++]), Float.fromBits(values[offset++]))
                            }
                        }
                        if (offset != values.size) return null
                        Curves(channels)
                    }
                    LayerAdjustment.GradientMap -> {
                        if (values[0] ushr 1 != values.size / 2 || values.size % 2 != 1 ||
                            values.size / 2 !in 2..EditableGradient.MAX_STOPS
                        ) return null
                        Gradient(
                            List(values.size / 2) {
                                GradientColorStop(Float.fromBits(values[it * 2 + 1]), values[it * 2 + 2])
                            },
                            values[0] and 1 == 1,
                        )
                    }
                    else -> null
                }
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
