package com.example.cad.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.cad.model.CadDocument
import com.example.cad.parser.DxfParser
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.UUID

data class SampleDrawingInfo(
    val id: String,
    val assetPath: String,
    val title: String,
    val subtitle: String,
    val categoryTag: String
)

data class RecentDrawingRecord(
    val id: String,
    val fileName: String,
    val cachedPath: String,
    val openedAtMillis: Long,
    val fileSizeBytes: Long
)

class DrawingRepository(private val context: Context) {

    private val recentDir = File(context.filesDir, "recent_cad").apply { mkdirs() }
    private val historyFile = File(recentDir, "history.json")

    val sampleDrawings: List<SampleDrawingInfo> = listOf(
        SampleDrawingInfo(
            id = "sample_villa",
            assetPath = "samples/villa_floor_plan.dxf",
            title = "现代住宅一层建筑平面图",
            subtitle = "含9个专业图层 · 门窗家具块 · 模型视口与A2布局双视口",
            categoryTag = "建筑平面"
        ),
        SampleDrawingInfo(
            id = "sample_flange",
            assetPath = "samples/mechanical_flange.dxf",
            title = "法兰盘机械加工零件图",
            subtitle = "含中心线/剖面填充/公差标注 · 螺栓孔圆心捕捉示例",
            categoryTag = "机械零件"
        ),
        SampleDrawingInfo(
            id = "sample_site",
            assetPath = "samples/site_layout_survey.dxf",
            title = "市政用地与建筑总平面图",
            subtitle = "含闭合红线(米制) · 弧形道路 · 适合面积与连续测距",
            categoryTag = "总图测绘"
        )
    )

    fun loadSample(sample: SampleDrawingInfo): CadDocument {
        context.assets.open(sample.assetPath).use { stream ->
            return DxfParser.parse(stream, "${sample.title}.dxf", sample.id)
        }
    }

    fun loadFromUri(uri: Uri): CadDocument {
        val displayName = queryDisplayName(uri) ?: "drawing_${System.currentTimeMillis()}.dxf"
        val docId = UUID.randomUUID().toString()
        val cachedFile = File(recentDir, "${docId}_${sanitizeFileName(displayName)}")

        context.contentResolver.openInputStream(uri)?.use { input ->
            cachedFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("无法读取所选图纸文件")

        return try {
            FileInputStream(cachedFile).use { stream ->
                val doc = DxfParser.parse(stream, displayName, docId)
                saveRecentRecord(
                    RecentDrawingRecord(
                        id = docId,
                        fileName = displayName,
                        cachedPath = cachedFile.absolutePath,
                        openedAtMillis = System.currentTimeMillis(),
                        fileSizeBytes = cachedFile.length()
                    )
                )
                doc
            }
        } catch (t: Throwable) {
            cachedFile.delete()
            throw t
        }
    }

    fun loadRecent(record: RecentDrawingRecord): CadDocument {
        val file = File(record.cachedPath)
        if (!file.exists()) {
            removeRecentRecord(record.id)
            throw IllegalStateException("缓存图纸文件已不存在")
        }
        FileInputStream(file).use { stream ->
            return DxfParser.parse(stream, record.fileName, record.id)
        }
    }

    fun getRecentDrawings(): List<RecentDrawingRecord> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val path = obj.optString("cachedPath")
                    if (File(path).exists()) {
                        add(
                            RecentDrawingRecord(
                                id = obj.optString("id"),
                                fileName = obj.optString("fileName"),
                                cachedPath = path,
                                openedAtMillis = obj.optLong("openedAtMillis"),
                                fileSizeBytes = obj.optLong("fileSizeBytes")
                            )
                        )
                    }
                }
            }.sortedByDescending { it.openedAtMillis }
        }.getOrDefault(emptyList())
    }

    fun removeRecentRecord(id: String) {
        val current = getRecentDrawings().filterNot {
            val match = it.id == id
            if (match) File(it.cachedPath).delete()
            match
        }
        writeHistory(current)
    }

    private fun saveRecentRecord(record: RecentDrawingRecord) {
        val current = getRecentDrawings()
            .filterNot { it.fileName == record.fileName }
            .toMutableList()
        current.add(0, record)
        val trimmed = current.take(10)
        // Clean up dropped files
        if (current.size > 10) {
            current.drop(10).forEach { File(it.cachedPath).delete() }
        }
        writeHistory(trimmed)
    }

    private fun writeHistory(list: List<RecentDrawingRecord>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("fileName", r.fileName)
                    put("cachedPath", r.cachedPath)
                    put("openedAtMillis", r.openedAtMillis)
                    put("fileSizeBytes", r.fileSizeBytes)
                }
            )
        }
        historyFile.writeText(arr.toString())
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
    }
}
