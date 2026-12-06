package dev.markerassembly.glasses

import kotlin.math.abs

// Depth is expressed in marker-board widths, as in BoardTracker.
data class CentreSample(val depth: Double, val dx: Double, val dy: Double) {
    fun valid() = depth.isFinite() && depth > .2 &&
        dx.isFinite() && dy.isFinite() && abs(dx) <= .5 && abs(dy) <= .5
}

class DepthAlignment private constructor(val near: CentreSample, val far: CentreSample) {
    fun weight(depth: Double) = ((1.0 / depth - 1.0 / far.depth) /
        (1.0 / near.depth - 1.0 / far.depth)).coerceIn(0.0, 1.0)

    fun dx(w: Double) = far.dx + w * (near.dx - far.dx)
    fun dy(w: Double) = far.dy + w * (near.dy - far.dy)

    fun encode() = listOf(near.depth, near.dx, near.dy, far.depth, far.dx, far.dy).joinToString(",")

    companion object {
        fun fit(near: CentreSample, far: CentreSample): DepthAlignment? {
            if (!near.valid() || !far.valid() || far.depth < near.depth * 1.2) return null
            return DepthAlignment(near, far)
        }

        fun decode(text: String?): DepthAlignment? {
            val values = text?.split(',')?.map { it.toDoubleOrNull() ?: return null } ?: return null
            if (values.size != 6) return null
            return fit(CentreSample(values[0], values[1], values[2]), CentreSample(values[3], values[4], values[5]))
        }
    }
}
