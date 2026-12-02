package com.example.cad.geometry

import com.example.cad.model.BoundingBox
import com.example.cad.model.CadEntity
import com.example.cad.model.Vec2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class SnapType(val label: String, val priority: Int) {
    ENDPOINT("端点", 1),
    INTERSECTION("交点", 2),
    CENTER("圆心", 3),
    MIDPOINT("中点", 4),
    PERPENDICULAR("垂足", 5),
    NEAREST("线段点", 6),
    NONE("自由点", 99)
}

data class SnapConfig(
    val endpoint: Boolean = true,
    val midpoint: Boolean = true,
    val intersection: Boolean = true,
    val center: Boolean = true,
    val perpendicular: Boolean = true,
    val nearest: Boolean = true
) {
    val anyEnabled: Boolean
        get() = endpoint || midpoint || intersection || center || perpendicular || nearest
}

data class SnapResult(
    val point: Vec2,
    val type: SnapType,
    val sourceEntity: CadEntity? = null,
    val distanceWorld: Double = 0.0
)

private data class Segment2D(val a: Vec2, val b: Vec2, val entity: CadEntity)

object SnapEngine {

    /**
     * Finds the best snap point within [snapRadiusWorld] of [cursorWorld].
     * Uses priority tiers so exact Endpoints/Intersections/Centers magnetically win
     * over sliding Nearest-on-segment points when both lie inside the capture aperture.
     */
    fun findBestSnap(
        cursorWorld: Vec2,
        snapRadiusWorld: Double,
        grid: SpatialGrid,
        visibleLayers: Set<String>,
        config: SnapConfig,
        anchorPoint: Vec2? = null
    ): SnapResult {
        if (!config.anyEnabled || snapRadiusWorld <= 0.0) {
            return SnapResult(cursorWorld, SnapType.NONE)
        }

        val queryBox = BoundingBox(
            cursorWorld.x - snapRadiusWorld,
            cursorWorld.y - snapRadiusWorld,
            cursorWorld.x + snapRadiusWorld,
            cursorWorld.y + snapRadiusWorld
        )
        val nearby = grid.query(queryBox).filter { visibleLayers.contains(it.layerName) }
        if (nearby.isEmpty()) {
            return SnapResult(cursorWorld, SnapType.NONE)
        }

        val candidates = ArrayList<SnapResult>(24)
        val segments = ArrayList<Segment2D>(32)

        for (entity in nearby) {
            when (entity) {
                is CadEntity.Line -> {
                    segments.add(Segment2D(entity.start, entity.end, entity))
                    if (config.endpoint) {
                        addIfWithin(candidates, entity.start, SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                        addIfWithin(candidates, entity.end, SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (config.midpoint) {
                        addIfWithin(candidates, entity.start.midpointTo(entity.end), SnapType.MIDPOINT, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (config.perpendicular && anchorPoint != null) {
                        projectPerpendicularOnSegment(anchorPoint, entity.start, entity.end)?.let { perp ->
                            addIfWithin(candidates, perp, SnapType.PERPENDICULAR, entity, cursorWorld, snapRadiusWorld)
                        }
                    }
                    if (config.nearest) {
                        val nearest = closestPointOnSegment(cursorWorld, entity.start, entity.end)
                        addIfWithin(candidates, nearest, SnapType.NEAREST, entity, cursorWorld, snapRadiusWorld)
                    }
                }
                is CadEntity.Polyline -> {
                    val pts = entity.snapVertices
                    val segCount = if (entity.isClosed) pts.size else pts.size - 1
                    for (i in 0 until segCount) {
                        val a = pts[i]
                        val b = pts[(i + 1) % pts.size]
                        segments.add(Segment2D(a, b, entity))
                        if (config.endpoint) {
                            addIfWithin(candidates, a, SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                            addIfWithin(candidates, b, SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                        }
                        if (config.midpoint) {
                            addIfWithin(candidates, a.midpointTo(b), SnapType.MIDPOINT, entity, cursorWorld, snapRadiusWorld)
                        }
                        if (config.perpendicular && anchorPoint != null) {
                            projectPerpendicularOnSegment(anchorPoint, a, b)?.let { perp ->
                                addIfWithin(candidates, perp, SnapType.PERPENDICULAR, entity, cursorWorld, snapRadiusWorld)
                            }
                        }
                    }
                    // Also check tessellated curve segments for Nearest point (handles bulges/arcs!)
                    if (config.nearest) {
                        val v = entity.vertices
                        val vCount = if (entity.isClosed) v.size else v.size - 1
                        for (i in 0 until vCount) {
                            val nearest = closestPointOnSegment(cursorWorld, v[i], v[(i + 1) % v.size])
                            addIfWithin(candidates, nearest, SnapType.NEAREST, entity, cursorWorld, snapRadiusWorld)
                        }
                    }
                }
                is CadEntity.Circle -> {
                    if (config.center) {
                        addIfWithin(candidates, entity.center, SnapType.CENTER, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (config.nearest) {
                        val dir = cursorWorld - entity.center
                        val dist = hypot(dir.x, dir.y)
                        if (dist > 1e-6) {
                            val onCircle = Vec2(
                                entity.center.x + dir.x / dist * entity.radius,
                                entity.center.y + dir.y / dist * entity.radius
                            )
                            addIfWithin(candidates, onCircle, SnapType.NEAREST, entity, cursorWorld, snapRadiusWorld)
                        }
                    }
                }
                is CadEntity.Arc -> {
                    if (config.center) {
                        addIfWithin(candidates, entity.center, SnapType.CENTER, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (config.endpoint) {
                        addIfWithin(candidates, entity.startPoint, SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                        addIfWithin(candidates, entity.endPoint, SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (config.midpoint) {
                        addIfWithin(candidates, entity.midPoint, SnapType.MIDPOINT, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (config.nearest) {
                        closestPointOnArc(cursorWorld, entity)?.let { onArc ->
                            addIfWithin(candidates, onArc, SnapType.NEAREST, entity, cursorWorld, snapRadiusWorld)
                        }
                    }
                }
                is CadEntity.Ellipse -> {
                    if (config.center) {
                        addIfWithin(candidates, entity.center, SnapType.CENTER, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (!entity.isClosed && config.endpoint && entity.sampledPoints.size >= 2) {
                        addIfWithin(candidates, entity.sampledPoints.first(), SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                        addIfWithin(candidates, entity.sampledPoints.last(), SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (config.nearest) {
                        val pts = entity.sampledPoints
                        val count = if (entity.isClosed) pts.size else pts.size - 1
                        for (i in 0 until count) {
                            val p = closestPointOnSegment(cursorWorld, pts[i], pts[(i + 1) % pts.size])
                            addIfWithin(candidates, p, SnapType.NEAREST, entity, cursorWorld, snapRadiusWorld)
                        }
                    }
                }
                is CadEntity.Spline -> {
                    if (!entity.isClosed && config.endpoint && entity.sampledPoints.size >= 2) {
                        addIfWithin(candidates, entity.sampledPoints.first(), SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                        addIfWithin(candidates, entity.sampledPoints.last(), SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                    }
                    if (config.nearest) {
                        val pts = entity.sampledPoints
                        val count = if (entity.isClosed) pts.size else pts.size - 1
                        for (i in 0 until count) {
                            val p = closestPointOnSegment(cursorWorld, pts[i], pts[(i + 1) % pts.size])
                            addIfWithin(candidates, p, SnapType.NEAREST, entity, cursorWorld, snapRadiusWorld)
                        }
                    }
                }
                is CadEntity.Solid -> {
                    for (i in entity.points.indices) {
                        val a = entity.points[i]
                        val b = entity.points[(i + 1) % entity.points.size]
                        segments.add(Segment2D(a, b, entity))
                        if (config.endpoint) {
                            addIfWithin(candidates, a, SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                        }
                        if (config.nearest) {
                            addIfWithin(candidates, closestPointOnSegment(cursorWorld, a, b), SnapType.NEAREST, entity, cursorWorld, snapRadiusWorld)
                        }
                    }
                }
                is CadEntity.Point -> {
                    if (config.endpoint) {
                        addIfWithin(candidates, entity.position, SnapType.ENDPOINT, entity, cursorWorld, snapRadiusWorld)
                    }
                }
                is CadEntity.Text, is CadEntity.Hatch -> Unit
            }
        }

        // Segment-Segment & Segment-Circle Intersections
        if (config.intersection && segments.size >= 2) {
            val maxSegs = min(segments.size, 40)
            for (i in 0 until maxSegs) {
                val s1 = segments[i]
                for (j in i + 1 until maxSegs) {
                    val s2 = segments[j]
                    if (s1.entity.id == s2.entity.id && s1.a == s2.b) continue
                    segmentIntersection(s1.a, s1.b, s2.a, s2.b)?.let { inter ->
                        addIfWithin(candidates, inter, SnapType.INTERSECTION, s1.entity, cursorWorld, snapRadiusWorld)
                    }
                }
            }
        }

        if (candidates.isEmpty()) {
            return SnapResult(cursorWorld, SnapType.NONE)
        }

        // Choose highest priority snap (lowest priority int), tie-breaking by shortest distance
        return candidates.minWith(
            compareBy<SnapResult> { it.type.priority }.thenBy { it.distanceWorld }
        )
    }

    /**
     * Hit-tests the nearest entity under [worldPoint] within [toleranceWorld].
     */
    fun hitTestEntity(
        worldPoint: Vec2,
        toleranceWorld: Double,
        grid: SpatialGrid,
        visibleLayers: Set<String>
    ): CadEntity? {
        val box = BoundingBox(
            worldPoint.x - toleranceWorld,
            worldPoint.y - toleranceWorld,
            worldPoint.x + toleranceWorld,
            worldPoint.y + toleranceWorld
        )
        val nearby = grid.query(box).filter { visibleLayers.contains(it.layerName) }
        var bestEntity: CadEntity? = null
        var bestDist = toleranceWorld
        for (entity in nearby) {
            val d = distanceToEntity(worldPoint, entity)
            if (d <= bestDist) {
                bestDist = d
                bestEntity = entity
            }
        }
        return bestEntity
    }

    fun distanceToEntity(p: Vec2, entity: CadEntity): Double {
        return when (entity) {
            is CadEntity.Line -> p.distanceTo(closestPointOnSegment(p, entity.start, entity.end))
            is CadEntity.Polyline -> {
                val v = entity.vertices
                if (v.size < 2) return Double.POSITIVE_INFINITY
                val count = if (entity.isClosed) v.size else v.size - 1
                var best = Double.POSITIVE_INFINITY
                for (i in 0 until count) {
                    val d = p.distanceTo(closestPointOnSegment(p, v[i], v[(i + 1) % v.size]))
                    if (d < best) best = d
                }
                best
            }
            is CadEntity.Circle -> abs(p.distanceTo(entity.center) - entity.radius)
            is CadEntity.Arc -> {
                val onArc = closestPointOnArc(p, entity)
                if (onArc != null) p.distanceTo(onArc)
                else min(p.distanceTo(entity.startPoint), p.distanceTo(entity.endPoint))
            }
            is CadEntity.Ellipse -> {
                val v = entity.sampledPoints
                val count = if (entity.isClosed) v.size else v.size - 1
                var best = Double.POSITIVE_INFINITY
                for (i in 0 until count) {
                    val d = p.distanceTo(closestPointOnSegment(p, v[i], v[(i + 1) % v.size]))
                    if (d < best) best = d
                }
                best
            }
            is CadEntity.Spline -> {
                val v = entity.sampledPoints
                val count = if (entity.isClosed) v.size else v.size - 1
                var best = Double.POSITIVE_INFINITY
                for (i in 0 until count) {
                    val d = p.distanceTo(closestPointOnSegment(p, v[i], v[(i + 1) % v.size]))
                    if (d < best) best = d
                }
                best
            }
            is CadEntity.Text -> {
                if (entity.bounds.containsPoint(p)) 0.0 else p.distanceTo(entity.position)
            }
            is CadEntity.Solid -> {
                var best = Double.POSITIVE_INFINITY
                for (i in entity.points.indices) {
                    val d = p.distanceTo(closestPointOnSegment(p, entity.points[i], entity.points[(i + 1) % entity.points.size]))
                    if (d < best) best = d
                }
                best
            }
            is CadEntity.Hatch -> {
                var best = Double.POSITIVE_INFINITY
                for (loop in entity.loops) {
                    for (i in loop.indices) {
                        val d = p.distanceTo(closestPointOnSegment(p, loop[i], loop[(i + 1) % loop.size]))
                        if (d < best) best = d
                    }
                }
                best
            }
            is CadEntity.Point -> p.distanceTo(entity.position)
        }
    }

    private fun BoundingBox.containsPoint(p: Vec2): Boolean {
        return p.x in minX..maxX && p.y in minY..maxY
    }

    private fun addIfWithin(
        out: MutableList<SnapResult>,
        candidate: Vec2,
        type: SnapType,
        entity: CadEntity,
        cursor: Vec2,
        radius: Double
    ) {
        val dist = candidate.distanceTo(cursor)
        if (dist <= radius) {
            out.add(SnapResult(candidate, type, entity, dist))
        }
    }

    fun closestPointOnSegment(p: Vec2, a: Vec2, b: Vec2): Vec2 {
        val abx = b.x - a.x
        val aby = b.y - a.y
        val lenSq = abx * abx + aby * aby
        if (lenSq < 1e-12) return a
        val t = (((p.x - a.x) * abx + (p.y - a.y) * aby) / lenSq).coerceIn(0.0, 1.0)
        return Vec2(a.x + t * abx, a.y + t * aby)
    }

    private fun projectPerpendicularOnSegment(anchor: Vec2, a: Vec2, b: Vec2): Vec2? {
        val abx = b.x - a.x
        val aby = b.y - a.y
        val lenSq = abx * abx + aby * aby
        if (lenSq < 1e-12) return null
        val t = ((anchor.x - a.x) * abx + (anchor.y - a.y) * aby) / lenSq
        if (t < 0.0 || t > 1.0) return null
        return Vec2(a.x + t * abx, a.y + t * aby)
    }

    private fun closestPointOnArc(p: Vec2, arc: CadEntity.Arc): Vec2? {
        val dx = p.x - arc.center.x
        val dy = p.y - arc.center.y
        val d = hypot(dx, dy)
        if (d < 1e-9) return arc.startPoint
        var angleDeg = Math.toDegrees(atan2(dy, dx))
        if (angleDeg < 0) angleDeg += 360.0
        val startNorm = ((arc.startAngleDeg % 360.0) + 360.0) % 360.0
        val sweep = arc.sweepAngleDeg()
        var rel = (angleDeg - startNorm) % 360.0
        if (rel < 0) rel += 360.0
        return if (rel <= sweep) {
            val rad = Math.toRadians(angleDeg)
            Vec2(arc.center.x + arc.radius * cos(rad), arc.center.y + arc.radius * sin(rad))
        } else {
            val sPt = arc.startPoint
            val ePt = arc.endPoint
            if (p.distanceTo(sPt) <= p.distanceTo(ePt)) sPt else ePt
        }
    }

    fun segmentIntersection(p1: Vec2, p2: Vec2, p3: Vec2, p4: Vec2): Vec2? {
        val x1 = p1.x; val y1 = p1.y
        val x2 = p2.x; val y2 = p2.y
        val x3 = p3.x; val y3 = p3.y
        val x4 = p4.x; val y4 = p4.y
        val denom = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4)
        if (abs(denom) < 1e-9) return null
        val t = ((x1 - x3) * (y3 - y4) - (y1 - y3) * (x3 - x4)) / denom
        val u = -((x1 - x2) * (y1 - y3) - (y1 - y2) * (x1 - x3)) / denom
        if (t in -1e-4..1.0001 && u in -1e-4..1.0001) {
            return Vec2(x1 + t * (x2 - x1), y1 + t * (y2 - y1))
        }
        return null
    }
}
