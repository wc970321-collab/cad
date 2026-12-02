package com.example.cad.geometry

import com.example.cad.model.CadUnit
import com.example.cad.model.Vec2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2

object MeasureMath {

    fun distance(a: Vec2, b: Vec2): Double = a.distanceTo(b)

    fun polylineLength(points: List<Vec2>, closed: Boolean = false): Double {
        if (points.size < 2) return 0.0
        var sum = 0.0
        for (i in 0 until points.size - 1) {
            sum += points[i].distanceTo(points[i + 1])
        }
        if (closed && points.size >= 3) {
            sum += points.last().distanceTo(points.first())
        }
        return sum
    }

    /**
     * Computes polygon area using the Shoelace formula.
     */
    fun polygonArea(points: List<Vec2>): Double {
        if (points.size < 3) return 0.0
        var sum = 0.0
        for (i in points.indices) {
            val j = (i + 1) % points.size
            sum += points[i].x * points[j].y - points[j].x * points[i].y
        }
        return abs(sum) * 0.5
    }

    /**
     * Interior angle at vertex [vertex] between rays [vertex->p1] and [vertex->p2] in degrees [0, 180].
     */
    fun angleDegrees(p1: Vec2, vertex: Vec2, p2: Vec2): Double {
        val v1x = p1.x - vertex.x
        val v1y = p1.y - vertex.y
        val v2x = p2.x - vertex.x
        val v2y = p2.y - vertex.y
        val m1 = kotlin.math.hypot(v1x, v1y)
        val m2 = kotlin.math.hypot(v2x, v2y)
        if (m1 < 1e-9 || m2 < 1e-9) return 0.0
        val cosTheta = ((v1x * v2x + v1y * v2y) / (m1 * m2)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cosTheta))
    }

    /**
     * Azimuth/bearing angle of segment a->b in [0, 360) degrees.
     */
    fun segmentAngleDeg(a: Vec2, b: Vec2): Double {
        var deg = Math.toDegrees(atan2(b.y - a.y, b.x - a.x))
        if (deg < 0) deg += 360.0
        return deg
    }

    fun circleArea(radius: Double): Double = PI * radius * radius

    fun circleCircumference(radius: Double): Double = 2.0 * PI * radius

    fun formatLength(worldLen: Double, unit: CadUnit, scaleFactor: Double = 1.0): String {
        val scaled = worldLen * scaleFactor
        return when (unit) {
            CadUnit.MILLIMETERS -> {
                if (scaled >= 10000.0) {
                    "${formatNumber(scaled)} mm (${formatNumber(scaled / 1000.0)} m)"
                } else {
                    "${formatNumber(scaled)} mm"
                }
            }
            CadUnit.CENTIMETERS -> "${formatNumber(scaled)} cm"
            CadUnit.METERS -> "${formatNumber(scaled)} m"
            CadUnit.INCHES -> "${formatNumber(scaled)} in"
            CadUnit.UNITLESS -> formatNumber(scaled)
        }
    }

    fun formatCompactLength(worldLen: Double, unit: CadUnit, scaleFactor: Double = 1.0): String {
        val scaled = worldLen * scaleFactor
        return "${formatNumber(scaled)} ${unit.symbol}"
    }

    fun formatArea(worldArea: Double, unit: CadUnit, scaleFactor: Double = 1.0): String {
        val scaledArea = worldArea * scaleFactor * scaleFactor
        return when (unit) {
            CadUnit.MILLIMETERS -> {
                val sqMeters = scaledArea / 1_000_000.0
                if (sqMeters >= 0.01) {
                    "${formatNumber(sqMeters)} m²"
                } else {
                    "${formatNumber(scaledArea)} mm²"
                }
            }
            CadUnit.CENTIMETERS -> {
                val sqMeters = scaledArea / 10_000.0
                if (sqMeters >= 0.1) "${formatNumber(sqMeters)} m²" else "${formatNumber(scaledArea)} cm²"
            }
            CadUnit.METERS -> "${formatNumber(scaledArea)} m²"
            CadUnit.INCHES -> "${formatNumber(scaledArea)} in²"
            CadUnit.UNITLESS -> "${formatNumber(scaledArea)} u²"
        }
    }

    fun formatNumber(value: Double): String {
        val absVal = abs(value)
        return when {
            absVal >= 1000.0 -> String.format("%.1f", value).trimTrailingZeros()
            absVal >= 10.0 -> String.format("%.2f", value).trimTrailingZeros()
            else -> String.format("%.3f", value).trimTrailingZeros()
        }
    }

    private fun String.trimTrailingZeros(): String {
        if (!contains('.')) return this
        return trimEnd('0').trimEnd('.')
    }
}
