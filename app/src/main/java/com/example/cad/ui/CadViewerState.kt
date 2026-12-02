package com.example.cad.ui

import com.example.cad.data.RecentDrawingRecord
import com.example.cad.data.SampleDrawingInfo
import com.example.cad.geometry.SnapConfig
import com.example.cad.geometry.SnapResult
import com.example.cad.model.CadDocument
import com.example.cad.model.CadEntity
import com.example.cad.model.CadNamedViewport
import com.example.cad.model.CadPaperViewport
import com.example.cad.model.CadUnit
import com.example.cad.model.Vec2

enum class CadToolMode(val label: String) {
    BROWSE("看图"),
    MEASURE_DISTANCE("测距离"),
    MEASURE_POLYLINE("连续测"),
    MEASURE_AREA("测面积"),
    MEASURE_ANGLE("测角度"),
    INSPECT_POINT("半径/坐标")
}

enum class AreaSubMode(val label: String) {
    PICK_POINTS("点选多边形"),
    PICK_CLOSED_ENTITY("识别封闭图形")
}

data class CameraState(
    val centerX: Double = 0.0,
    val centerY: Double = 0.0,
    val pixelsPerUnit: Double = 1.0
)

sealed class MeasurementMark {
    abstract val id: Int
    abstract val spaceName: String
    abstract val visible: Boolean

    data class Distance(
        override val id: Int,
        override val spaceName: String,
        override val visible: Boolean = true,
        val start: Vec2,
        val end: Vec2,
        val length: Double
    ) : MeasurementMark()

    data class Polyline(
        override val id: Int,
        override val spaceName: String,
        override val visible: Boolean = true,
        val points: List<Vec2>,
        val totalLength: Double
    ) : MeasurementMark()

    data class Area(
        override val id: Int,
        override val spaceName: String,
        override val visible: Boolean = true,
        val points: List<Vec2>,
        val area: Double,
        val perimeter: Double,
        val isCircle: Boolean = false,
        val circleCenter: Vec2? = null,
        val circleRadius: Double? = null
    ) : MeasurementMark()

    data class Angle(
        override val id: Int,
        override val spaceName: String,
        override val visible: Boolean = true,
        val arm1: Vec2,
        val vertex: Vec2,
        val arm2: Vec2,
        val angleDeg: Double
    ) : MeasurementMark()

    data class PointOrRadius(
        override val id: Int,
        override val spaceName: String,
        override val visible: Boolean = true,
        val point: Vec2,
        val circleCenter: Vec2? = null,
        val circleRadius: Double? = null
    ) : MeasurementMark()
}

data class InspectedEntityInfo(
    val entity: CadEntity,
    val layerColorIndex: Int,
    val summaryTitle: String,
    val details: List<Pair<String, String>>
)

data class LoupeState(
    val isActive: Boolean = false,
    val fingerScreenX: Float = 0f,
    val fingerScreenY: Float = 0f,
    val snapResult: SnapResult? = null
)

enum class ActiveSheet {
    NONE,
    LAYERS,
    VIEWPORTS,
    SNAP_AND_MEASURE
}

data class CadViewerUiState(
    val showFileHub: Boolean = true,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val dwgUnsupportedVersion: String? = null,
    val sampleDrawings: List<SampleDrawingInfo> = emptyList(),
    val recentDrawings: List<RecentDrawingRecord> = emptyList(),
    val document: CadDocument? = null,
    val activeSpaceName: String = CadDocument.MODEL_SPACE,
    val activeNamedViewportName: String? = null,
    val visibleLayers: Set<String> = emptySet(),
    val toolMode: CadToolMode = CadToolMode.BROWSE,
    val areaSubMode: AreaSubMode = AreaSubMode.PICK_POINTS,
    val snapConfig: SnapConfig = SnapConfig(),
    val darkCanvas: Boolean = true,
    val displayUnit: CadUnit = CadUnit.MILLIMETERS,
    val scaleFactor: Double = 1.0,
    val activeDraftPoints: List<Vec2> = emptyList(),
    val measurements: List<MeasurementMark> = emptyList(),
    val inspectedEntity: InspectedEntityInfo? = null,
    val loupeState: LoupeState = LoupeState(),
    val activeSheet: ActiveSheet = ActiveSheet.NONE,
    val showCalibrationDialog: Boolean = false,
    val calibrationMeasuredWorldLen: Double? = null,
    val statusToast: String? = null
)
