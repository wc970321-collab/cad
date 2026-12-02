package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.cad.data.DrawingRepository
import com.example.cad.geometry.MeasureMath
import com.example.cad.geometry.SnapConfig
import com.example.cad.geometry.SnapEngine
import com.example.cad.geometry.SnapType
import com.example.cad.geometry.SpatialGrid
import com.example.cad.model.BoundingBox
import com.example.cad.model.CadDocument
import com.example.cad.model.CadEntity
import com.example.cad.model.CadUnit
import com.example.cad.model.Vec2
import com.example.cad.parser.DwgUnsupportedException
import com.example.cad.parser.DxfParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CadEngineTest {

    @Test
    fun `parse all bundled sample DXF drawings with layers and viewports`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = DrawingRepository(context)

        val villaDoc = repo.loadSample(repo.sampleDrawings[0])
        assertTrue(villaDoc.layers.containsKey("WALL_墙体"))
        assertTrue(villaDoc.layers.containsKey("AXIS_轴线"))
        assertTrue(villaDoc.layers.containsKey("DOOR_门窗"))
        assertTrue(villaDoc.namedViewports.size >= 3)
        assertTrue(villaDoc.layouts.any { !it.isModelSpace && it.name == "A2建筑平面布局" })
        assertEquals(2, villaDoc.paperViewports.size)
        assertTrue(villaDoc.paperViewports.any { it.frozenLayers.contains("AXIS_轴线") })
        assertTrue(villaDoc.entitiesBySpace[CadDocument.MODEL_SPACE]!!.size > 30)

        val flangeDoc = repo.loadSample(repo.sampleDrawings[1])
        assertTrue(flangeDoc.layers.containsKey("CENTER_中心线"))
        assertTrue(flangeDoc.namedViewports.size >= 3)

        val siteDoc = repo.loadSample(repo.sampleDrawings[2])
        assertEquals(CadUnit.METERS, siteDoc.defaultUnit)
        assertTrue(siteDoc.paperViewports.size == 1)
    }

    @Test(expected = DwgUnsupportedException::class)
    fun `detect DWG binary header cleanly`() {
        val dwgHeader = "AC1032\u0000\u0000\u0000\u0005\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        DxfParser.parse(ByteArrayInputStream(dwgHeader), "test.dwg", "id")
    }

    @Test
    fun `snapping finds endpoint midpoint intersection center and nearest`() {
        val l1 = CadEntity.Line(1, "0", CadDocument.MODEL_SPACE, 7, null, "CONTINUOUS", 1.0, Vec2(0.0, 0.0), Vec2(100.0, 0.0))
        val l2 = CadEntity.Line(2, "0", CadDocument.MODEL_SPACE, 7, null, "CONTINUOUS", 1.0, Vec2(50.0, -50.0), Vec2(50.0, 50.0))
        val c1 = CadEntity.Circle(3, "0", CadDocument.MODEL_SPACE, 7, null, "CONTINUOUS", 1.0, Vec2(200.0, 200.0), 40.0)
        val entities = listOf(l1, l2, c1)
        val grid = SpatialGrid(entities, BoundingBox(-60.0, -60.0, 260.0, 260.0))
        val layers = setOf("0")
        val cfg = SnapConfig()

        // Endpoint
        val ep = SnapEngine.findBestSnap(Vec2(2.0, 1.5), 10.0, grid, layers, cfg)
        assertEquals(SnapType.ENDPOINT, ep.type)
        assertEquals(0.0, ep.point.x, 1e-4)
        assertEquals(0.0, ep.point.y, 1e-4)

        // Intersection at (50, 0)
        val inter = SnapEngine.findBestSnap(Vec2(51.0, 1.0), 10.0, grid, layers, cfg)
        assertEquals(SnapType.INTERSECTION, inter.type)
        assertEquals(50.0, inter.point.x, 1e-4)
        assertEquals(0.0, inter.point.y, 1e-4)

        // Midpoint of l2 upper half or l1 without intersection
        val midCfg = SnapConfig(endpoint = false, intersection = false, midpoint = true, center = false, perpendicular = false, nearest = true)
        val mid = SnapEngine.findBestSnap(Vec2(50.5, 2.0), 10.0, grid, layers, midCfg)
        assertEquals(SnapType.MIDPOINT, mid.type)
        assertEquals(50.0, mid.point.x, 1e-4)

        // Circle center
        val ctr = SnapEngine.findBestSnap(Vec2(201.0, 198.5), 10.0, grid, layers, cfg)
        assertEquals(SnapType.CENTER, ctr.type)
        assertEquals(200.0, ctr.point.x, 1e-4)
        assertEquals(200.0, ctr.point.y, 1e-4)

        // Nearest on line segment
        val near = SnapEngine.findBestSnap(Vec2(25.0, 3.0), 10.0, grid, layers, cfg)
        assertEquals(SnapType.NEAREST, near.type)
        assertEquals(25.0, near.point.x, 1e-4)
        assertEquals(0.0, near.point.y, 1e-4)
    }

    @Test
    fun `measure math computes distance area angle and formatting accurately`() {
        val rect = listOf(Vec2(0.0, 0.0), Vec2(4000.0, 0.0), Vec2(4000.0, 3000.0), Vec2(0.0, 3000.0))
        val areaMm2 = MeasureMath.polygonArea(rect)
        assertEquals(12_000_000.0, areaMm2, 1e-3)
        assertEquals("12 m²", MeasureMath.formatArea(areaMm2, CadUnit.MILLIMETERS, 1.0))

        val perim = MeasureMath.polylineLength(rect, closed = true)
        assertEquals(14_000.0, perim, 1e-3)

        val angle = MeasureMath.angleDegrees(Vec2(10.0, 0.0), Vec2(0.0, 0.0), Vec2(0.0, 10.0))
        assertEquals(90.0, angle, 1e-4)
    }
}
