package com.example.cad.model

import kotlin.math.max
import kotlin.math.min

data class Vec2(val x: Double, val y: Double) {
    operator fun plus(other: Vec2) = Vec2(x + other.x, y + other.y)
    operator fun minus(other: Vec2) = Vec2(x - other.x, y - other.y)
    operator fun times(scalar: Double) = Vec2(x * scalar, y * scalar)

    fun distanceTo(other: Vec2): Double = kotlin.math.hypot(x - other.x, y - other.y)
    fun midpointTo(other: Vec2): Vec2 = Vec2((x + other.x) * 0.5, (y + other.y) * 0.5)
    fun dot(other: Vec2): Double = x * other.x + y * other.y
}

data class BoundingBox(
    val minX: Double,
    val minY: Double,
    val maxX: Double,
    val maxY: Double
) {
    val width: Double get() = max(0.0, maxX - minX)
    val height: Double get() = max(0.0, maxY - minY)
    val center: Vec2 get() = Vec2((minX + maxX) * 0.5, (minY + maxY) * 0.5)
    val isValid: Boolean get() = minX <= maxX && minY <= maxY

    fun intersects(other: BoundingBox): Boolean {
        return maxX >= other.minX && minX <= other.maxX &&
            maxY >= other.minY && minY <= other.maxY
    }

    fun expand(padding: Double): BoundingBox = BoundingBox(
        minX - padding, minY - padding, maxX + padding, maxY + padding
    )

    fun merge(other: BoundingBox): BoundingBox {
        if (!isValid) return other
        if (!other.isValid) return this
        return BoundingBox(
            min(minX, other.minX),
            min(minY, other.minY),
            max(maxX, other.maxX),
            max(maxY, other.maxY)
        )
    }

    companion object {
        val EMPTY = BoundingBox(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)

        fun fromPoints(points: List<Vec2>): BoundingBox {
            if (points.isEmpty()) return EMPTY
            var minX = Double.POSITIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY
            var maxY = Double.NEGATIVE_INFINITY
            for (p in points) {
                if (p.x < minX) minX = p.x
                if (p.y < minY) minY = p.y
                if (p.x > maxX) maxX = p.x
                if (p.y > maxY) maxY = p.y
            }
            return BoundingBox(minX, minY, maxX, maxY)
        }
    }
}

enum class CadUnit(val label: String, val symbol: String, val toMeters: Double) {
    MILLIMETERS("毫米 (mm)", "mm", 0.001),
    CENTIMETERS("厘米 (cm)", "cm", 0.01),
    METERS("米 (m)", "m", 1.0),
    INCHES("英寸 (in)", "in", 0.0254),
    UNITLESS("图纸单位", "u", 0.001);

    companion object {
        fun fromDxfInsUnits(code: Int): CadUnit = when (code) {
            1 -> INCHES
            4 -> MILLIMETERS
            5 -> CENTIMETERS
            6 -> METERS
            else -> MILLIMETERS
        }
    }
}

data class CadLineType(
    val name: String,
    val description: String = "",
    val pattern: List<Double> = emptyList() // positive = dash, negative = gap
) {
    val isDashed: Boolean get() = pattern.size >= 2
}

data class CadLayer(
    val name: String,
    val colorIndex: Int = 7,
    val trueColor: Int? = null,
    val lineTypeName: String = "CONTINUOUS",
    val isOn: Boolean = true,
    val isFrozen: Boolean = false,
    val isLocked: Boolean = false,
    val entityCount: Int = 0
) {
    val isDefaultVisible: Boolean get() = isOn && !isFrozen
}

/**
 * Named model-space viewport from DXF TABLES -> VPORT.
 */
data class CadNamedViewport(
    val name: String,
    val center: Vec2,
    val viewHeight: Double,
    val aspectRatio: Double,
    val lowerLeftNorm: Vec2 = Vec2(0.0, 0.0),
    val upperRightNorm: Vec2 = Vec2(1.0, 1.0),
    val twistAngleDeg: Double = 0.0
) {
    val worldBounds: BoundingBox
        get() {
            val h = max(1.0, viewHeight)
            val w = h * max(0.2, aspectRatio)
            return BoundingBox(
                center.x - w * 0.5,
                center.y - h * 0.5,
                center.x + w * 0.5,
                center.y + h * 0.5
            )
        }
}

/**
 * Paper-space VIEWPORT entity inside a Layout tab, projecting Model Space geometry.
 */
data class CadPaperViewport(
    val viewportId: Int,
    val layoutName: String,
    val paperCenter: Vec2,
    val paperWidth: Double,
    val paperHeight: Double,
    val modelCenter: Vec2,
    val modelViewHeight: Double,
    val twistAngleDeg: Double = 0.0,
    val isOn: Boolean = true,
    val frozenLayers: Set<String> = emptySet(),
    val colorIndex: Int = 4
) {
    val paperBounds: BoundingBox
        get() = BoundingBox(
            paperCenter.x - paperWidth * 0.5,
            paperCenter.y - paperHeight * 0.5,
            paperCenter.x + paperWidth * 0.5,
            paperCenter.y + paperHeight * 0.5
        )

    val scaleRatioLabel: String
        get() {
            if (paperHeight <= 0.0 || modelViewHeight <= 0.0) return "1:1"
            val ratio = modelViewHeight / paperHeight
            return if (ratio >= 1.0) {
                "1:${if (ratio >= 10) ratio.toInt() else String.format("%.1f", ratio)}"
            } else {
                val inv = 1.0 / ratio
                "${if (inv >= 10) inv.toInt() else String.format("%.1f", inv)}:1"
            }
        }
}

data class CadLayout(
    val name: String,
    val isModelSpace: Boolean,
    val tabOrder: Int = 0,
    val extents: BoundingBox = BoundingBox.EMPTY
)

sealed class CadEntity {
    abstract val id: Int
    abstract val layerName: String
    abstract val spaceName: String
    abstract val colorIndex: Int // 256 = BYLAYER, 0 = BYBLOCK
    abstract val trueColor: Int?
    abstract val lineTypeName: String
    abstract val lineTypeScale: Double
    abstract val bounds: BoundingBox

    data class Line(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val start: Vec2,
        val end: Vec2
    ) : CadEntity() {
        override val bounds: BoundingBox = BoundingBox(
            min(start.x, end.x), min(start.y, end.y),
            max(start.x, end.x), max(start.y, end.y)
        )
    }

    data class Polyline(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val vertices: List<Vec2>, // tessellated vertices for smooth rendering
        val snapVertices: List<Vec2>, // original DXF vertices for endpoint/midpoint snapping
        val isClosed: Boolean
    ) : CadEntity() {
        override val bounds: BoundingBox = BoundingBox.fromPoints(vertices)
    }

    data class Circle(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val center: Vec2,
        val radius: Double
    ) : CadEntity() {
        override val bounds: BoundingBox = BoundingBox(
            center.x - radius, center.y - radius,
            center.x + radius, center.y + radius
        )
    }

    data class Arc(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val center: Vec2,
        val radius: Double,
        val startAngleDeg: Double,
        val endAngleDeg: Double
    ) : CadEntity() {
        val startPoint: Vec2
            get() {
                val rad = Math.toRadians(startAngleDeg)
                return Vec2(center.x + radius * kotlin.math.cos(rad), center.y + radius * kotlin.math.sin(rad))
            }

        val endPoint: Vec2
            get() {
                val rad = Math.toRadians(endAngleDeg)
                return Vec2(center.x + radius * kotlin.math.cos(rad), center.y + radius * kotlin.math.sin(rad))
            }

        val midPoint: Vec2
            get() {
                val sweep = sweepAngleDeg()
                val midRad = Math.toRadians(startAngleDeg + sweep * 0.5)
                return Vec2(center.x + radius * kotlin.math.cos(midRad), center.y + radius * kotlin.math.sin(midRad))
            }

        fun sweepAngleDeg(): Double {
            var sweep = (endAngleDeg - startAngleDeg) % 360.0
            if (sweep <= 0.0) sweep += 360.0
            return sweep
        }

        override val bounds: BoundingBox = BoundingBox(
            center.x - radius, center.y - radius,
            center.x + radius, center.y + radius
        )
    }

    data class Ellipse(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val sampledPoints: List<Vec2>,
        val center: Vec2,
        val isClosed: Boolean
    ) : CadEntity() {
        override val bounds: BoundingBox = BoundingBox.fromPoints(sampledPoints)
    }

    data class Spline(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val sampledPoints: List<Vec2>,
        val controlPoints: List<Vec2>,
        val isClosed: Boolean
    ) : CadEntity() {
        override val bounds: BoundingBox = BoundingBox.fromPoints(sampledPoints)
    }

    data class Text(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val position: Vec2,
        val text: String,
        val height: Double,
        val rotationDeg: Double,
        val isCentered: Boolean = false
    ) : CadEntity() {
        override val bounds: BoundingBox
            get() {
                val w = max(height, text.length * height * 0.65)
                val h = max(1.0, height * 1.4)
                return BoundingBox(position.x - w * 0.2, position.y - h * 0.5, position.x + w, position.y + h)
            }
    }

    data class Hatch(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val loops: List<List<Vec2>>,
        val patternName: String,
        val isSolid: Boolean
    ) : CadEntity() {
        override val bounds: BoundingBox = BoundingBox.fromPoints(loops.flatten())
    }

    data class Solid(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val points: List<Vec2>
    ) : CadEntity() {
        override val bounds: BoundingBox = BoundingBox.fromPoints(points)
    }

    data class Point(
        override val id: Int,
        override val layerName: String,
        override val spaceName: String,
        override val colorIndex: Int,
        override val trueColor: Int?,
        override val lineTypeName: String,
        override val lineTypeScale: Double,
        val position: Vec2
    ) : CadEntity() {
        override val bounds: BoundingBox = BoundingBox(position.x, position.y, position.x, position.y)
    }
}

data class CadBlock(
    val name: String,
    val basePoint: Vec2,
    val rawEntities: List<RawBlockEntity>
)

data class RawBlockEntity(
    val type: String,
    val layerName: String,
    val colorIndex: Int,
    val trueColor: Int?,
    val lineTypeName: String,
    val lineTypeScale: Double,
    val values: List<Pair<Int, String>>
)

data class CadDocument(
    val id: String,
    val fileName: String,
    val formatVersion: String,
    val defaultUnit: CadUnit,
    val layers: Map<String, CadLayer>,
    val lineTypes: Map<String, CadLineType>,
    val layouts: List<CadLayout>,
    val namedViewports: List<CadNamedViewport>,
    val paperViewports: List<CadPaperViewport>,
    val entitiesBySpace: Map<String, List<CadEntity>>,
    val modelExtents: BoundingBox,
    val totalEntityCount: Int
) {
    companion object {
        const val MODEL_SPACE = "模型空间"
    }
}
