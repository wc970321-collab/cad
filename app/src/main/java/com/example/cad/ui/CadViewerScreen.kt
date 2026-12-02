package com.example.cad.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Architecture
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Pentagon
import androidx.compose.material.icons.filled.SquareFoot
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.ViewQuilt
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.cad.geometry.MeasureMath
import com.example.cad.model.AciColorPalette
import com.example.cad.ui.canvas.CadCanvasView
import com.example.cad.ui.sheets.FileHubScreen
import com.example.cad.ui.sheets.LayersSheet
import com.example.cad.ui.sheets.SnapAndMeasureSheet
import com.example.cad.ui.sheets.ViewportsSheet
import kotlinx.coroutines.delay

@Composable
fun CadViewerScreen(
    viewModel: CadViewerViewModel,
    onRequestOpenFile: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val camera by viewModel.cameraState.collectAsStateWithLifecycle()

    // Auto-clear toast message
    LaunchedEffect(uiState.statusToast) {
        if (uiState.statusToast != null) {
            delay(2800L)
            viewModel.clearStatusToast()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (uiState.showFileHub || uiState.document == null) {
            FileHubScreen(
                samples = uiState.sampleDrawings,
                recentDrawings = uiState.recentDrawings,
                hasActiveDocument = uiState.document != null,
                onOpenLocalFile = onRequestOpenFile,
                onSelectSample = viewModel::openSample,
                onSelectRecent = viewModel::openRecent,
                onRemoveRecent = viewModel::removeRecent,
                onReturnToDocument = viewModel::closeFileHub
            )
        } else {
            val doc = uiState.document!!

            if (uiState.activeDraftPoints.isNotEmpty() || uiState.inspectedEntity != null) {
                BackHandler {
                    if (uiState.activeDraftPoints.isNotEmpty()) {
                        viewModel.undoLastDraftPoint()
                    } else {
                        viewModel.setToolMode(CadToolMode.BROWSE)
                    }
                }
            }

            // Full-bleed CAD Vector Canvas
            CadCanvasView(
                uiState = uiState,
                camera = camera,
                onCanvasSizeChanged = viewModel::updateCanvasSize,
                onPanZoom = viewModel::panAndZoom,
                onBrowseTap = viewModel::onBrowseTap,
                onMeasureMove = viewModel::onMeasurePointerMove,
                onMeasureRelease = viewModel::onMeasurePointerRelease,
                modifier = Modifier.fillMaxSize()
            )

            // Top Floating Toolbar
            TopViewerBar(
                fileName = doc.fileName,
                activeSpaceName = uiState.activeSpaceName,
                darkCanvas = uiState.darkCanvas,
                onOpenFileHub = viewModel::openFileHub,
                onOpenViewports = { viewModel.setActiveSheet(ActiveSheet.VIEWPORTS) },
                onToggleTheme = viewModel::toggleDarkCanvas,
                onZoomExtents = viewModel::zoomExtents,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )

            // Active Measurement Live HUD
            AnimatedVisibility(
                visible = uiState.toolMode != CadToolMode.BROWSE,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 68.dp, start = 12.dp, end = 12.dp)
            ) {
                MeasurementHudCard(
                    uiState = uiState,
                    onChangeAreaSubMode = viewModel::setAreaSubMode,
                    onUndoPoint = viewModel::undoLastDraftPoint,
                    onFinish = viewModel::finishActiveMeasurement,
                    onOpenSnapSheet = { viewModel.setActiveSheet(ActiveSheet.SNAP_AND_MEASURE) }
                )
            }

            // Status Toast Banner
            AnimatedVisibility(
                visible = uiState.statusToast != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = if (uiState.toolMode == CadToolMode.BROWSE) 68.dp else 138.dp)
            ) {
                uiState.statusToast?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        tonalElevation = 6.dp,
                        modifier = Modifier.border(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            RoundedCornerShape(20.dp)
                        )
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // Entity Inspector Floating Card (Browse Mode)
            AnimatedVisibility(
                visible = uiState.inspectedEntity != null && uiState.toolMode == CadToolMode.BROWSE,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 132.dp, start = 14.dp, end = 14.dp)
            ) {
                uiState.inspectedEntity?.let { info ->
                    EntityInspectorCard(
                        info = info,
                        darkCanvas = uiState.darkCanvas,
                        onHideLayer = { viewModel.toggleLayerVisibility(info.entity.layerName) },
                        onIsolateLayer = { viewModel.isolateLayer(info.entity.layerName) },
                        onClose = { viewModel.setToolMode(CadToolMode.BROWSE) }
                    )
                }
            }

            // Bottom Floating Tool Dock
            BottomToolDock(
                uiState = uiState,
                totalLayers = doc.layers.size,
                totalLayoutsAndVports = doc.layouts.size + doc.namedViewports.size,
                onSelectTool = viewModel::setToolMode,
                onOpenLayers = { viewModel.setActiveSheet(ActiveSheet.LAYERS) },
                onOpenViewports = { viewModel.setActiveSheet(ActiveSheet.VIEWPORTS) },
                onOpenSnapAndHistory = { viewModel.setActiveSheet(ActiveSheet.SNAP_AND_MEASURE) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            )

            // Bottom Sheets
            when (uiState.activeSheet) {
                ActiveSheet.LAYERS -> {
                    LayersSheet(
                        layers = doc.layers.values.toList(),
                        visibleLayers = uiState.visibleLayers,
                        darkCanvas = uiState.darkCanvas,
                        onToggleLayer = viewModel::toggleLayerVisibility,
                        onIsolateLayer = viewModel::isolateLayer,
                        onShowAll = viewModel::showAllLayers,
                        onHideAll = viewModel::hideAllLayers,
                        onInvert = viewModel::invertLayers,
                        onDismiss = { viewModel.setActiveSheet(ActiveSheet.NONE) }
                    )
                }
                ActiveSheet.VIEWPORTS -> {
                    ViewportsSheet(
                        document = doc,
                        activeSpaceName = uiState.activeSpaceName,
                        activeNamedViewportName = uiState.activeNamedViewportName,
                        onSelectLayout = viewModel::switchSpace,
                        onSelectNamedViewport = viewModel::jumpToNamedViewport,
                        onSelectPaperViewport = viewModel::jumpToPaperViewport,
                        onDismiss = { viewModel.setActiveSheet(ActiveSheet.NONE) }
                    )
                }
                ActiveSheet.SNAP_AND_MEASURE -> {
                    SnapAndMeasureSheet(
                        snapConfig = uiState.snapConfig,
                        displayUnit = uiState.displayUnit,
                        scaleFactor = uiState.scaleFactor,
                        measurements = uiState.measurements,
                        onUpdateSnap = viewModel::updateSnapConfig,
                        onSelectUnit = viewModel::setDisplayUnit,
                        onOpenCalibration = {
                            viewModel.setActiveSheet(ActiveSheet.NONE)
                            viewModel.openCalibrationDialog()
                        },
                        onToggleMeasurementVisibility = viewModel::toggleMeasurementVisibility,
                        onDeleteMeasurement = viewModel::deleteMeasurement,
                        onClearMeasurements = viewModel::clearAllMeasurements,
                        onDismiss = { viewModel.setActiveSheet(ActiveSheet.NONE) }
                    )
                }
                ActiveSheet.NONE -> Unit
            }
        }

        // Loading Overlay
        if (uiState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(14.dp))
                        Text("正在解析 CAD 图纸与图层...", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }

        // Scale Calibration Dialog
        if (uiState.showCalibrationDialog) {
            ScaleCalibrationDialog(
                measuredWorldLen = uiState.calibrationMeasuredWorldLen,
                unitSymbol = uiState.displayUnit.symbol,
                onApply = viewModel::applyCalibration,
                onReset = viewModel::resetScale,
                onDismiss = viewModel::dismissDialogs
            )
        }

        // DWG Unsupported Version Dialog
        uiState.dwgUnsupportedVersion?.let { dwgVer ->
            AlertDialog(
                onDismissRequest = viewModel::dismissDialogs,
                title = { Text("检测到 DWG 格式 ($dwgVer)") },
                text = {
                    Text(
                        "当前文件为专有二进制 DWG 格式 ($dwgVer)。本软件纯本地矢量内核直接支持开放标准 ASCII DXF 格式（完整保留图层、块、视口与精确坐标）。\n\n" +
                            "请在 AutoCAD、浩辰CAD 或 LibreCAD 中将图纸“另存为 DXF”后重新打开，即可享受完整的看图与测量功能。"
                    )
                },
                confirmButton = {
                    Button(onClick = viewModel::dismissDialogs) {
                        Text("我知道了")
                    }
                }
            )
        }

        // Generic Parse Error Dialog
        uiState.errorMessage?.let { err ->
            AlertDialog(
                onDismissRequest = viewModel::dismissDialogs,
                title = { Text("无法打开图纸") },
                text = { Text(err) },
                confirmButton = {
                    Button(onClick = viewModel::dismissDialogs) {
                        Text("确定")
                    }
                }
            )
        }
    }
}

@Composable
private fun TopViewerBar(
    fileName: String,
    activeSpaceName: String,
    darkCanvas: Boolean,
    onOpenFileHub: () -> Unit,
    onOpenViewports: () -> Unit,
    onToggleTheme: () -> Unit,
    onZoomExtents: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        tonalElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 760.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onOpenFileHub,
                modifier = Modifier.testTag("top_open_files_btn")
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = "切换或打开图纸")
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onOpenViewports)
                        .testTag("top_space_pill")
                ) {
                    Text(
                        text = activeSpaceName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            IconButton(
                onClick = onToggleTheme,
                modifier = Modifier.testTag("toggle_canvas_bg_btn")
            ) {
                Icon(
                    imageVector = if (darkCanvas) Icons.Default.LightMode else Icons.Default.DarkMode,
                    contentDescription = "切换黑/白底背景"
                )
            }

            IconButton(
                onClick = onZoomExtents,
                modifier = Modifier.testTag("zoom_extents_btn")
            ) {
                Icon(Icons.Default.FitScreen, contentDescription = "全图居中显示")
            }
        }
    }
}

@Composable
private fun MeasurementHudCard(
    uiState: CadViewerUiState,
    onChangeAreaSubMode: (AreaSubMode) -> Unit,
    onUndoPoint: () -> Unit,
    onFinish: () -> Unit,
    onOpenSnapSheet: () -> Unit
) {
    val pts = uiState.activeDraftPoints
    val unit = uiState.displayUnit
    val scale = uiState.scaleFactor

    val statusText = when (uiState.toolMode) {
        CadToolMode.MEASURE_DISTANCE -> if (pts.isEmpty()) "拖动放大镜吸附第1点 (释放确认)" else "拖动放大镜吸附第2点以测量距离"
        CadToolMode.MEASURE_POLYLINE -> {
            if (pts.size < 2) "连续点选线段/端点 (${pts.size}点)"
            else {
                val len = MeasureMath.polylineLength(pts, closed = false)
                "已选${pts.size}点 · 累计 ${MeasureMath.formatLength(len, unit, scale)}"
            }
        }
        CadToolMode.MEASURE_AREA -> {
            if (uiState.areaSubMode == AreaSubMode.PICK_CLOSED_ENTITY) {
                "点击任意闭合多段线、圆或填充即可计算面积"
            } else if (pts.size < 3) {
                "拖动放大镜依次点选边界 (${pts.size}/3点)"
            } else {
                val area = MeasureMath.polygonArea(pts)
                val perim = MeasureMath.polylineLength(pts, closed = true)
                "面积 ${MeasureMath.formatArea(area, unit, scale)} · 周长 ${MeasureMath.formatLength(perim, unit, scale)}"
            }
        }
        CadToolMode.MEASURE_ANGLE -> when (pts.size) {
            0 -> "吸附第1条边上的点"
            1 -> "吸附角顶点"
            else -> "吸附第2条边上的点"
        }
        CadToolMode.INSPECT_POINT -> "拖动放大镜吸附圆/弧测半径，或吸附点查坐标"
        CadToolMode.BROWSE -> ""
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 6.dp,
        modifier = Modifier
            .widthIn(max = 680.dp)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onOpenSnapSheet,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.GpsFixed,
                        contentDescription = "捕捉设置",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            val showAreaToggle = uiState.toolMode == CadToolMode.MEASURE_AREA
            val showUndo = pts.isNotEmpty()
            val showFinish = (uiState.toolMode == CadToolMode.MEASURE_POLYLINE && pts.size >= 2) ||
                (uiState.toolMode == CadToolMode.MEASURE_AREA && uiState.areaSubMode == AreaSubMode.PICK_POINTS && pts.size >= 3)

            if (showAreaToggle || showUndo || showFinish) {
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showAreaToggle) {
                        FilterChip(
                            selected = uiState.areaSubMode == AreaSubMode.PICK_POINTS,
                            onClick = { onChangeAreaSubMode(AreaSubMode.PICK_POINTS) },
                            label = { Text("点选多边形") }
                        )
                        FilterChip(
                            selected = uiState.areaSubMode == AreaSubMode.PICK_CLOSED_ENTITY,
                            onClick = { onChangeAreaSubMode(AreaSubMode.PICK_CLOSED_ENTITY) },
                            label = { Text("封闭图形") }
                        )
                    }
                    if (showUndo) {
                        FilledTonalButton(
                            onClick = onUndoPoint,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("撤点")
                        }
                    }
                    if (showFinish) {
                        Button(
                            onClick = onFinish,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("finish_measure_btn")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("完成")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EntityInspectorCard(
    info: InspectedEntityInfo,
    darkCanvas: Boolean,
    onHideLayer: () -> Unit,
    onIsolateLayer: () -> Unit,
    onClose: () -> Unit
) {
    val swatch = AciColorPalette.resolveColor(info.layerColorIndex, info.entity.trueColor, darkCanvas)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        tonalElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .testTag("entity_inspector_card")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(swatch)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = info.summaryTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭属性卡", modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            info.details.forEach { (k, v) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(v, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onHideLayer,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp)
                ) {
                    Icon(Icons.Default.VisibilityOff, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("隐藏该图层")
                }
                FilledTonalButton(
                    onClick = onIsolateLayer,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 6.dp)
                ) {
                    Text("仅显示该图层")
                }
            }
        }
    }
}

@Composable
private fun BottomToolDock(
    uiState: CadViewerUiState,
    totalLayers: Int,
    totalLayoutsAndVports: Int,
    onSelectTool: (CadToolMode) -> Unit,
    onOpenLayers: () -> Unit,
    onOpenViewports: () -> Unit,
    onOpenSnapAndHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 760.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ToolButton(
                    label = "看图",
                    icon = Icons.Default.PanTool,
                    selected = uiState.toolMode == CadToolMode.BROWSE,
                    onClick = { onSelectTool(CadToolMode.BROWSE) },
                    testTag = "tool_browse"
                )
                ToolButton(
                    label = "测距离",
                    icon = Icons.Default.Straighten,
                    selected = uiState.toolMode == CadToolMode.MEASURE_DISTANCE,
                    onClick = { onSelectTool(CadToolMode.MEASURE_DISTANCE) },
                    testTag = "tool_distance"
                )
                ToolButton(
                    label = "连续测",
                    icon = Icons.Default.Timeline,
                    selected = uiState.toolMode == CadToolMode.MEASURE_POLYLINE,
                    onClick = { onSelectTool(CadToolMode.MEASURE_POLYLINE) },
                    testTag = "tool_polyline"
                )
                ToolButton(
                    label = "测面积",
                    icon = Icons.Default.Pentagon,
                    selected = uiState.toolMode == CadToolMode.MEASURE_AREA,
                    onClick = { onSelectTool(CadToolMode.MEASURE_AREA) },
                    testTag = "tool_area"
                )
                ToolButton(
                    label = "测角度",
                    icon = Icons.Default.Architecture,
                    selected = uiState.toolMode == CadToolMode.MEASURE_ANGLE,
                    onClick = { onSelectTool(CadToolMode.MEASURE_ANGLE) },
                    testTag = "tool_angle"
                )
                ToolButton(
                    label = "半径/坐标",
                    icon = Icons.Default.MyLocation,
                    selected = uiState.toolMode == CadToolMode.INSPECT_POINT,
                    onClick = { onSelectTool(CadToolMode.INSPECT_POINT) },
                    testTag = "tool_inspect"
                )
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DockActionChip(
                    label = "图层 ${uiState.visibleLayers.size}/$totalLayers",
                    icon = Icons.Default.Layers,
                    onClick = onOpenLayers,
                    modifier = Modifier.weight(1f).testTag("dock_layers_btn")
                )
                DockActionChip(
                    label = "视口布局 ($totalLayoutsAndVports)",
                    icon = Icons.Default.ViewQuilt,
                    onClick = onOpenViewports,
                    modifier = Modifier.weight(1f).testTag("dock_viewports_btn")
                )
                DockActionChip(
                    label = "捕捉·记录 (${uiState.measurements.size})",
                    icon = Icons.Default.GpsFixed,
                    onClick = onOpenSnapAndHistory,
                    modifier = Modifier.weight(1f).testTag("dock_snap_btn")
                )
            }
        }
    }
}

@Composable
private fun ToolButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun DockActionChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ScaleCalibrationDialog(
    measuredWorldLen: Double?,
    unitSymbol: String,
    onApply: (Double) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    var inputText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("比例尺校准") },
        text = {
            Column {
                if (measuredWorldLen == null || measuredWorldLen <= 0.0) {
                    Text(
                        "请先使用“测距离”工具测量图纸上一段已知真实长度的线段（例如门宽或轴距），然后再打开比例校准。",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Text(
                        "最近一次测量的图纸原始长度为：${MeasureMath.formatNumber(measuredWorldLen)} $unitSymbol。\n请输入该线段对应的真实长度：",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        label = { Text("真实长度 ($unitSymbol)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            if (measuredWorldLen != null && measuredWorldLen > 0.0) {
                Button(
                    onClick = {
                        val v = inputText.toDoubleOrNull()
                        if (v != null && v > 0.0) onApply(v)
                    }
                ) {
                    Text("应用校准")
                }
            } else {
                Button(onClick = onDismiss) { Text("确定") }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onReset) { Text("恢复 1:1") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}
