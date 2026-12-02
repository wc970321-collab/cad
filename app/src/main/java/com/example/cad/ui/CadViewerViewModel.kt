package com.example.cad.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.cad.data.DrawingRepository
import com.example.cad.data.RecentDrawingRecord
import com.example.cad.data.SampleDrawingInfo
import com.example.cad.geometry.MeasureMath
import com.example.cad.geometry.SnapConfig
import com.example.cad.geometry.SnapEngine
import com.example.cad.geometry.SnapResult
import com.example.cad.geometry.SnapType
import com.example.cad.geometry.SpatialGrid
import com.example.cad.model.BoundingBox
import com.example.cad.model.CadDocument
import com.example.cad.model.CadEntity
import com.example.cad.model.CadNamedViewport
import com.example.cad.model.CadPaperViewport
import com.example.cad.model.CadUnit
import com.example.cad.model.Vec2
import com.example.cad.parser.DwgUnsupportedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

class CadViewerViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = DrawingRepository(application.applicationContext)

    private val _uiState = MutableStateFlow(
        CadViewerUiState(
            sampleDrawings = repository.sampleDrawings,
            recentDrawings = repository.getRecentDrawings()
        )
    )
    val uiState: StateFlow<CadViewerUiState> = _uiState.asStateFlow()

    private val _cameraState = MutableStateFlow(CameraState())
    val cameraState: StateFlow<CameraState> = _cameraState.asStateFlow()

    private var spatialGrids: Map<String, SpatialGrid> = emptyMap()
    private var canvasWidthPx: Float = 1080f
    private var canvasHeightPx: Float = 1920f
    private var nextMeasureId = 1

    fun updateCanvasSize(width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        val wasUninitialized = canvasWidthPx == 1080f && canvasHeightPx == 1920f
        canvasWidthPx = width
        canvasHeightPx = height
        if (wasUninitialized && _uiState.value.document != null) {
            zoomExtents()
        }
    }

    fun openFileHub() {
        _uiState.update {
            it.copy(
                showFileHub = true,
                recentDrawings = repository.getRecentDrawings(),
                activeSheet = ActiveSheet.NONE
            )
        }
    }

    fun closeFileHub() {
        if (_uiState.value.document != null) {
            _uiState.update { it.copy(showFileHub = false) }
        }
    }

    fun openSample(sample: SampleDrawingInfo) {
        loadDocumentAsync { repository.loadSample(sample) }
    }

    fun openUri(uri: Uri) {
        loadDocumentAsync { repository.loadFromUri(uri) }
    }

    fun openRecent(record: RecentDrawingRecord) {
        loadDocumentAsync { repository.loadRecent(record) }
    }

    fun removeRecent(id: String) {
        repository.removeRecentRecord(id)
        _uiState.update { it.copy(recentDrawings = repository.getRecentDrawings()) }
    }

    private fun loadDocumentAsync(loader: () -> CadDocument) {
        _uiState.update {
            it.copy(
                isLoading = true,
                errorMessage = null,
                dwgUnsupportedVersion = null
            )
        }
        viewModelScope.launch {
            try {
                val (doc, grids) = withContext(Dispatchers.Default) {
                    val parsed = loader()
                    val builtGrids = buildSpatialGrids(parsed)
                    parsed to builtGrids
                }
                spatialGrids = grids
                val defaultVisible = doc.layers.values
                    .filter { it.isDefaultVisible }
                    .map { it.name }
                    .toSet()

                _uiState.update {
                    it.copy(
                        showFileHub = false,
                        isLoading = false,
                        document = doc,
                        activeSpaceName = CadDocument.MODEL_SPACE,
                        activeNamedViewportName = doc.namedViewports.firstOrNull()?.name,
                        visibleLayers = defaultVisible,
                        toolMode = CadToolMode.BROWSE,
                        displayUnit = doc.defaultUnit,
                        scaleFactor = 1.0,
                        activeDraftPoints = emptyList(),
                        measurements = emptyList(),
                        inspectedEntity = null,
                        activeSheet = ActiveSheet.NONE,
                        recentDrawings = repository.getRecentDrawings(),
                        statusToast = "已加载 ${doc.fileName} · ${doc.totalEntityCount} 个图元 · ${doc.layers.size} 个图层"
                    )
                }
                zoomExtents()
            } catch (e: DwgUnsupportedException) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        dwgUnsupportedVersion = e.versionLabel
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = t.message ?: "无法解析该图纸文件"
                    )
                }
            }
        }
    }

    private fun buildSpatialGrids(doc: CadDocument): Map<String, SpatialGrid> {
        val map = mutableMapOf<String, SpatialGrid>()
        doc.layouts.forEach { layout ->
            val entities = doc.entitiesBySpace[layout.name].orEmpty()
            map[layout.name] = SpatialGrid(entities, layout.extents)
        }
        return map
    }

    fun dismissDialogs() {
        _uiState.update {
            it.copy(
                errorMessage = null,
                dwgUnsupportedVersion = null,
                showCalibrationDialog = false,
                statusToast = null
            )
        }
    }

    fun clearStatusToast() {
        _uiState.update { it.copy(statusToast = null) }
    }

    fun setCamera(camera: CameraState) {
        _cameraState.value = camera
    }

    fun panAndZoom(panDeltaScreenX: Float, panDeltaScreenY: Float, zoomFactor: Float, pivotScreenX: Float, pivotScreenY: Float) {
        val cur = _cameraState.value
        val newPpu = (cur.pixelsPerUnit * zoomFactor).coerceIn(1e-4, 50000.0)
        // World point under pivot before zoom
        val pivotWorldX = cur.centerX + (pivotScreenX - canvasWidthPx * 0.5f) / cur.pixelsPerUnit
        val pivotWorldY = cur.centerY - (pivotScreenY - canvasHeightPx * 0.5f) / cur.pixelsPerUnit
        // Adjust center so pivotWorld stays at pivotScreen + panDelta
        val targetScreenX = pivotScreenX + panDeltaScreenX
        val targetScreenY = pivotScreenY + panDeltaScreenY
        val newCenterX = pivotWorldX - (targetScreenX - canvasWidthPx * 0.5f) / newPpu
        val newCenterY = pivotWorldY + (targetScreenY - canvasHeightPx * 0.5f) / newPpu

        _cameraState.value = CameraState(newCenterX, newCenterY, newPpu)
    }

    fun zoomExtents() {
        val state = _uiState.value
        val doc = state.document ?: return
        val layout = doc.layouts.firstOrNull { it.name == state.activeSpaceName }
        val bounds = layout?.extents?.takeIf { it.isValid } ?: doc.modelExtents
        focusOnBounds(bounds)
    }

    fun focusOnBounds(bounds: BoundingBox, paddingFraction: Double = 0.86) {
        if (!bounds.isValid) return
        val w = max(1.0, bounds.width)
        val h = max(1.0, bounds.height)
        val scaleX = (canvasWidthPx * paddingFraction) / w
        val scaleY = (canvasHeightPx * paddingFraction) / h
        val ppu = min(scaleX, scaleY).coerceIn(1e-4, 50000.0)
        _cameraState.value = CameraState(
            centerX = bounds.center.x,
            centerY = bounds.center.y,
            pixelsPerUnit = ppu
        )
    }

    fun switchSpace(spaceName: String) {
        val doc = _uiState.value.document ?: return
        if (doc.layouts.none { it.name == spaceName }) return
        _uiState.update {
            it.copy(
                activeSpaceName = spaceName,
                activeNamedViewportName = if (spaceName == CadDocument.MODEL_SPACE) it.activeNamedViewportName else null,
                activeDraftPoints = emptyList(),
                inspectedEntity = null,
                activeSheet = ActiveSheet.NONE
            )
        }
        zoomExtents()
    }

    fun jumpToNamedViewport(vp: CadNamedViewport) {
        _uiState.update {
            it.copy(
                activeSpaceName = CadDocument.MODEL_SPACE,
                activeNamedViewportName = vp.name,
                activeDraftPoints = emptyList(),
                activeSheet = ActiveSheet.NONE,
                statusToast = "已切换至模型视口：${vp.name}"
            )
        }
        focusOnBounds(vp.worldBounds, paddingFraction = 0.94)
    }

    fun jumpToPaperViewport(vp: CadPaperViewport) {
        _uiState.update {
            it.copy(
                activeSpaceName = vp.layoutName,
                activeDraftPoints = emptyList(),
                activeSheet = ActiveSheet.NONE,
                statusToast = "已定位布局视口 #${vp.viewportId} (${vp.scaleRatioLabel})"
            )
        }
        focusOnBounds(vp.paperBounds, paddingFraction = 0.9)
    }

    fun toggleDarkCanvas() {
        _uiState.update { it.copy(darkCanvas = !it.darkCanvas) }
    }

    fun setActiveSheet(sheet: ActiveSheet) {
        _uiState.update {
            it.copy(activeSheet = if (it.activeSheet == sheet) ActiveSheet.NONE else sheet)
        }
    }

    // Layer controls
    fun toggleLayerVisibility(layerName: String) {
        _uiState.update { state ->
            val updated = state.visibleLayers.toMutableSet()
            if (updated.contains(layerName)) updated.remove(layerName) else updated.add(layerName)
            state.copy(visibleLayers = updated)
        }
    }

    fun showAllLayers() {
        val doc = _uiState.value.document ?: return
        _uiState.update { it.copy(visibleLayers = doc.layers.keys.toSet()) }
    }

    fun hideAllLayers() {
        _uiState.update { it.copy(visibleLayers = emptySet()) }
    }

    fun invertLayers() {
        val doc = _uiState.value.document ?: return
        _uiState.update { state ->
            val inverted = doc.layers.keys - state.visibleLayers
            state.copy(visibleLayers = inverted)
        }
    }

    fun isolateLayer(layerName: String) {
        _uiState.update {
            it.copy(
                visibleLayers = setOf(layerName),
                inspectedEntity = null,
                statusToast = "已仅显示图层：$layerName"
            )
        }
    }

    // Tool & Snap controls
    fun setToolMode(mode: CadToolMode) {
        _uiState.update {
            it.copy(
                toolMode = mode,
                activeDraftPoints = emptyList(),
                inspectedEntity = null,
                loupeState = LoupeState()
            )
        }
    }

    fun setAreaSubMode(subMode: AreaSubMode) {
        _uiState.update {
            it.copy(
                areaSubMode = subMode,
                activeDraftPoints = emptyList()
            )
        }
    }

    fun updateSnapConfig(transform: (SnapConfig) -> SnapConfig) {
        _uiState.update { it.copy(snapConfig = transform(it.snapConfig)) }
    }

    fun setDisplayUnit(unit: CadUnit) {
        _uiState.update { it.copy(displayUnit = unit) }
    }

    fun openCalibrationDialog() {
        val lastDist = _uiState.value.measurements
            .filterIsInstance<MeasurementMark.Distance>()
            .lastOrNull()
        _uiState.update {
            it.copy(
                showCalibrationDialog = true,
                calibrationMeasuredWorldLen = lastDist?.length
            )
        }
    }

    fun applyCalibration(knownRealLengthInDisplayUnit: Double) {
        val measured = _uiState.value.calibrationMeasuredWorldLen ?: return
        if (measured <= 1e-9 || knownRealLengthInDisplayUnit <= 0.0) return
        val newScale = knownRealLengthInDisplayUnit / measured
        _uiState.update {
            it.copy(
                scaleFactor = newScale,
                showCalibrationDialog = false,
                statusToast = "比例已校准：×${MeasureMath.formatNumber(newScale)}"
            )
        }
    }

    fun resetScale() {
        _uiState.update {
            it.copy(scaleFactor = 1.0, showCalibrationDialog = false, statusToast = "已恢复图纸原始比例 1:1")
        }
    }

    // Snapping & Pointer Interactions
    fun onMeasurePointerMove(screenX: Float, screenY: Float): SnapResult {
        val state = _uiState.value
        val worldCursor = screenToWorld(screenX, screenY)
        val grid = spatialGrids[state.activeSpaceName]
        val snapRadiusWorld = 34.0 / _cameraState.value.pixelsPerUnit

        val snap = if (grid != null) {
            SnapEngine.findBestSnap(
                cursorWorld = worldCursor,
                snapRadiusWorld = snapRadiusWorld,
                grid = grid,
                visibleLayers = state.visibleLayers,
                config = state.snapConfig,
                anchorPoint = state.activeDraftPoints.lastOrNull()
            )
        } else {
            SnapResult(worldCursor, SnapType.NONE)
        }

        _uiState.update {
            it.copy(
                loupeState = LoupeState(
                    isActive = true,
                    fingerScreenX = screenX,
                    fingerScreenY = screenY,
                    snapResult = snap
                )
            )
        }
        return snap
    }

    fun onMeasurePointerRelease(screenX: Float, screenY: Float) {
        val state = _uiState.value
        val snap = state.loupeState.snapResult ?: onMeasurePointerMove(screenX, screenY)
        _uiState.update { it.copy(loupeState = LoupeState(isActive = false)) }

        val picked = snap.point
        when (state.toolMode) {
            CadToolMode.BROWSE -> Unit
            CadToolMode.MEASURE_DISTANCE -> {
                val pts = state.activeDraftPoints + picked
                if (pts.size >= 2) {
                    val p1 = pts[0]
                    val p2 = pts[1]
                    val dist = MeasureMath.distance(p1, p2)
                    val mark = MeasurementMark.Distance(
                        id = nextMeasureId++,
                        spaceName = state.activeSpaceName,
                        start = p1,
                        end = p2,
                        length = dist
                    )
                    _uiState.update {
                        it.copy(
                            activeDraftPoints = emptyList(),
                            measurements = it.measurements + mark
                        )
                    }
                } else {
                    _uiState.update { it.copy(activeDraftPoints = pts) }
                }
            }
            CadToolMode.MEASURE_POLYLINE -> {
                _uiState.update { it.copy(activeDraftPoints = it.activeDraftPoints + picked) }
            }
            CadToolMode.MEASURE_AREA -> {
                if (state.areaSubMode == AreaSubMode.PICK_CLOSED_ENTITY) {
                    tryMeasureClosedEntityAt(picked)
                } else {
                    _uiState.update { it.copy(activeDraftPoints = it.activeDraftPoints + picked) }
                }
            }
            CadToolMode.MEASURE_ANGLE -> {
                val pts = state.activeDraftPoints + picked
                if (pts.size >= 3) {
                    val angle = MeasureMath.angleDegrees(pts[0], pts[1], pts[2])
                    val mark = MeasurementMark.Angle(
                        id = nextMeasureId++,
                        spaceName = state.activeSpaceName,
                        arm1 = pts[0],
                        vertex = pts[1],
                        arm2 = pts[2],
                        angleDeg = angle
                    )
                    _uiState.update {
                        it.copy(
                            activeDraftPoints = emptyList(),
                            measurements = it.measurements + mark
                        )
                    }
                } else {
                    _uiState.update { it.copy(activeDraftPoints = pts) }
                }
            }
            CadToolMode.INSPECT_POINT -> {
                val entity = snap.sourceEntity
                val mark = when (entity) {
                    is CadEntity.Circle -> MeasurementMark.PointOrRadius(
                        id = nextMeasureId++,
                        spaceName = state.activeSpaceName,
                        point = picked,
                        circleCenter = entity.center,
                        circleRadius = entity.radius
                    )
                    is CadEntity.Arc -> MeasurementMark.PointOrRadius(
                        id = nextMeasureId++,
                        spaceName = state.activeSpaceName,
                        point = picked,
                        circleCenter = entity.center,
                        circleRadius = entity.radius
                    )
                    else -> MeasurementMark.PointOrRadius(
                        id = nextMeasureId++,
                        spaceName = state.activeSpaceName,
                        point = picked
                    )
                }
                _uiState.update {
                    it.copy(
                        activeDraftPoints = emptyList(),
                        measurements = it.measurements + mark
                    )
                }
            }
        }
    }

    fun onBrowseTap(screenX: Float, screenY: Float) {
        val state = _uiState.value
        val doc = state.document ?: return
        val grid = spatialGrids[state.activeSpaceName] ?: return
        val worldPt = screenToWorld(screenX, screenY)
        val tolWorld = 24.0 / _cameraState.value.pixelsPerUnit
        val entity = SnapEngine.hitTestEntity(worldPt, tolWorld, grid, state.visibleLayers)
        if (entity == null) {
            _uiState.update { it.copy(inspectedEntity = null) }
            return
        }

        val layerColor = doc.layers[entity.layerName]?.colorIndex ?: 7
        val unit = state.displayUnit
        val scale = state.scaleFactor

        val (title, details) = when (entity) {
            is CadEntity.Line -> {
                val len = entity.start.distanceTo(entity.end)
                val angle = MeasureMath.segmentAngleDeg(entity.start, entity.end)
                "直线" to listOf(
                    "所在图层" to entity.layerName,
                    "线段长度" to MeasureMath.formatLength(len, unit, scale),
                    "方位角度" to "${MeasureMath.formatNumber(angle)}°",
                    "起点坐标" to "(${MeasureMath.formatNumber(entity.start.x)}, ${MeasureMath.formatNumber(entity.start.y)})",
                    "终点坐标" to "(${MeasureMath.formatNumber(entity.end.x)}, ${MeasureMath.formatNumber(entity.end.y)})"
                )
            }
            is CadEntity.Polyline -> {
                val len = MeasureMath.polylineLength(entity.vertices, entity.isClosed)
                val list = mutableListOf(
                    "所在图层" to entity.layerName,
                    "类型" to if (entity.isClosed) "闭合多段线" else "多段线",
                    "顶点数" to "${entity.snapVertices.size}",
                    "周长/总长" to MeasureMath.formatLength(len, unit, scale)
                )
                if (entity.isClosed) {
                    val area = MeasureMath.polygonArea(entity.vertices)
                    list.add("闭合面积" to MeasureMath.formatArea(area, unit, scale))
                }
                "多段线" to list
            }
            is CadEntity.Circle -> {
                val area = MeasureMath.circleArea(entity.radius)
                val circ = MeasureMath.circleCircumference(entity.radius)
                "圆" to listOf(
                    "所在图层" to entity.layerName,
                    "半径 R" to MeasureMath.formatLength(entity.radius, unit, scale),
                    "直径 Ø" to MeasureMath.formatLength(entity.radius * 2.0, unit, scale),
                    "圆周长" to MeasureMath.formatLength(circ, unit, scale),
                    "圆面积" to MeasureMath.formatArea(area, unit, scale)
                )
            }
            is CadEntity.Arc -> {
                val sweep = entity.sweepAngleDeg()
                val arcLen = 2.0 * PI * entity.radius * (sweep / 360.0)
                "圆弧" to listOf(
                    "所在图层" to entity.layerName,
                    "半径 R" to MeasureMath.formatLength(entity.radius, unit, scale),
                    "圆心角" to "${MeasureMath.formatNumber(sweep)}°",
                    "弧长" to MeasureMath.formatLength(arcLen, unit, scale)
                )
            }
            is CadEntity.Text -> {
                "文字标注" to listOf(
                    "所在图层" to entity.layerName,
                    "内容" to entity.text,
                    "字高" to MeasureMath.formatNumber(entity.height)
                )
            }
            is CadEntity.Hatch -> {
                val area = entity.loops.sumOf { MeasureMath.polygonArea(it) }
                "填充区域" to listOf(
                    "所在图层" to entity.layerName,
                    "图案" to entity.patternName,
                    "边界面积" to MeasureMath.formatArea(area, unit, scale)
                )
            }
            else -> {
                "图纸图元" to listOf("所在图层" to entity.layerName)
            }
        }

        _uiState.update {
            it.copy(
                inspectedEntity = InspectedEntityInfo(
                    entity = entity,
                    layerColorIndex = layerColor,
                    summaryTitle = title,
                    details = details
                )
            )
        }
    }

    private fun tryMeasureClosedEntityAt(worldPoint: Vec2) {
        val state = _uiState.value
        val grid = spatialGrids[state.activeSpaceName] ?: return
        val tolWorld = 28.0 / _cameraState.value.pixelsPerUnit
        val entity = SnapEngine.hitTestEntity(worldPoint, tolWorld, grid, state.visibleLayers)

        when (entity) {
            is CadEntity.Circle -> {
                val mark = MeasurementMark.Area(
                    id = nextMeasureId++,
                    spaceName = state.activeSpaceName,
                    points = emptyList(),
                    area = MeasureMath.circleArea(entity.radius),
                    perimeter = MeasureMath.circleCircumference(entity.radius),
                    isCircle = true,
                    circleCenter = entity.center,
                    circleRadius = entity.radius
                )
                _uiState.update {
                    it.copy(
                        measurements = it.measurements + mark,
                        statusToast = "已测量圆面积"
                    )
                }
            }
            is CadEntity.Polyline -> {
                if (entity.isClosed || entity.vertices.first().distanceTo(entity.vertices.last()) < 1e-3) {
                    val mark = MeasurementMark.Area(
                        id = nextMeasureId++,
                        spaceName = state.activeSpaceName,
                        points = entity.vertices,
                        area = MeasureMath.polygonArea(entity.vertices),
                        perimeter = MeasureMath.polylineLength(entity.vertices, closed = true)
                    )
                    _uiState.update {
                        it.copy(
                            measurements = it.measurements + mark,
                            statusToast = "已测量闭合多段线面积"
                        )
                    }
                } else {
                    _uiState.update { it.copy(statusToast = "所选多段线未闭合，请切换“点选多边形”测量") }
                }
            }
            is CadEntity.Hatch -> {
                val loop = entity.loops.firstOrNull() ?: return
                val mark = MeasurementMark.Area(
                    id = nextMeasureId++,
                    spaceName = state.activeSpaceName,
                    points = loop,
                    area = MeasureMath.polygonArea(loop),
                    perimeter = MeasureMath.polylineLength(loop, closed = true)
                )
                _uiState.update {
                    it.copy(
                        measurements = it.measurements + mark,
                        statusToast = "已测量填充区域面积"
                    )
                }
            }
            else -> {
                _uiState.update { it.copy(statusToast = "请点击闭合多段线、圆或填充边界") }
            }
        }
    }

    fun undoLastDraftPoint() {
        _uiState.update {
            if (it.activeDraftPoints.isEmpty()) it
            else it.copy(activeDraftPoints = it.activeDraftPoints.dropLast(1))
        }
    }

    fun finishActiveMeasurement() {
        val state = _uiState.value
        val pts = state.activeDraftPoints
        when (state.toolMode) {
            CadToolMode.MEASURE_POLYLINE -> {
                if (pts.size >= 2) {
                    val len = MeasureMath.polylineLength(pts, closed = false)
                    val mark = MeasurementMark.Polyline(
                        id = nextMeasureId++,
                        spaceName = state.activeSpaceName,
                        points = pts,
                        totalLength = len
                    )
                    _uiState.update {
                        it.copy(
                            activeDraftPoints = emptyList(),
                            measurements = it.measurements + mark
                        )
                    }
                }
            }
            CadToolMode.MEASURE_AREA -> {
                if (pts.size >= 3) {
                    val area = MeasureMath.polygonArea(pts)
                    val perim = MeasureMath.polylineLength(pts, closed = true)
                    val mark = MeasurementMark.Area(
                        id = nextMeasureId++,
                        spaceName = state.activeSpaceName,
                        points = pts,
                        area = area,
                        perimeter = perim
                    )
                    _uiState.update {
                        it.copy(
                            activeDraftPoints = emptyList(),
                            measurements = it.measurements + mark
                        )
                    }
                }
            }
            else -> Unit
        }
    }

    fun toggleMeasurementVisibility(id: Int) {
        _uiState.update { state ->
            state.copy(
                measurements = state.measurements.map { m ->
                    if (m.id != id) m else when (m) {
                        is MeasurementMark.Distance -> m.copy(visible = !m.visible)
                        is MeasurementMark.Polyline -> m.copy(visible = !m.visible)
                        is MeasurementMark.Area -> m.copy(visible = !m.visible)
                        is MeasurementMark.Angle -> m.copy(visible = !m.visible)
                        is MeasurementMark.PointOrRadius -> m.copy(visible = !m.visible)
                    }
                }
            )
        }
    }

    fun deleteMeasurement(id: Int) {
        _uiState.update { state ->
            state.copy(measurements = state.measurements.filterNot { it.id == id })
        }
    }

    fun clearAllMeasurements() {
        _uiState.update {
            it.copy(activeDraftPoints = emptyList(), measurements = emptyList())
        }
    }

    fun screenToWorld(screenX: Float, screenY: Float): Vec2 {
        val cam = _cameraState.value
        val wx = cam.centerX + (screenX - canvasWidthPx * 0.5f) / cam.pixelsPerUnit
        val wy = cam.centerY - (screenY - canvasHeightPx * 0.5f) / cam.pixelsPerUnit
        return Vec2(wx, wy)
    }
}
