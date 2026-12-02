package com.example.cad.geometry

import com.example.cad.model.BoundingBox
import com.example.cad.model.CadEntity
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight 2D spatial hash grid for fast entity queries during snapping,
 * hit-testing, and viewport culling.
 */
class SpatialGrid(
    private val entities: List<CadEntity>,
    private val extents: BoundingBox
) {
    private val cellSize: Double
    private val buckets = HashMap<Long, MutableList<CadEntity>>()
    private val largeEntities = mutableListOf<CadEntity>()

    init {
        val span = max(extents.width, extents.height).coerceAtLeast(1.0)
        // Target ~48 cells across largest dimension for balanced lookup
        cellSize = (span / 48.0).coerceAtLeast(1e-3)

        for (entity in entities) {
            val b = entity.bounds
            if (!b.isValid) continue
            val minCx = cellCoord(b.minX)
            val maxCx = cellCoord(b.maxX)
            val minCy = cellCoord(b.minY)
            val maxCy = cellCoord(b.maxY)
            val cellSpan = (maxCx - minCx + 1L) * (maxCy - minCy + 1L)
            if (cellSpan > 120L) {
                largeEntities.add(entity)
            } else {
                for (cx in minCx..maxCx) {
                    for (cy in minCy..maxCy) {
                        val key = pack(cx, cy)
                        buckets.getOrPut(key) { mutableListOf() }.add(entity)
                    }
                }
            }
        }
    }

    fun query(box: BoundingBox): List<CadEntity> {
        if (!box.isValid || entities.isEmpty()) return emptyList()
        val seen = HashSet<Int>()
        val result = ArrayList<CadEntity>(32)

        for (e in largeEntities) {
            if (e.bounds.intersects(box) && seen.add(e.id)) {
                result.add(e)
            }
        }

        val minCx = cellCoord(box.minX)
        val maxCx = cellCoord(box.maxX)
        val minCy = cellCoord(box.minY)
        val maxCy = cellCoord(box.maxY)

        if ((maxCx - minCx + 1L) * (maxCy - minCy + 1L) > 2500L) {
            // Query covers almost entire drawing, linear scan with bounds check is faster
            for (e in entities) {
                if (e.bounds.intersects(box) && seen.add(e.id)) {
                    result.add(e)
                }
            }
            return result
        }

        for (cx in minCx..maxCx) {
            for (cy in minCy..maxCy) {
                val bucket = buckets[pack(cx, cy)] ?: continue
                for (e in bucket) {
                    if (e.bounds.intersects(box) && seen.add(e.id)) {
                        result.add(e)
                    }
                }
            }
        }
        return result
    }

    private fun cellCoord(v: Double): Int = floor(v / cellSize).toInt()

    private fun pack(cx: Int, cy: Int): Long {
        return (cx.toLong() shl 32) or (cy.toLong() and 0xFFFFFFFFL)
    }
}
