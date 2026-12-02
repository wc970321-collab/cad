package com.example.cad.ui.canvas

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import com.example.cad.geometry.MeasureMath
import com.example.cad.geometry.SnapResult
import com.example.cad.geometry.SnapType
import com.example.cad.model.AciColorPalette
import com.example.cad.model.BoundingBox
import com.example.cad.model.CadDocument
import com.example.cad.model.CadEntity
import com.example.cad.model.CadLineType
import com.example.cad.model.CadPaperViewport
import com.example.cad.model.CadUnit
import com.example.cad.model.Vec2
import com.example.cad.ui.AreaSubMode
import com.example.cad.ui.CadToolMode
import com.example.cad.ui.CadViewerUiState
import com.example.cad.ui.CameraState
import com.example.cad.ui.LoupeState
import com.example.cad.ui.MeasurementMark
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@Composable
fun CadCanvasView(
    uiState: CadViewerUiState,
    camera: CameraState,
    onCanvasSizeChanged: (Float, Float) -> Unit,
    onPanZoom: (panDx: Float, panDy: Float, zoom: Float, pivotX: Float, pivotY: Float) -> Unit,
    onBrowseTap: (Float, Float) -> Unit,
    onMeasureMove: (Float, Float) -> SnapResult,
    onMeasureRelease: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val currentTool by rememberUpdatedState(uiState.toolMode)
    val currentAreaSubMode by rememberUpdatedState(uiState.areaSubMode)
    val currentOnPanZoom by rememberUpdatedState(onPanZoom)
    val currentOnBrowseTap by rememberUpdatedState(onBrowseTap)
    val currentOnMeasureMove by rememberUpdatedState(onMeasureMove)
    val currentOnMeasureRelease by rememberUpdatedState(onMeasureRelease)

    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT
        }
    }
    val badgeTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
    }
    val badgeBgPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }

    val bgColor = if (uiState.darkCanvas) Color(0xFF0A0F1A) else Color(0xFFF8FAFC)
    val gridColor = if (uiState.darkCanvas) Color(0xFF162033) else Color(0xFFE2E8F0)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .onSizeChanged { size ->
                onCanvasSizeChanged(size.width.toFloat(), size.height.toFloat())
            }
            .testTag("cad_canvas")
            .pointerInput(Unit) {
                var lastSnapType = SnapType.NONE
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downPos = firstDown.position
                    var maxPointerCount = 1
                    var movedDistance = 0f
                    var lastPos = downPos
                    val isMeasureTouchMode = currentTool != CadToolMode.BROWSE &&
                        !(currentTool == CadToolMode.MEASURE_AREA && currentAreaSubMode == AreaSubMode.PICK_CLOSED_ENTITY)

                    if (isMeasureTouchMode) {
                        val snap = currentOnMeasureMove(downPos.x, downPos.y)
                        lastSnapType = snap.type
                        if (snap.type != SnapType.NONE && snap.type != SnapType.NEAREST) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val activePointers = event.changes.filter { it.pressed }
                        if (activePointers.isEmpty()) {
                            // Released
                            if (maxPointerCount == 1) {
                                if (isMeasureTouchMode) {
                                    currentOnMeasureRelease(lastPos.x, lastPos.y)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                } else if (movedDistance < 18f) {
                                    if (currentTool == CadToolMode.BROWSE) {
                                        currentOnBrowseTap(lastPos.x, lastPos.y)
                                    } else {
                                        // PICK_CLOSED_ENTITY mode in Area tool
                                        currentOnMeasureMove(lastPos.x, lastPos.y)
                                        currentOnMeasureRelease(lastPos.x, lastPos.y)
                                    }
                                }
                            }
                            break
                        }

                        if (activePointers.size > maxPointerCount) {
                            maxPointerCount = activePointers.size
                        }

                        if (activePointers.size >= 2) {
                            // Two-finger zoom & pan always works, even during measurement!
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            if (zoom != 1f || pan != Offset.Zero) {
                                currentOnPanZoom(pan.x, pan.y, zoom, centroid.x, centroid.y)
                            }
                            event.changes.forEach { it.consume() }
                        } else {
                            val change = activePointers.first()
                            val curPos = change.position
                            val delta = curPos - lastPos
                            movedDistance += hypot(delta.x, delta.y)
                            lastPos = curPos

                            if (isMeasureTouchMode && maxPointerCount == 1) {
                                val snap = currentOnMeasureMove(curPos.x, curPos.y)
                                if (snap.type != lastSnapType && snap.type != SnapType.NONE && snap.type != SnapType.NEAREST) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                lastSnapType = snap.type
                                change.consume()
                            } else if (maxPointerCount == 1 && (delta.x != 0f || delta.y != 0f)) {
                                currentOnPanZoom(delta.x, delta.y, 1f, curPos.x, curPos.y)
                                change.consume()
                            }
                        }
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val doc = uiState.document ?: return@Canvas

            // Draw subtle engineering grid
            drawEngineeringGrid(camera, gridColor)

            val isModelSpace = uiState.activeSpaceName == CadDocument.MODEL_SPACE
            val activeEntities = doc.entitiesBySpace[uiState.activeSpaceName].orEmpty()
            val viewWorldBounds = computeScreenWorldBounds(camera, size.width, size.height)

            // 1. Render current space entities
            renderEntityList(
                entities = activeEntities,
                viewBounds = viewWorldBounds,
                doc = doc,
                visibleLayers = uiState.visibleLayers,
                camera = camera,
                darkBackground = uiState.darkCanvas,
                highlightedEntityId = uiState.inspectedEntity?.entity?.id,
                textPaint = textPaint
            )

            // 2. If in Paper Space Layout, render each Paper Viewport projecting Model Space!
            if (!isModelSpace) {
                val layoutVps = doc.paperViewports.filter { it.layoutName == uiState.activeSpaceName }
                val modelEntities = doc.entitiesBySpace[CadDocument.MODEL_SPACE].orEmpty()
                for (vp in layoutVps) {
                    renderPaperViewport(
                        vp = vp,
                        modelEntities = modelEntities,
                        doc = doc,
                        globalVisibleLayers = uiState.visibleLayers,
                        paperCamera = camera,
                        darkBackground = uiState.darkCanvas,
                        textPaint = textPaint,
                        badgeTextPaint = badgeTextPaint,
                        badgeBgPaint = badgeBgPaint
                    )
                }
            }

            // 3. Render active Named Model Viewport frame hint (if in Model Space & not *ACTIVE)
            if (isModelSpace && uiState.activeNamedViewportName != null && uiState.activeNamedViewportName != "*ACTIVE") {
                val vp = doc.namedViewports.firstOrNull { it.name == uiState.activeNamedViewportName }
                if (vp != null) {
                    val b = vp.worldBounds
                    val tl = worldToScreen(Vec2(b.minX, b.maxY), camera, size.width, size.height)
                    val br = worldToScreen(Vec2(b.maxX, b.minY), camera, size.width, size.height)
                    drawRect(
                        color = Color(0xFF38BDF8).copy(alpha = 0.45f),
                        topLeft = tl,
                        size = Size(br.x - tl.x, br.y - tl.y),
                        style = Stroke(
                            width = 2f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f))
                        )
                    )
                }
            }

            // 4. Render placed measurements (non-destructive overlay)
            for (m in uiState.measurements) {
                if (m.visible && m.spaceName == uiState.activeSpaceName) {
                    drawMeasurementMark(
                        mark = m,
                        camera = camera,
                        unit = uiState.displayUnit,
                        scaleFactor = uiState.scaleFactor,
                        darkBackground = uiState.darkCanvas,
                        badgeTextPaint = badgeTextPaint,
                        badgeBgPaint = badgeBgPaint
                    )
                }
            }

            // 5. Render in-progress draft measurement rubber-band
            drawDraftMeasurement(
                toolMode = uiState.toolMode,
                draftPoints = uiState.activeDraftPoints,
                loupeState = uiState.loupeState,
                camera = camera,
                unit = uiState.displayUnit,
                scaleFactor = uiState.scaleFactor,
                darkBackground = uiState.darkCanvas,
                badgeTextPaint = badgeTextPaint,
                badgeBgPaint = badgeBgPaint
            )

            // 6. Render snap crosshair & floating 2.5x Precision Magnifier Loupe
            if (uiState.loupeState.isActive) {
                drawSnapGlyphAndLoupe(
                    loupe = uiState.loupeState,
                    camera = camera,
                    doc = doc,
                    entities = activeEntities,
                    visibleLayers = uiState.visibleLayers,
                    darkBackground = uiState.darkCanvas,
                    bgColor = bgColor,
                    textPaint = textPaint,
                    badgeTextPaint = badgeTextPaint,
                    badgeBgPaint = badgeBgPaint
                )
            }
        }
    }
}

private fun worldToScreen(p: Vec2, cam: CameraState, width: Float, height: Float): Offset {
    val sx = width * 0.5f + ((p.x - cam.centerX) * cam.pixelsPerUnit).toFloat()
    val sy = height * 0.5f - ((p.y - cam.centerY) * cam.pixelsPerUnit).toFloat()
    return Offset(sx, sy)
}

private fun computeScreenWorldBounds(cam: CameraState, width: Float, height: Float): BoundingBox {
    val halfW = (width * 0.5) / cam.pixelsPerUnit
    val halfH = (height * 0.5) / cam.pixelsPerUnit
    return BoundingBox(
        cam.centerX - halfW,
        cam.centerY - halfH,
        cam.centerX + halfW,
        cam.centerY + halfH
    )
}

private fun DrawScope.drawEngineeringGrid(cam: CameraState, gridColor: Color) {
    // Pick a clean power-of-10 spacing so grid lines stay ~70-180px apart
    val targetPx = 110.0
    val rawStep = targetPx / cam.pixelsPerUnit
    val mag = Math.pow(10.0, kotlin.math.floor(kotlin.math.log10(max(1e-6, rawStep))))
    val norm = rawStep / mag
    val step = when {
        norm < 2.0 -> mag
        norm < 5.0 -> mag * 2.0
        else -> mag * 5.0
    }
    val bounds = computeScreenWorldBounds(cam, size.width, size.height)
    val startX = kotlin.math.floor(bounds.minX / step) * step
    val startY = kotlin.math.floor(bounds.minY / step) * step

    var x = startX
    var guard = 0
    while (x <= bounds.maxX && guard++ < 40) {
        val sx = size.width * 0.5f + ((x - cam.centerX) * cam.pixelsPerUnit).toFloat()
        drawLine(gridColor, Offset(sx, 0f), Offset(sx, size.height), strokeWidth = 1f)
        x += step
    }
    var y = startY
    guard = 0
    while (y <= bounds.maxY && guard++ < 40) {
        val sy = size.height * 0.5f - ((y - cam.centerY) * cam.pixelsPerUnit).toFloat()
        drawLine(gridColor, Offset(0f, sy), Offset(size.width, sy), strokeWidth = 1f)
        y += step
    }
}

private fun DrawScope.renderEntityList(
    entities: List<CadEntity>,
    viewBounds: BoundingBox,
    doc: CadDocument,
    visibleLayers: Set<String>,
    camera: CameraState,
    darkBackground: Boolean,
    highlightedEntityId: Int?,
    textPaint: Paint,
    frozenOverride: Set<String> = emptySet(),
    viewportCenterOffset: Offset? = null,
    twistAngleDeg: Double = 0.0
) {
    val w = size.width
    val h = size.height
    val cx = viewportCenterOffset?.x ?: (w * 0.5f)
    val cy = viewportCenterOffset?.y ?: (h * 0.5f)

    fun mapPt(p: Vec2): Offset {
        val sx = cx + ((p.x - camera.centerX) * camera.pixelsPerUnit).toFloat()
        val sy = cy - ((p.y - camera.centerY) * camera.pixelsPerUnit).toFloat()
        return Offset(sx, sy)
    }

    for (entity in entities) {
        if (!visibleLayers.contains(entity.layerName)) continue
        if (frozenOverride.contains(entity.layerName)) continue
        if (!entity.bounds.intersects(viewBounds)) continue

        val layer = doc.layers[entity.layerName]
        val resolvedColorIndex = if (entity.colorIndex == 256 || entity.colorIndex == 0) {
            layer?.colorIndex ?: 7
        } else {
            entity.colorIndex
        }
        val resolvedTrueColor = entity.trueColor ?: layer?.trueColor
        val isHighlighted = highlightedEntityId == entity.id
        val color = if (isHighlighted) {
            Color(0xFF38BDF8)
        } else {
            AciColorPalette.resolveColor(resolvedColorIndex, resolvedTrueColor, darkBackground)
        }
        val strokeWidth = if (isHighlighted) 5.5f else 2.2f

        val lineTypeKey = if (entity.lineTypeName.equals("BYLAYER", ignoreCase = true)) {
            layer?.lineTypeName ?: "CONTINUOUS"
        } else {
            entity.lineTypeName
        }.uppercase()
        val pathEffect = resolvePathEffect(doc.lineTypes[lineTypeKey])

        when (entity) {
            is CadEntity.Line -> {
                drawLine(
                    color = color,
                    start = mapPt(entity.start),
                    end = mapPt(entity.end),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                    pathEffect = pathEffect
                )
            }
            is CadEntity.Polyline -> {
                val pts = entity.vertices
                if (pts.size >= 2) {
                    val path = Path()
                    val first = mapPt(pts.first())
                    path.moveTo(first.x, first.y)
                    for (i in 1 until pts.size) {
                        val sp = mapPt(pts[i])
                        path.lineTo(sp.x, sp.y)
                    }
                    if (entity.isClosed) path.close()
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(
                            width = strokeWidth,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = pathEffect
                        )
                    )
                }
            }
            is CadEntity.Circle -> {
                val c = mapPt(entity.center)
                val rPx = (entity.radius * camera.pixelsPerUnit).toFloat()
                if (rPx >= 0.5f) {
                    drawCircle(
                        color = color,
                        radius = rPx,
                        center = c,
                        style = Stroke(width = strokeWidth, pathEffect = pathEffect)
                    )
                }
            }
            is CadEntity.Arc -> {
                val c = mapPt(entity.center)
                val rPx = (entity.radius * camera.pixelsPerUnit).toFloat()
                if (rPx >= 0.5f) {
                    // Android drawArc uses clockwise angles starting at 3 o'clock (Y-down),
                    // whereas CAD uses CCW angles starting at 3 o'clock (Y-up).
                    val sweepCCW = entity.sweepAngleDeg().toFloat()
                    val startAndroid = -(entity.startAngleDeg.toFloat())
                    drawArc(
                        color = color,
                        startAngle = startAndroid,
                        sweepAngle = -sweepCCW,
                        useCenter = false,
                        topLeft = Offset(c.x - rPx, c.y - rPx),
                        size = Size(rPx * 2f, rPx * 2f),
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, pathEffect = pathEffect)
                    )
                }
            }
            is CadEntity.Ellipse -> {
                val pts = entity.sampledPoints
                if (pts.size >= 2) {
                    val path = Path()
                    val f = mapPt(pts.first())
                    path.moveTo(f.x, f.y)
                    for (i in 1 until pts.size) {
                        val sp = mapPt(pts[i])
                        path.lineTo(sp.x, sp.y)
                    }
                    if (entity.isClosed) path.close()
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(width = strokeWidth, pathEffect = pathEffect)
                    )
                }
            }
            is CadEntity.Spline -> {
                val pts = entity.sampledPoints
                if (pts.size >= 2) {
                    val path = Path()
                    val f = mapPt(pts.first())
                    path.moveTo(f.x, f.y)
                    for (i in 1 until pts.size) {
                        val sp = mapPt(pts[i])
                        path.lineTo(sp.x, sp.y)
                    }
                    if (entity.isClosed) path.close()
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(width = strokeWidth, pathEffect = pathEffect)
                    )
                }
            }
            is CadEntity.Solid -> {
                if (entity.points.size >= 3) {
                    val path = Path()
                    val f = mapPt(entity.points.first())
                    path.moveTo(f.x, f.y)
                    for (i in 1 until entity.points.size) {
                        val sp = mapPt(entity.points[i])
                        path.lineTo(sp.x, sp.y)
                    }
                    path.close()
                    drawPath(path = path, color = color.copy(alpha = 0.78f))
                }
            }
            is CadEntity.Hatch -> {
                for (loop in entity.loops) {
                    if (loop.size < 3) continue
                    val path = Path()
                    val f = mapPt(loop.first())
                    path.moveTo(f.x, f.y)
                    for (i in 1 until loop.size) {
                        val sp = mapPt(loop[i])
                        path.lineTo(sp.x, sp.y)
                    }
                    path.close()
                    drawPath(
                        path = path,
                        color = color.copy(alpha = if (entity.isSolid) 0.25f else 0.14f)
                    )
                    drawPath(
                        path = path,
                        color = color.copy(alpha = 0.55f),
                        style = Stroke(width = 1.4f)
                    )
                }
            }
            is CadEntity.Text -> {
                val textSizePx = (entity.height * camera.pixelsPerUnit).toFloat()
                if (textSizePx >= 4.5f) {
                    val pos = mapPt(entity.position)
                    textPaint.color = color.toArgb()
                    textPaint.textSize = textSizePx.coerceAtMost(240f)
                    textPaint.textAlign = if (entity.isCentered) Paint.Align.CENTER else Paint.Align.LEFT
                    val canvas = drawContext.canvas.nativeCanvas
                    canvas.save()
                    if (abs(entity.rotationDeg) > 0.1) {
                        canvas.rotate(-entity.rotationDeg.toFloat(), pos.x, pos.y)
                    }
                    val lines = entity.text.split('\n')
                    lines.forEachIndexed { idx, line ->
                        canvas.drawText(line, pos.x, pos.y + idx * textPaint.textSize * 1.15f, textPaint)
                    }
                    canvas.restore()
                }
            }
            is CadEntity.Point -> {
                val pos = mapPt(entity.position)
                drawCircle(color = color, radius = 3.5f, center = pos)
            }
        }
    }
}

private fun resolvePathEffect(lineType: CadLineType?): PathEffect? {
    if (lineType == null || !lineType.isDashed) return null
    val name = lineType.name.uppercase()
    return when {
        name.contains("CENTER") -> PathEffect.dashPathEffect(floatArrayOf(28f, 8f, 6f, 8f))
        name.contains("DASHDOT") -> PathEffect.dashPathEffect(floatArrayOf(20f, 7f, 4f, 7f))
        else -> PathEffect.dashPathEffect(floatArrayOf(14f, 9f))
    }
}

private fun DrawScope.renderPaperViewport(
    vp: CadPaperViewport,
    modelEntities: List<CadEntity>,
    doc: CadDocument,
    globalVisibleLayers: Set<String>,
    paperCamera: CameraState,
    darkBackground: Boolean,
    textPaint: Paint,
    badgeTextPaint: Paint,
    badgeBgPaint: Paint
) {
    val pb = vp.paperBounds
    val tl = worldToScreen(Vec2(pb.minX, pb.maxY), paperCamera, size.width, size.height)
    val br = worldToScreen(Vec2(pb.maxX, pb.minY), paperCamera, size.width, size.height)
    val rectLeft = min(tl.x, br.x)
    val rectTop = min(tl.y, br.y)
    val rectRight = max(tl.x, br.x)
    val rectBottom = max(tl.y, br.y)
    val rectW = rectRight - rectLeft
    val rectH = rectBottom - rectTop

    if (rectW < 4f || rectH < 4f) return

    val vpColor = AciColorPalette.resolveColor(vp.colorIndex, null, darkBackground)

    if (vp.isOn && vp.modelViewHeight > 0.0) {
        val modelPpu = (rectH / vp.modelViewHeight)
        val vpCamera = CameraState(
            centerX = vp.modelCenter.x,
            centerY = vp.modelCenter.y,
            pixelsPerUnit = modelPpu
        )
        val vpCenterScreen = Offset((rectLeft + rectRight) * 0.5f, (rectTop + rectBottom) * 0.5f)
        val halfModelH = vp.modelViewHeight * 0.5
        val halfModelW = halfModelH * (rectW / max(1f, rectH))
        val modelBounds = BoundingBox(
            vp.modelCenter.x - halfModelW,
            vp.modelCenter.y - halfModelH,
            vp.modelCenter.x + halfModelW,
            vp.modelCenter.y + halfModelH
        )

        clipRect(rectLeft, rectTop, rectRight, rectBottom) {
            if (abs(vp.twistAngleDeg) > 0.05) {
                rotate(-vp.twistAngleDeg.toFloat(), pivot = vpCenterScreen) {
                    renderEntityList(
                        entities = modelEntities,
                        viewBounds = modelBounds,
                        doc = doc,
                        visibleLayers = globalVisibleLayers,
                        camera = vpCamera,
                        darkBackground = darkBackground,
                        highlightedEntityId = null,
                        textPaint = textPaint,
                        frozenOverride = vp.frozenLayers,
                        viewportCenterOffset = vpCenterScreen
                    )
                }
            } else {
                renderEntityList(
                    entities = modelEntities,
                    viewBounds = modelBounds,
                    doc = doc,
                    visibleLayers = globalVisibleLayers,
                    camera = vpCamera,
                    darkBackground = darkBackground,
                    highlightedEntityId = null,
                    textPaint = textPaint,
                    frozenOverride = vp.frozenLayers,
                    viewportCenterOffset = vpCenterScreen
                )
            }
        }
    }

    // Viewport frame border + scale tag
    drawRect(
        color = vpColor.copy(alpha = 0.85f),
        topLeft = Offset(rectLeft, rectTop),
        size = Size(rectW, rectH),
        style = Stroke(width = 2.4f)
    )
    if (rectW > 80f) {
        drawLabelPill(
            text = "视口#${vp.viewportId} ${vp.scaleRatioLabel}",
            center = Offset(rectLeft + 74f, rectTop + 20f),
            bgColor = Color(0xFF0F172A).copy(alpha = 0.85f),
            textColor = Color(0xFF38BDF8),
            textSizePx = 22f,
            badgeTextPaint = badgeTextPaint,
            badgeBgPaint = badgeBgPaint
        )
    }
}

private fun DrawScope.drawMeasurementMark(
    mark: MeasurementMark,
    camera: CameraState,
    unit: CadUnit,
    scaleFactor: Double,
    darkBackground: Boolean,
    badgeTextPaint: Paint,
    badgeBgPaint: Paint
) {
    val accentCyan = Color(0xFF38BDF8)
    val accentAmber = Color(0xFFF59E0B)
    val accentEmerald = Color(0xFF10B981)
    val pillBg = if (darkBackground) Color(0xE60F172A) else Color(0xE6FFFFFF)

    when (mark) {
        is MeasurementMark.Distance -> {
            val s = worldToScreen(mark.start, camera, size.width, size.height)
            val e = worldToScreen(mark.end, camera, size.width, size.height)
            drawLine(accentAmber, s, e, strokeWidth = 3.5f, cap = StrokeCap.Round)
            drawCircle(accentAmber, radius = 7f, center = s)
            drawCircle(accentAmber, radius = 7f, center = e)
            val label = MeasureMath.formatLength(mark.length, unit, scaleFactor)
            drawLabelPill(
                text = label,
                center = Offset((s.x + e.x) * 0.5f, (s.y + e.y) * 0.5f - 24f),
                bgColor = pillBg,
                textColor = accentAmber,
                textSizePx = 28f,
                badgeTextPaint = badgeTextPaint,
                badgeBgPaint = badgeBgPaint
            )
        }
        is MeasurementMark.Polyline -> {
            if (mark.points.size < 2) return
            val screenPts = mark.points.map { worldToScreen(it, camera, size.width, size.height) }
            val path = Path().apply {
                moveTo(screenPts.first().x, screenPts.first().y)
                for (i in 1 until screenPts.size) lineTo(screenPts[i].x, screenPts[i].y)
            }
            drawPath(path, accentCyan, style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            screenPts.forEach { drawCircle(accentCyan, radius = 6.5f, center = it) }
            val last = screenPts.last()
            drawLabelPill(
                text = "总长 ${MeasureMath.formatLength(mark.totalLength, unit, scaleFactor)}",
                center = Offset(last.x, last.y - 28f),
                bgColor = pillBg,
                textColor = accentCyan,
                textSizePx = 28f,
                badgeTextPaint = badgeTextPaint,
                badgeBgPaint = badgeBgPaint
            )
        }
        is MeasurementMark.Area -> {
            if (mark.isCircle && mark.circleCenter != null && mark.circleRadius != null) {
                val c = worldToScreen(mark.circleCenter, camera, size.width, size.height)
                val r = (mark.circleRadius * camera.pixelsPerUnit).toFloat()
                drawCircle(accentEmerald.copy(alpha = 0.22f), radius = r, center = c)
                drawCircle(accentEmerald, radius = r, center = c, style = Stroke(width = 3.5f))
                drawLabelPill(
                    text = "面积 ${MeasureMath.formatArea(mark.area, unit, scaleFactor)}",
                    center = c,
                    bgColor = pillBg,
                    textColor = accentEmerald,
                    textSizePx = 28f,
                    badgeTextPaint = badgeTextPaint,
                    badgeBgPaint = badgeBgPaint
                )
            } else if (mark.points.size >= 3) {
                val screenPts = mark.points.map { worldToScreen(it, camera, size.width, size.height) }
                val path = Path().apply {
                    moveTo(screenPts.first().x, screenPts.first().y)
                    for (i in 1 until screenPts.size) lineTo(screenPts[i].x, screenPts[i].y)
                    close()
                }
                drawPath(path, accentEmerald.copy(alpha = 0.22f))
                drawPath(path, accentEmerald, style = Stroke(width = 3.5f, join = StrokeJoin.Round))
                screenPts.forEach { drawCircle(accentEmerald, radius = 6f, center = it) }
                val centroid = Offset(
                    screenPts.map { it.x }.average().toFloat(),
                    screenPts.map { it.y }.average().toFloat()
                )
                drawLabelPill(
                    text = "面积 ${MeasureMath.formatArea(mark.area, unit, scaleFactor)}",
                    center = centroid,
                    bgColor = pillBg,
                    textColor = accentEmerald,
                    textSizePx = 28f,
                    badgeTextPaint = badgeTextPaint,
                    badgeBgPaint = badgeBgPaint
                )
            }
        }
        is MeasurementMark.Angle -> {
            val a1 = worldToScreen(mark.arm1, camera, size.width, size.height)
            val v = worldToScreen(mark.vertex, camera, size.width, size.height)
            val a2 = worldToScreen(mark.arm2, camera, size.width, size.height)
            val purple = Color(0xFFC084FC)
            drawLine(purple, v, a1, strokeWidth = 3.2f)
            drawLine(purple, v, a2, strokeWidth = 3.2f)
            drawCircle(purple, radius = 7f, center = v)
            drawLabelPill(
                text = "${MeasureMath.formatNumber(mark.angleDeg)}°",
                center = Offset(v.x, v.y - 32f),
                bgColor = pillBg,
                textColor = purple,
                textSizePx = 28f,
                badgeTextPaint = badgeTextPaint,
                badgeBgPaint = badgeBgPaint
            )
        }
        is MeasurementMark.PointOrRadius -> {
            val pt = worldToScreen(mark.point, camera, size.width, size.height)
            val sky = Color(0xFF38BDF8)
            if (mark.circleCenter != null && mark.circleRadius != null) {
                val c = worldToScreen(mark.circleCenter, camera, size.width, size.height)
                val rPx = (mark.circleRadius * camera.pixelsPerUnit).toFloat()
                drawCircle(sky, radius = rPx, center = c, style = Stroke(width = 3.5f))
                drawLine(sky, c, pt, strokeWidth = 2.5f)
                drawCircle(sky, radius = 7f, center = c)
                drawLabelPill(
                    text = "R=${MeasureMath.formatCompactLength(mark.circleRadius, unit, scaleFactor)}  Ø=${MeasureMath.formatCompactLength(mark.circleRadius * 2, unit, scaleFactor)}",
                    center = Offset(c.x, c.y - 30f),
                    bgColor = pillBg,
                    textColor = sky,
                    textSizePx = 26f,
                    badgeTextPaint = badgeTextPaint,
                    badgeBgPaint = badgeBgPaint
                )
            } else {
                drawCircle(sky, radius = 7f, center = pt)
                drawLabelPill(
                    text = "X:${MeasureMath.formatNumber(mark.point.x)} Y:${MeasureMath.formatNumber(mark.point.y)}",
                    center = Offset(pt.x, pt.y - 30f),
                    bgColor = pillBg,
                    textColor = sky,
                    textSizePx = 25f,
                    badgeTextPaint = badgeTextPaint,
                    badgeBgPaint = badgeBgPaint
                )
            }
        }
    }
}

private fun DrawScope.drawDraftMeasurement(
    toolMode: CadToolMode,
    draftPoints: List<Vec2>,
    loupeState: LoupeState,
    camera: CameraState,
    unit: CadUnit,
    scaleFactor: Double,
    darkBackground: Boolean,
    badgeTextPaint: Paint,
    badgeBgPaint: Paint
) {
    if (draftPoints.isEmpty()) return
    val previewPoints = if (loupeState.isActive && loupeState.snapResult != null) {
        draftPoints + loupeState.snapResult.point
    } else {
        draftPoints
    }
    val screenPts = previewPoints.map { worldToScreen(it, camera, size.width, size.height) }
    val draftColor = when (toolMode) {
        CadToolMode.MEASURE_AREA -> Color(0xFF10B981)
        CadToolMode.MEASURE_DISTANCE -> Color(0xFFF59E0B)
        else -> Color(0xFF38BDF8)
    }
    val pillBg = if (darkBackground) Color(0xE60F172A) else Color(0xE6FFFFFF)

    if (screenPts.size >= 2) {
        val path = Path().apply {
            moveTo(screenPts.first().x, screenPts.first().y)
            for (i in 1 until screenPts.size) lineTo(screenPts[i].x, screenPts[i].y)
            if (toolMode == CadToolMode.MEASURE_AREA && screenPts.size >= 3) close()
        }
        if (toolMode == CadToolMode.MEASURE_AREA && screenPts.size >= 3) {
            drawPath(path, draftColor.copy(alpha = 0.18f))
        }
        drawPath(
            path,
            draftColor,
            style = Stroke(width = 3.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
        )

        val liveSeg = previewPoints[previewPoints.lastIndex - 1].distanceTo(previewPoints.last())
        val midScreen = Offset(
            (screenPts[screenPts.lastIndex - 1].x + screenPts.last().x) * 0.5f,
            (screenPts[screenPts.lastIndex - 1].y + screenPts.last().y) * 0.5f - 24f
        )
        drawLabelPill(
            text = MeasureMath.formatCompactLength(liveSeg, unit, scaleFactor),
            center = midScreen,
            bgColor = pillBg,
            textColor = draftColor,
            textSizePx = 26f,
            badgeTextPaint = badgeTextPaint,
            badgeBgPaint = badgeBgPaint
        )
    }

    screenPts.forEachIndexed { idx, pt ->
        drawCircle(draftColor, radius = if (idx < draftPoints.size) 7f else 5f, center = pt)
    }
}

private fun DrawScope.drawSnapGlyphAndLoupe(
    loupe: LoupeState,
    camera: CameraState,
    doc: CadDocument,
    entities: List<CadEntity>,
    visibleLayers: Set<String>,
    darkBackground: Boolean,
    bgColor: Color,
    textPaint: Paint,
    badgeTextPaint: Paint,
    badgeBgPaint: Paint
) {
    val snap = loupe.snapResult ?: return
    val snapScreen = worldToScreen(snap.point, camera, size.width, size.height)
    val snapColor = snapColorFor(snap.type)

    // Draw snap marker on main canvas
    drawSnapMarker(snapScreen, snap.type, snapColor, sizePx = 15f)

    // Floating Magnifier Loupe positioned cleanly away from finger
    val loupeRadius = 118f
    val loupeCenterX = if (loupe.fingerScreenX < size.width * 0.5f) {
        (loupe.fingerScreenX + 150f).coerceAtMost(size.width - loupeRadius - 20f)
    } else {
        (loupe.fingerScreenX - 150f).coerceAtLeast(loupeRadius + 20f)
    }
    val loupeCenterY = (loupe.fingerScreenY - 210f).coerceAtLeast(loupeRadius + 130f)
    val loupeCenter = Offset(loupeCenterX, loupeCenterY)

    // Zoomed camera centered at the snapped/cursor point
    val zoomFactor = 2.6
    val loupeCamera = CameraState(
        centerX = snap.point.x,
        centerY = snap.point.y,
        pixelsPerUnit = camera.pixelsPerUnit * zoomFactor
    )
    val halfW = loupeRadius / loupeCamera.pixelsPerUnit
    val loupeBounds = BoundingBox(
        snap.point.x - halfW,
        snap.point.y - halfW,
        snap.point.x + halfW,
        snap.point.y + halfW
    )

    val clipCircle = Path().apply {
        addOval(
            Rect(
                loupeCenter.x - loupeRadius,
                loupeCenter.y - loupeRadius,
                loupeCenter.x + loupeRadius,
                loupeCenter.y + loupeRadius
            )
        )
    }

    drawContext.canvas.save()
    drawContext.canvas.clipPath(clipCircle)
    drawCircle(color = bgColor, radius = loupeRadius, center = loupeCenter)

    // Render CAD geometry inside the magnifier
    renderEntityList(
        entities = entities,
        viewBounds = loupeBounds,
        doc = doc,
        visibleLayers = visibleLayers,
        camera = loupeCamera,
        darkBackground = darkBackground,
        highlightedEntityId = null,
        textPaint = textPaint,
        viewportCenterOffset = loupeCenter
    )

    // Crosshair inside magnifier
    val chColor = Color(0xFF94A3B8).copy(alpha = 0.7f)
    drawLine(chColor, Offset(loupeCenter.x - loupeRadius, loupeCenter.y), Offset(loupeCenter.x + loupeRadius, loupeCenter.y), 1.5f)
    drawLine(chColor, Offset(loupeCenter.x, loupeCenter.y - loupeRadius), Offset(loupeCenter.x, loupeCenter.y + loupeRadius), 1.5f)
    drawSnapMarker(loupeCenter, snap.type, snapColor, sizePx = 16f)
    drawContext.canvas.restore()

    // Loupe rim & snap type badge
    drawCircle(
        color = snapColor,
        radius = loupeRadius,
        center = loupeCenter,
        style = Stroke(width = 4f)
    )
    drawLabelPill(
        text = snap.type.label,
        center = Offset(loupeCenter.x, loupeCenter.y + loupeRadius - 24f),
        bgColor = Color(0xE60F172A),
        textColor = snapColor,
        textSizePx = 22f,
        badgeTextPaint = badgeTextPaint,
        badgeBgPaint = badgeBgPaint
    )
}

private fun snapColorFor(type: SnapType): Color = when (type) {
    SnapType.ENDPOINT -> Color(0xFF22C55E)      // Green square
    SnapType.INTERSECTION -> Color(0xFFF43F5E)  // Rose X
    SnapType.CENTER -> Color(0xFF38BDF8)        // Cyan circle
    SnapType.MIDPOINT -> Color(0xFFF59E0B)      // Amber triangle
    SnapType.PERPENDICULAR -> Color(0xFFA855F7) // Purple right-angle
    SnapType.NEAREST -> Color(0xFF34D399)       // Emerald hourglass
    SnapType.NONE -> Color(0xFF94A3B8)
}

private fun DrawScope.drawSnapMarker(center: Offset, type: SnapType, color: Color, sizePx: Float) {
    val stroke = Stroke(width = 3.2f)
    when (type) {
        SnapType.ENDPOINT -> {
            drawRect(
                color = color,
                topLeft = Offset(center.x - sizePx, center.y - sizePx),
                size = Size(sizePx * 2f, sizePx * 2f),
                style = stroke
            )
        }
        SnapType.MIDPOINT -> {
            val path = Path().apply {
                moveTo(center.x, center.y - sizePx)
                lineTo(center.x + sizePx, center.y + sizePx)
                lineTo(center.x - sizePx, center.y + sizePx)
                close()
            }
            drawPath(path, color, style = stroke)
        }
        SnapType.INTERSECTION -> {
            drawLine(color, Offset(center.x - sizePx, center.y - sizePx), Offset(center.x + sizePx, center.y + sizePx), strokeWidth = 3.4f)
            drawLine(color, Offset(center.x + sizePx, center.y - sizePx), Offset(center.x - sizePx, center.y + sizePx), strokeWidth = 3.4f)
        }
        SnapType.CENTER -> {
            drawCircle(color, radius = sizePx, center = center, style = stroke)
            drawCircle(color, radius = 3.5f, center = center)
        }
        SnapType.PERPENDICULAR -> {
            val path = Path().apply {
                moveTo(center.x - sizePx, center.y - sizePx)
                lineTo(center.x - sizePx, center.y + sizePx)
                lineTo(center.x + sizePx, center.y + sizePx)
            }
            drawPath(path, color, style = stroke)
            drawRect(color, topLeft = Offset(center.x - sizePx, center.y), size = Size(sizePx, sizePx), style = stroke)
        }
        SnapType.NEAREST -> {
            val path = Path().apply {
                moveTo(center.x - sizePx, center.y - sizePx)
                lineTo(center.x + sizePx, center.y - sizePx)
                lineTo(center.x - sizePx, center.y + sizePx)
                lineTo(center.x + sizePx, center.y + sizePx)
                close()
            }
            drawPath(path, color, style = stroke)
        }
        SnapType.NONE -> {
            drawCircle(color, radius = 5f, center = center)
        }
    }
}

private fun DrawScope.drawLabelPill(
    text: String,
    center: Offset,
    bgColor: Color,
    textColor: Color,
    textSizePx: Float,
    badgeTextPaint: Paint,
    badgeBgPaint: Paint
) {
    badgeTextPaint.textSize = textSizePx
    badgeTextPaint.color = textColor.toArgb()
    badgeBgPaint.color = bgColor.toArgb()
    val textW = badgeTextPaint.measureText(text)
    val padX = 16f
    val padY = 10f
    val fm = badgeTextPaint.fontMetrics
    val boxH = (fm.descent - fm.ascent) + padY * 2f
    val boxW = textW + padX * 2f
    val left = center.x - boxW * 0.5f
    val top = center.y - boxH * 0.5f
    val canvas = drawContext.canvas.nativeCanvas
    canvas.drawRoundRect(left, top, left + boxW, top + boxH, 14f, 14f, badgeBgPaint)
    val baseline = center.y - (fm.ascent + fm.descent) * 0.5f
    canvas.drawText(text, center.x, baseline, badgeTextPaint)
}
