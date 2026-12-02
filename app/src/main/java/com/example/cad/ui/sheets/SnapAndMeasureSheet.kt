package com.example.cad.ui.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cad.geometry.MeasureMath
import com.example.cad.geometry.SnapConfig
import com.example.cad.model.CadUnit
import com.example.cad.ui.MeasurementMark

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SnapAndMeasureSheet(
    snapConfig: SnapConfig,
    displayUnit: CadUnit,
    scaleFactor: Double,
    measurements: List<MeasurementMark>,
    onUpdateSnap: ((SnapConfig) -> SnapConfig) -> Unit,
    onSelectUnit: (CadUnit) -> Unit,
    onOpenCalibration: () -> Unit,
    onToggleMeasurementVisibility: (Int) -> Unit,
    onDeleteMeasurement: (Int) -> Unit,
    onClearMeasurements: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.GpsFixed,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "捕捉设置与测量记录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = "对象捕捉设置（磁吸吸附）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(6.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterChip(
                    selected = snapConfig.endpoint,
                    onClick = { onUpdateSnap { it.copy(endpoint = !it.endpoint) } },
                    label = { Text("□ 端点") },
                    modifier = Modifier.testTag("snap_toggle_endpoint")
                )
                FilterChip(
                    selected = snapConfig.midpoint,
                    onClick = { onUpdateSnap { it.copy(midpoint = !it.midpoint) } },
                    label = { Text("△ 中点") },
                    modifier = Modifier.testTag("snap_toggle_midpoint")
                )
                FilterChip(
                    selected = snapConfig.intersection,
                    onClick = { onUpdateSnap { it.copy(intersection = !it.intersection) } },
                    label = { Text("✕ 交点") },
                    modifier = Modifier.testTag("snap_toggle_intersection")
                )
                FilterChip(
                    selected = snapConfig.center,
                    onClick = { onUpdateSnap { it.copy(center = !it.center) } },
                    label = { Text("○ 圆心") },
                    modifier = Modifier.testTag("snap_toggle_center")
                )
                FilterChip(
                    selected = snapConfig.perpendicular,
                    onClick = { onUpdateSnap { it.copy(perpendicular = !it.perpendicular) } },
                    label = { Text("∟ 垂足") },
                    modifier = Modifier.testTag("snap_toggle_perpendicular")
                )
                FilterChip(
                    selected = snapConfig.nearest,
                    onClick = { onUpdateSnap { it.copy(nearest = !it.nearest) } },
                    label = { Text("⧖ 线段最近点") },
                    modifier = Modifier.testTag("snap_toggle_nearest")
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "显示单位与比例 (×${MeasureMath.formatNumber(scaleFactor)})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                FilledTonalButton(
                    onClick = onOpenCalibration,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("open_calibration_btn")
                ) {
                    Icon(Icons.Default.Straighten, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("比例校准")
                }
            }

            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(CadUnit.MILLIMETERS, CadUnit.CENTIMETERS, CadUnit.METERS, CadUnit.INCHES).forEach { unit ->
                    FilterChip(
                        selected = displayUnit == unit,
                        onClick = { onSelectUnit(unit) },
                        label = { Text(unit.label) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "测量记录 (${measurements.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                if (measurements.isNotEmpty()) {
                    TextButton(
                        onClick = onClearMeasurements,
                        modifier = Modifier.testTag("clear_all_measurements_btn")
                    ) {
                        Text("全部清除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (measurements.isEmpty()) {
                Text(
                    text = "暂无测量标注。选择底部测距离、连续测或测面积工具，在图纸上拖动放大镜吸附端点或线段即可测量。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(measurements.reversed(), key = { it.id }) { mark ->
                        val (title, valueText) = describeMeasurement(mark, displayUnit, scaleFactor)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    Text(valueText, style = MaterialTheme.typography.titleSmall)
                                }
                                IconButton(onClick = { clipboard.setText(AnnotatedString(valueText)) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "复制数值")
                                }
                                IconButton(onClick = { onToggleMeasurementVisibility(mark.id) }) {
                                    Icon(
                                        imageVector = if (mark.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                        contentDescription = "显隐测量标记"
                                    )
                                }
                                IconButton(onClick = { onDeleteMeasurement(mark.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "删除测量记录")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun describeMeasurement(mark: MeasurementMark, unit: CadUnit, scale: Double): Pair<String, String> {
    return when (mark) {
        is MeasurementMark.Distance -> "距离 (${mark.spaceName})" to MeasureMath.formatLength(mark.length, unit, scale)
        is MeasurementMark.Polyline -> "连续折线 (${mark.points.size}点)" to MeasureMath.formatLength(mark.totalLength, unit, scale)
        is MeasurementMark.Area -> {
            val a = MeasureMath.formatArea(mark.area, unit, scale)
            val p = MeasureMath.formatLength(mark.perimeter, unit, scale)
            "面积测量" to "面积 $a · 周长 $p"
        }
        is MeasurementMark.Angle -> "角度测量" to "${MeasureMath.formatNumber(mark.angleDeg)}°"
        is MeasurementMark.PointOrRadius -> {
            if (mark.circleRadius != null) {
                "圆/圆弧半径" to "R=${MeasureMath.formatCompactLength(mark.circleRadius, unit, scale)}  Ø=${MeasureMath.formatCompactLength(mark.circleRadius * 2, unit, scale)}"
            } else {
                "点坐标" to "X=${MeasureMath.formatNumber(mark.point.x)}, Y=${MeasureMath.formatNumber(mark.point.y)}"
            }
        }
    }
}
