package com.example.cad.parser

import com.example.cad.model.BoundingBox
import com.example.cad.model.CadBlock
import com.example.cad.model.CadDocument
import com.example.cad.model.CadEntity
import com.example.cad.model.CadLayer
import com.example.cad.model.CadLayout
import com.example.cad.model.CadLineType
import com.example.cad.model.CadNamedViewport
import com.example.cad.model.CadPaperViewport
import com.example.cad.model.CadUnit
import com.example.cad.model.RawBlockEntity
import com.example.cad.model.Vec2
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

class DwgUnsupportedException(val versionCode: String, val versionLabel: String) :
    Exception("检测到 DWG 二进制格式 ($versionLabel)")

class CadParseException(message: String) : Exception(message)

/**
 * Pure-Kotlin high-speed DXF ASCII parser supporting:
 * - HEADER ($INSUNITS, $ACADVER, $DWGCODEPAGE)
 * - TABLES (LTYPE, LAYER, VPORT)
 * - BLOCKS (recursive INSERT expansion + DIMENSION *D blocks + *Paper_Space blocks)
 * - ENTITIES (LINE, LWPOLYLINE with bulge, POLYLINE/VERTEX, CIRCLE, ARC, ELLIPSE, SPLINE,
 *   TEXT, MTEXT, DIMENSION, INSERT, HATCH, SOLID, 3DFACE, POINT, VIEWPORT)
 * - OBJECTS (LAYOUT definitions)
 */
object DxfParser {

    fun parse(inputStream: InputStream, fileName: String, docId: String): CadDocument {
        val rawBytes = inputStream.readBytes()
        if (rawBytes.isEmpty()) {
            throw CadParseException("文件为空，无法解析 CAD 图纸")
        }

        // Check binary DWG signature ("AC10xx")
        if (rawBytes.size >= 6) {
            val sig = String(rawBytes, 0, 6, Charsets.US_ASCII)
            if (sig.startsWith("AC10") && !isLikelyAsciiDxf(rawBytes)) {
                val versionName = when (sig) {
                    "AC1012" -> "AutoCAD R13"
                    "AC1014" -> "AutoCAD R14"
                    "AC1015" -> "AutoCAD 2000/2002"
                    "AC1018" -> "AutoCAD 2004/2006"
                    "AC1021" -> "AutoCAD 2007/2009"
                    "AC1024" -> "AutoCAD 2010/2012"
                    "AC1027" -> "AutoCAD 2013/2017"
                    "AC1032" -> "AutoCAD 2018-2025"
                    else -> "AutoCAD DWG ($sig)"
                }
                throw DwgUnsupportedException(sig, versionName)
            }
        }

        // Detect charset (UTF-8 vs GB18030 for Chinese CAD drawings exported with ANSI_936)
        val charset = detectCharset(rawBytes)
        val reader = BufferedReader(InputStreamReader(ByteArrayInputStream(rawBytes), charset))

        return parsePairs(reader, fileName, docId)
    }

    private fun isLikelyAsciiDxf(bytes: ByteArray): Boolean {
        val sampleLen = min(bytes.size, 256)
        var nonPrintable = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return false
            if (b < 9 || (b in 14..31)) nonPrintable++
        }
        return nonPrintable < 4
    }

    private fun detectCharset(bytes: ByteArray): Charset {
        val asciiHeader = String(bytes, 0, min(bytes.size, 4096), Charsets.ISO_8859_1)
        val hasGbkCodepage = asciiHeader.contains("ANSI_936", ignoreCase = true) ||
            asciiHeader.contains("GB2312", ignoreCase = true) ||
            asciiHeader.contains("GBK", ignoreCase = true)
        if (hasGbkCodepage) {
            return runCatching { Charset.forName("GB18030") }.getOrDefault(Charsets.UTF_8)
        }
        // Validate UTF-8 quickly
        if (isValidUtf8(bytes, min(bytes.size, 65536))) {
            return Charsets.UTF_8
        }
        return runCatching { Charset.forName("GB18030") }.getOrDefault(Charsets.UTF_8)
    }

    private fun isValidUtf8(bytes: ByteArray, len: Int): Boolean {
        var i = 0
        while (i < len) {
            val b = bytes[i].toInt() and 0xFF
            if (b <= 0x7F) {
                i++
            } else if (b in 0xC2..0xDF) {
                if (i + 1 >= len) return true
                if ((bytes[i + 1].toInt() and 0xC0) != 0x80) return false
                i += 2
            } else if (b in 0xE0..0xEF) {
                if (i + 2 >= len) return true
                if ((bytes[i + 1].toInt() and 0xC0) != 0x80 || (bytes[i + 2].toInt() and 0xC0) != 0x80) return false
                i += 3
            } else if (b in 0xF0..0xF4) {
                if (i + 3 >= len) return true
                if ((bytes[i + 1].toInt() and 0xC0) != 0x80 ||
                    (bytes[i + 2].toInt() and 0xC0) != 0x80 ||
                    (bytes[i + 3].toInt() and 0xC0) != 0x80
                ) return false
                i += 4
            } else {
                return false
            }
        }
        return true
    }

    private class PairReader(private val reader: BufferedReader) {
        var code: Int = -1
        var value: String = ""
        private var hasPeeked = false

        fun next(): Boolean {
            if (hasPeeked) {
                hasPeeked = false
                return true
            }
            val codeLine = reader.readLine() ?: return false
            val valLine = reader.readLine() ?: return false
            code = codeLine.trim().toIntOrNull() ?: -1
            value = valLine.trimEnd('\r', '\n')
            return true
        }

        fun pushBack() {
            hasPeeked = true
        }
    }

    private fun parsePairs(bufferedReader: BufferedReader, fileName: String, docId: String): CadDocument {
        val pr = PairReader(bufferedReader)

        var acadVer = "DXF"
        var insUnitsCode = 4 // default mm
        val lineTypes = linkedMapOf<String, CadLineType>()
        val layers = linkedMapOf<String, CadLayer>()
        val namedViewports = mutableListOf<CadNamedViewport>()
        val blocks = linkedMapOf<String, CadBlock>()
        val blockHandleToLayout = mutableMapOf<String, String>()
        val layoutTabOrders = mutableMapOf<String, Int>()
        val paperViewports = mutableListOf<CadPaperViewport>()
        val entitiesBySpace = linkedMapOf<String, MutableList<CadEntity>>()
        entitiesBySpace[CadDocument.MODEL_SPACE] = mutableListOf()

        var nextEntityId = 1

        // Default layer "0"
        layers["0"] = CadLayer(name = "0", colorIndex = 7, isOn = true)
        lineTypes["CONTINUOUS"] = CadLineType("CONTINUOUS", "Solid line", emptyList())

        var currentSection = ""

        while (pr.next()) {
            if (pr.code == 0 && pr.value.trim() == "SECTION") {
                if (!pr.next()) break
                if (pr.code == 2) {
                    currentSection = pr.value.trim().uppercase()
                    when (currentSection) {
                        "HEADER" -> {
                            val headerRes = parseHeader(pr)
                            acadVer = headerRes.first
                            insUnitsCode = headerRes.second
                        }
                        "TABLES" -> parseTables(pr, lineTypes, layers, namedViewports)
                        "BLOCKS" -> parseBlocks(pr, blocks)
                        "ENTITIES" -> {
                            parseEntitiesSection(
                                pr = pr,
                                blocks = blocks,
                                layers = layers,
                                paperViewports = paperViewports,
                                entitiesBySpace = entitiesBySpace,
                                nextIdProvider = { nextEntityId++ }
                            )
                        }
                        "OBJECTS" -> parseObjects(pr, layoutTabOrders, blockHandleToLayout)
                        else -> skipSection(pr)
                    }
                }
            }
        }

        // Also extract entities from *Paper_Space* blocks if any were stored in BLOCKS instead of ENTITIES
        blocks.values.forEach { block ->
            if (block.name.startsWith("*Paper_Space", ignoreCase = true) && block.rawEntities.isNotEmpty()) {
                val spaceName = if (block.name.equals("*Paper_Space", ignoreCase = true)) {
                    "布局1"
                } else {
                    "布局${block.name.removePrefix("*Paper_Space").ifEmpty { "1" }}"
                }
                val targetList = entitiesBySpace.getOrPut(spaceName) { mutableListOf() }
                if (targetList.isEmpty()) {
                    for (raw in block.rawEntities) {
                        if (raw.type == "VIEWPORT") {
                            extractPaperViewport(raw.values, spaceName)?.let { vp ->
                                if (vp.viewportId != 1) paperViewports.add(vp)
                            }
                        } else {
                            convertRawEntity(
                                raw = raw,
                                spaceName = spaceName,
                                parentLayer = "0",
                                parentColor = 7,
                                parentTrueColor = null,
                                blocks = blocks,
                                depth = 0,
                                nextIdProvider = { nextEntityId++ }
                            ).forEach { targetList.add(it) }
                        }
                    }
                }
            }
        }

        // Compute entity counts per layer & ensure every referenced layer exists
        val layerCounts = mutableMapOf<String, Int>()
        entitiesBySpace.values.flatten().forEach { entity ->
            val ln = entity.layerName.ifBlank { "0" }
            layerCounts[ln] = (layerCounts[ln] ?: 0) + 1
            if (!layers.containsKey(ln)) {
                layers[ln] = CadLayer(name = ln, colorIndex = 7, isOn = true)
            }
        }
        val finalLayers = layers.mapValues { (name, layer) ->
            layer.copy(entityCount = layerCounts[name] ?: 0)
        }

        // Compute model extents & layout list
        val modelEntities = entitiesBySpace[CadDocument.MODEL_SPACE].orEmpty()
        var modelExtents = BoundingBox.EMPTY
        for (e in modelEntities) {
            modelExtents = modelExtents.merge(e.bounds)
        }
        if (!modelExtents.isValid) {
            modelExtents = BoundingBox(0.0, 0.0, 1000.0, 1000.0)
        }

        val layouts = mutableListOf<CadLayout>()
        layouts.add(
            CadLayout(
                name = CadDocument.MODEL_SPACE,
                isModelSpace = true,
                tabOrder = 0,
                extents = modelExtents
            )
        )

        val paperSpaceNames = (entitiesBySpace.keys - CadDocument.MODEL_SPACE) +
            paperViewports.map { it.layoutName }
        paperSpaceNames.distinct().forEachIndexed { idx, spaceName ->
            val spaceEntities = entitiesBySpace[spaceName].orEmpty()
            var ext = BoundingBox.EMPTY
            for (e in spaceEntities) ext = ext.merge(e.bounds)
            for (vp in paperViewports) {
                if (vp.layoutName == spaceName) ext = ext.merge(vp.paperBounds)
            }
            if (!ext.isValid) ext = BoundingBox(0.0, 0.0, 420.0, 297.0)
            layouts.add(
                CadLayout(
                    name = spaceName,
                    isModelSpace = false,
                    tabOrder = layoutTabOrders[spaceName] ?: (idx + 1),
                    extents = ext
                )
            )
        }
        layouts.sortWith(compareBy<CadLayout> { !it.isModelSpace }.thenBy { it.tabOrder }.thenBy { it.name })

        // Ensure default *Active viewport exists if VPORT table had none
        if (namedViewports.isEmpty() && modelExtents.isValid) {
            namedViewports.add(
                CadNamedViewport(
                    name = "*ACTIVE",
                    center = modelExtents.center,
                    viewHeight = max(10.0, modelExtents.height * 1.1),
                    aspectRatio = max(0.5, modelExtents.width / max(1.0, modelExtents.height))
                )
            )
        }

        val totalCount = entitiesBySpace.values.sumOf { it.size }
        if (totalCount == 0 && paperViewports.isEmpty()) {
            throw CadParseException("未在图纸中解析到可显示的矢量图元")
        }

        val formatLabel = when (acadVer) {
            "AC1009" -> "DXF R12"
            "AC1012" -> "DXF R13"
            "AC1014" -> "DXF R14"
            "AC1015" -> "DXF 2000"
            "AC1018" -> "DXF 2004"
            "AC1021" -> "DXF 2007"
            "AC1024" -> "DXF 2010"
            "AC1027" -> "DXF 2013"
            "AC1032" -> "DXF 2018+"
            else -> "ASCII DXF"
        }

        return CadDocument(
            id = docId,
            fileName = fileName,
            formatVersion = formatLabel,
            defaultUnit = CadUnit.fromDxfInsUnits(insUnitsCode),
            layers = finalLayers,
            lineTypes = lineTypes,
            layouts = layouts,
            namedViewports = namedViewports,
            paperViewports = paperViewports,
            entitiesBySpace = entitiesBySpace,
            modelExtents = modelExtents,
            totalEntityCount = totalCount
        )
    }

    private fun skipSection(pr: PairReader) {
        while (pr.next()) {
            if (pr.code == 0 && pr.value.trim() == "ENDSEC") return
        }
    }

    private fun parseHeader(pr: PairReader): Pair<String, Int> {
        var acadVer = "DXF"
        var insUnits = 4
        var currentVar = ""
        while (pr.next()) {
            if (pr.code == 0 && pr.value.trim() == "ENDSEC") break
            if (pr.code == 9) {
                currentVar = pr.value.trim().uppercase()
            } else {
                when (currentVar) {
                    "\$ACADVER" -> if (pr.code == 1) acadVer = pr.value.trim()
                    "\$INSUNITS" -> if (pr.code == 70) insUnits = pr.value.trim().toIntOrNull() ?: insUnits
                }
            }
        }
        return acadVer to insUnits
    }

    private fun parseTables(
        pr: PairReader,
        lineTypes: MutableMap<String, CadLineType>,
        layers: MutableMap<String, CadLayer>,
        namedViewports: MutableList<CadNamedViewport>
    ) {
        var activeTable = ""
        while (pr.next()) {
            if (pr.code == 0) {
                val tag = pr.value.trim().uppercase()
                when (tag) {
                    "ENDSEC" -> return
                    "TABLE" -> {
                        if (pr.next() && pr.code == 2) {
                            activeTable = pr.value.trim().uppercase()
                        }
                    }
                    "ENDTAB" -> activeTable = ""
                    "LTYPE" -> if (activeTable == "LTYPE") parseLTypeEntry(pr, lineTypes)
                    "LAYER" -> if (activeTable == "LAYER") parseLayerEntry(pr, layers)
                    "VPORT" -> if (activeTable == "VPORT") parseVPortEntry(pr, namedViewports)
                }
            }
        }
    }

    private fun parseLTypeEntry(pr: PairReader, lineTypes: MutableMap<String, CadLineType>) {
        var name = ""
        var desc = ""
        val pattern = mutableListOf<Double>()
        while (pr.next()) {
            if (pr.code == 0) {
                pr.pushBack()
                break
            }
            when (pr.code) {
                2 -> name = pr.value.trim()
                3 -> desc = pr.value.trim()
                49 -> pr.value.trim().toDoubleOrNull()?.let { pattern.add(it) }
            }
        }
        if (name.isNotBlank()) {
            lineTypes[name.uppercase()] = CadLineType(name, desc, pattern)
        }
    }

    private fun parseLayerEntry(pr: PairReader, layers: MutableMap<String, CadLayer>) {
        var name = ""
        var colorIndex = 7
        var trueColor: Int? = null
        var lineType = "CONTINUOUS"
        var flags = 0
        var plotFlag = 1
        while (pr.next()) {
            if (pr.code == 0) {
                pr.pushBack()
                break
            }
            when (pr.code) {
                2 -> name = pr.value.trim()
                62 -> colorIndex = pr.value.trim().toIntOrNull() ?: 7
                420 -> trueColor = pr.value.trim().toIntOrNull()
                6 -> lineType = pr.value.trim().ifBlank { "CONTINUOUS" }
                70 -> flags = pr.value.trim().toIntOrNull() ?: 0
                290 -> plotFlag = pr.value.trim().toIntOrNull() ?: 1
            }
        }
        if (name.isNotBlank()) {
            val isOn = colorIndex >= 0
            val isFrozen = (flags and 1) != 0
            val isLocked = (flags and 4) != 0
            layers[name] = CadLayer(
                name = name,
                colorIndex = abs(colorIndex),
                trueColor = trueColor,
                lineTypeName = lineType,
                isOn = isOn,
                isFrozen = isFrozen,
                isLocked = isLocked
            )
        }
    }

    private fun parseVPortEntry(pr: PairReader, viewports: MutableList<CadNamedViewport>) {
        var name = ""
        var cx = 0.0
        var cy = 0.0
        var llx = 0.0
        var lly = 0.0
        var urx = 1.0
        var ury = 1.0
        var viewHeight = 100.0
        var aspectRatio = 1.5
        var twistAngle = 0.0
        while (pr.next()) {
            if (pr.code == 0) {
                pr.pushBack()
                break
            }
            when (pr.code) {
                2 -> name = pr.value.trim()
                10 -> llx = pr.value.trim().toDoubleOrNull() ?: 0.0
                20 -> lly = pr.value.trim().toDoubleOrNull() ?: 0.0
                11 -> urx = pr.value.trim().toDoubleOrNull() ?: 1.0
                21 -> ury = pr.value.trim().toDoubleOrNull() ?: 1.0
                12 -> cx = pr.value.trim().toDoubleOrNull() ?: 0.0
                22 -> cy = pr.value.trim().toDoubleOrNull() ?: 0.0
                40 -> viewHeight = pr.value.trim().toDoubleOrNull() ?: 100.0
                41 -> aspectRatio = pr.value.trim().toDoubleOrNull() ?: 1.5
                51 -> twistAngle = pr.value.trim().toDoubleOrNull() ?: 0.0
            }
        }
        if (name.isNotBlank() && viewHeight > 0.0) {
            viewports.add(
                CadNamedViewport(
                    name = name,
                    center = Vec2(cx, cy),
                    viewHeight = viewHeight,
                    aspectRatio = aspectRatio,
                    lowerLeftNorm = Vec2(llx, lly),
                    upperRightNorm = Vec2(urx, ury),
                    twistAngleDeg = twistAngle
                )
            )
        }
    }

    private fun parseBlocks(pr: PairReader, blocks: MutableMap<String, CadBlock>) {
        while (pr.next()) {
            if (pr.code == 0) {
                val tag = pr.value.trim().uppercase()
                if (tag == "ENDSEC") return
                if (tag == "BLOCK") {
                    var blockName = ""
                    var baseX = 0.0
                    var baseY = 0.0
                    val rawEntities = mutableListOf<RawBlockEntity>()
                    while (pr.next()) {
                        if (pr.code == 0) {
                            pr.pushBack()
                            break
                        }
                        when (pr.code) {
                            2 -> blockName = pr.value.trim()
                            10 -> baseX = pr.value.trim().toDoubleOrNull() ?: 0.0
                            20 -> baseY = pr.value.trim().toDoubleOrNull() ?: 0.0
                        }
                    }
                    // Read entities inside BLOCK until ENDBLK
                    while (pr.next()) {
                        if (pr.code == 0) {
                            val entityType = pr.value.trim().uppercase()
                            if (entityType == "ENDBLK") {
                                // consume ENDBLK attributes
                                while (pr.next()) {
                                    if (pr.code == 0) {
                                        pr.pushBack()
                                        break
                                    }
                                }
                                break
                            }
                            if (entityType == "ENDSEC") {
                                pr.pushBack()
                                break
                            }
                            rawEntities.add(readRawEntity(pr, entityType))
                        }
                    }
                    if (blockName.isNotBlank()) {
                        blocks[blockName] = CadBlock(blockName, Vec2(baseX, baseY), rawEntities)
                    }
                }
            }
        }
    }

    private fun parseObjects(
        pr: PairReader,
        layoutTabOrders: MutableMap<String, Int>,
        blockHandleToLayout: MutableMap<String, String>
    ) {
        while (pr.next()) {
            if (pr.code == 0) {
                val tag = pr.value.trim().uppercase()
                if (tag == "ENDSEC") return
                if (tag == "LAYOUT") {
                    var name = ""
                    var tabOrder = 1
                    var blockHandle = ""
                    while (pr.next()) {
                        if (pr.code == 0) {
                            pr.pushBack()
                            break
                        }
                        when (pr.code) {
                            1 -> name = pr.value.trim()
                            71 -> tabOrder = pr.value.trim().toIntOrNull() ?: 1
                            330 -> blockHandle = pr.value.trim()
                        }
                    }
                    if (name.isNotBlank() && !name.equals("Model", ignoreCase = true)) {
                        layoutTabOrders[name] = tabOrder
                        if (blockHandle.isNotBlank()) {
                            blockHandleToLayout[blockHandle] = name
                        }
                    }
                }
            }
        }
    }

    private fun parseEntitiesSection(
        pr: PairReader,
        blocks: Map<String, CadBlock>,
        layers: Map<String, CadLayer>,
        paperViewports: MutableList<CadPaperViewport>,
        entitiesBySpace: MutableMap<String, MutableList<CadEntity>>,
        nextIdProvider: () -> Int
    ) {
        while (pr.next()) {
            if (pr.code == 0) {
                val entityType = pr.value.trim().uppercase()
                if (entityType == "ENDSEC") return

                if (entityType == "POLYLINE") {
                    val rawPoly = readClassicPolyline(pr)
                    val spaceName = resolveSpaceName(rawPoly.values)
                    val list = entitiesBySpace.getOrPut(spaceName) { mutableListOf() }
                    convertRawEntity(rawPoly, spaceName, "0", 7, null, blocks, 0, nextIdProvider)
                        .forEach { list.add(it) }
                } else {
                    val raw = readRawEntity(pr, entityType)
                    val spaceName = resolveSpaceName(raw.values)
                    if (entityType == "VIEWPORT") {
                        extractPaperViewport(raw.values, spaceName)?.let { vp ->
                            if (vp.viewportId != 1) {
                                paperViewports.add(vp)
                            }
                        }
                    } else {
                        val list = entitiesBySpace.getOrPut(spaceName) { mutableListOf() }
                        convertRawEntity(raw, spaceName, "0", 7, null, blocks, 0, nextIdProvider)
                            .forEach { list.add(it) }
                    }
                }
            }
        }
    }

    private fun resolveSpaceName(values: List<Pair<Int, String>>): String {
        var inPaperSpace = false
        var layoutName = ""
        for ((code, v) in values) {
            if (code == 67 && v.trim() == "1") inPaperSpace = true
            if (code == 410) layoutName = v.trim()
        }
        if (!inPaperSpace && (layoutName.isBlank() || layoutName.equals("Model", ignoreCase = true))) {
            return CadDocument.MODEL_SPACE
        }
        return layoutName.ifBlank { "布局1" }
    }

    private fun readRawEntity(pr: PairReader, type: String): RawBlockEntity {
        var layerName = "0"
        var colorIndex = 256 // BYLAYER
        var trueColor: Int? = null
        var lineType = "BYLAYER"
        var lineTypeScale = 1.0
        val values = mutableListOf<Pair<Int, String>>()

        while (pr.next()) {
            if (pr.code == 0) {
                pr.pushBack()
                break
            }
            when (pr.code) {
                8 -> layerName = pr.value.trim().ifBlank { "0" }
                62 -> colorIndex = pr.value.trim().toIntOrNull() ?: 256
                420 -> trueColor = pr.value.trim().toIntOrNull()
                6 -> lineType = pr.value.trim().ifBlank { "BYLAYER" }
                48 -> lineTypeScale = pr.value.trim().toDoubleOrNull() ?: 1.0
            }
            values.add(pr.code to pr.value)
        }
        return RawBlockEntity(type, layerName, colorIndex, trueColor, lineType, lineTypeScale, values)
    }

    private fun readClassicPolyline(pr: PairReader): RawBlockEntity {
        val header = readRawEntity(pr, "POLYLINE")
        val mergedValues = header.values.toMutableList()
        while (pr.next()) {
            if (pr.code == 0) {
                val sub = pr.value.trim().uppercase()
                if (sub == "SEQEND") {
                    while (pr.next()) {
                        if (pr.code == 0) {
                            pr.pushBack()
                            break
                        }
                    }
                    break
                } else if (sub == "VERTEX") {
                    var vx = 0.0
                    var vy = 0.0
                    var bulge = 0.0
                    while (pr.next()) {
                        if (pr.code == 0) {
                            pr.pushBack()
                            break
                        }
                        when (pr.code) {
                            10 -> vx = pr.value.trim().toDoubleOrNull() ?: 0.0
                            20 -> vy = pr.value.trim().toDoubleOrNull() ?: 0.0
                            42 -> bulge = pr.value.trim().toDoubleOrNull() ?: 0.0
                        }
                    }
                    mergedValues.add(10 to vx.toString())
                    mergedValues.add(20 to vy.toString())
                    if (bulge != 0.0) mergedValues.add(42 to bulge.toString())
                } else {
                    pr.pushBack()
                    break
                }
            }
        }
        return header.copy(type = "POLYLINE", values = mergedValues)
    }

    private fun extractPaperViewport(values: List<Pair<Int, String>>, spaceName: String): CadPaperViewport? {
        var cx = 0.0
        var cy = 0.0
        var width = 0.0
        var height = 0.0
        var modelCx = 0.0
        var modelCy = 0.0
        var viewHeight = 0.0
        var twistAngle = 0.0
        var vpId = 2
        var statusFlags = 1
        var colorIndex = 4
        val frozenLayers = mutableSetOf<String>()

        for ((code, v) in values) {
            when (code) {
                10 -> cx = v.trim().toDoubleOrNull() ?: cx
                20 -> cy = v.trim().toDoubleOrNull() ?: cy
                40 -> width = v.trim().toDoubleOrNull() ?: width
                41 -> height = v.trim().toDoubleOrNull() ?: height
                12 -> modelCx = v.trim().toDoubleOrNull() ?: modelCx
                22 -> modelCy = v.trim().toDoubleOrNull() ?: modelCy
                45 -> viewHeight = v.trim().toDoubleOrNull() ?: viewHeight
                51 -> twistAngle = v.trim().toDoubleOrNull() ?: twistAngle
                69 -> vpId = v.trim().toIntOrNull() ?: vpId
                90 -> statusFlags = v.trim().toIntOrNull() ?: statusFlags
                62 -> colorIndex = v.trim().toIntOrNull() ?: colorIndex
                341 -> if (v.isNotBlank()) frozenLayers.add(v.trim())
                // Some exporters store frozen layer names in 331 or XDATA 1003
                1003 -> if (v.isNotBlank() && !v.equals("ACAD", ignoreCase = true)) frozenLayers.add(v.trim())
            }
        }
        if (width <= 0.0 || height <= 0.0) return null
        if (viewHeight <= 0.0) viewHeight = height * 10.0

        return CadPaperViewport(
            viewportId = vpId,
            layoutName = spaceName,
            paperCenter = Vec2(cx, cy),
            paperWidth = width,
            paperHeight = height,
            modelCenter = Vec2(modelCx, modelCy),
            modelViewHeight = viewHeight,
            twistAngleDeg = twistAngle,
            isOn = (statusFlags and 0x20000) == 0,
            frozenLayers = frozenLayers,
            colorIndex = abs(colorIndex)
        )
    }

    private fun convertRawEntity(
        raw: RawBlockEntity,
        spaceName: String,
        parentLayer: String,
        parentColor: Int,
        parentTrueColor: Int?,
        blocks: Map<String, CadBlock>,
        depth: Int,
        nextIdProvider: () -> Int,
        transform: Transform2D = Transform2D.IDENTITY
    ): List<CadEntity> {
        val effectiveLayer = if (raw.layerName == "0" && parentLayer != "0") parentLayer else raw.layerName
        val effectiveColor = when (raw.colorIndex) {
            0 -> parentColor // BYBLOCK
            else -> raw.colorIndex
        }
        val effectiveTrueColor = raw.trueColor ?: if (raw.colorIndex == 0) parentTrueColor else null

        val v = raw.values
        return when (raw.type) {
            "LINE" -> {
                val p1 = transform.apply(Vec2(firstDouble(v, 10), firstDouble(v, 20)))
                val p2 = transform.apply(Vec2(firstDouble(v, 11), firstDouble(v, 21)))
                listOf(
                    CadEntity.Line(
                        id = nextIdProvider(),
                        layerName = effectiveLayer,
                        spaceName = spaceName,
                        colorIndex = effectiveColor,
                        trueColor = effectiveTrueColor,
                        lineTypeName = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        start = p1,
                        end = p2
                    )
                )
            }
            "LWPOLYLINE", "POLYLINE" -> {
                val (snapPts, bulges, isClosed) = extractPolylinePoints(v)
                if (snapPts.size < 2) return emptyList()
                val tessellated = tessellatePolylineWithBulges(snapPts, bulges, isClosed)
                listOf(
                    CadEntity.Polyline(
                        id = nextIdProvider(),
                        layerName = effectiveLayer,
                        spaceName = spaceName,
                        colorIndex = effectiveColor,
                        trueColor = effectiveTrueColor,
                        lineTypeName = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        vertices = tessellated.map { transform.apply(it) },
                        snapVertices = snapPts.map { transform.apply(it) },
                        isClosed = isClosed
                    )
                )
            }
            "CIRCLE" -> {
                val c = Vec2(firstDouble(v, 10), firstDouble(v, 20))
                val r = firstDouble(v, 40)
                if (r <= 0.0) return emptyList()
                if (transform.isUniformScale) {
                    listOf(
                        CadEntity.Circle(
                            id = nextIdProvider(),
                            layerName = effectiveLayer,
                            spaceName = spaceName,
                            colorIndex = effectiveColor,
                            trueColor = effectiveTrueColor,
                            lineTypeName = raw.lineTypeName,
                            lineTypeScale = raw.lineTypeScale,
                            center = transform.apply(c),
                            radius = r * abs(transform.scaleX)
                        )
                    )
                } else {
                    val pts = (0 until 48).map { i ->
                        val a = 2.0 * PI * i / 48.0
                        transform.apply(Vec2(c.x + r * cos(a), c.y + r * sin(a)))
                    }
                    listOf(
                        CadEntity.Ellipse(
                            id = nextIdProvider(),
                            layerName = effectiveLayer,
                            spaceName = spaceName,
                            colorIndex = effectiveColor,
                            trueColor = effectiveTrueColor,
                            lineTypeName = raw.lineTypeName,
                            lineTypeScale = raw.lineTypeScale,
                            sampledPoints = pts,
                            center = transform.apply(c),
                            isClosed = true
                        )
                    )
                }
            }
            "ARC" -> {
                val c = Vec2(firstDouble(v, 10), firstDouble(v, 20))
                val r = firstDouble(v, 40)
                if (r <= 0.0) return emptyList()
                val sa = firstDouble(v, 50)
                val ea = firstDouble(v, 51)
                if (transform.isUniformPositiveScale) {
                    listOf(
                        CadEntity.Arc(
                            id = nextIdProvider(),
                            layerName = effectiveLayer,
                            spaceName = spaceName,
                            colorIndex = effectiveColor,
                            trueColor = effectiveTrueColor,
                            lineTypeName = raw.lineTypeName,
                            lineTypeScale = raw.lineTypeScale,
                            center = transform.apply(c),
                            radius = r * transform.scaleX,
                            startAngleDeg = sa + transform.rotationDeg,
                            endAngleDeg = ea + transform.rotationDeg
                        )
                    )
                } else {
                    val pts = sampleArcPoints(c, r, sa, ea).map { transform.apply(it) }
                    listOf(
                        CadEntity.Polyline(
                            id = nextIdProvider(),
                            layerName = effectiveLayer,
                            spaceName = spaceName,
                            colorIndex = effectiveColor,
                            trueColor = effectiveTrueColor,
                            lineTypeName = raw.lineTypeName,
                            lineTypeScale = raw.lineTypeScale,
                            vertices = pts,
                            snapVertices = listOf(pts.first(), pts.last()),
                            isClosed = false
                        )
                    )
                }
            }
            "ELLIPSE" -> {
                val c = Vec2(firstDouble(v, 10), firstDouble(v, 20))
                val major = Vec2(firstDouble(v, 11), firstDouble(v, 21))
                val ratio = firstDouble(v, 40, 1.0)
                val startParam = firstDouble(v, 41, 0.0)
                val endParam = firstDouble(v, 42, 2.0 * PI)
                val pts = sampleEllipsePoints(c, major, ratio, startParam, endParam).map { transform.apply(it) }
                if (pts.size < 2) return emptyList()
                val closed = abs((endParam - startParam) - 2.0 * PI) < 1e-3
                listOf(
                    CadEntity.Ellipse(
                        id = nextIdProvider(),
                        layerName = effectiveLayer,
                        spaceName = spaceName,
                        colorIndex = effectiveColor,
                        trueColor = effectiveTrueColor,
                        lineTypeName = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        sampledPoints = pts,
                        center = transform.apply(c),
                        isClosed = closed
                    )
                )
            }
            "SPLINE" -> {
                val fitPts = mutableListOf<Vec2>()
                val ctrlPts = mutableListOf<Vec2>()
                var flags = 0
                var pendingX: Double? = null
                var pendingCode: Int? = null
                for ((code, valStr) in v) {
                    when (code) {
                        70 -> flags = valStr.trim().toIntOrNull() ?: flags
                        10, 11 -> {
                            pendingX = valStr.trim().toDoubleOrNull()
                            pendingCode = code
                        }
                        20 -> if (pendingCode == 10 && pendingX != null) {
                            ctrlPts.add(Vec2(pendingX!!, valStr.trim().toDoubleOrNull() ?: 0.0))
                            pendingX = null
                        }
                        21 -> if (pendingCode == 11 && pendingX != null) {
                            fitPts.add(Vec2(pendingX!!, valStr.trim().toDoubleOrNull() ?: 0.0))
                            pendingX = null
                        }
                    }
                }
                val basePts = if (fitPts.size >= 2) fitPts else ctrlPts
                if (basePts.size < 2) return emptyList()
                val isClosed = (flags and 1) != 0
                val sampled = sampleCatmullRom(basePts, isClosed).map { transform.apply(it) }
                listOf(
                    CadEntity.Spline(
                        id = nextIdProvider(),
                        layerName = effectiveLayer,
                        spaceName = spaceName,
                        colorIndex = effectiveColor,
                        trueColor = effectiveTrueColor,
                        lineTypeName = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        sampledPoints = sampled,
                        controlPoints = basePts.map { transform.apply(it) },
                        isClosed = isClosed
                    )
                )
            }
            "TEXT", "MTEXT", "ATTRIB" -> {
                val pos = Vec2(firstDouble(v, 10), firstDouble(v, 20))
                val height = max(1.0, firstDouble(v, 40, 2.5)) * abs(transform.scaleY)
                val rot = firstDouble(v, 50, 0.0) + transform.rotationDeg
                val rawText = buildString {
                    for ((code, str) in v) {
                        if (code == 3 || code == 1) append(str)
                    }
                }
                val cleanText = cleanCadText(rawText)
                if (cleanText.isBlank()) return emptyList()
                val hAlign = firstInt(v, 72, 0)
                listOf(
                    CadEntity.Text(
                        id = nextIdProvider(),
                        layerName = effectiveLayer,
                        spaceName = spaceName,
                        colorIndex = effectiveColor,
                        trueColor = effectiveTrueColor,
                        lineTypeName = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        position = transform.apply(pos),
                        text = cleanText,
                        height = height,
                        rotationDeg = rot,
                        isCentered = hAlign == 1 || hAlign == 4
                    )
                )
            }
            "INSERT" -> {
                if (depth >= 8) return emptyList()
                val blockName = firstString(v, 2)
                val block = blocks[blockName] ?: return emptyList()
                val insPos = Vec2(firstDouble(v, 10), firstDouble(v, 20))
                val sx = firstDouble(v, 41, 1.0)
                val sy = firstDouble(v, 42, 1.0)
                val rot = firstDouble(v, 50, 0.0)
                val colCount = max(1, firstInt(v, 70, 1))
                val rowCount = max(1, firstInt(v, 71, 1))
                val colSpacing = firstDouble(v, 44, 0.0)
                val rowSpacing = firstDouble(v, 45, 0.0)

                val out = mutableListOf<CadEntity>()
                for (r in 0 until rowCount) {
                    for (c in 0 until colCount) {
                        val localInsert = Transform2D(
                            translate = Vec2(
                                insPos.x + c * colSpacing,
                                insPos.y + r * rowSpacing
                            ),
                            scaleX = sx,
                            scaleY = sy,
                            rotationDeg = rot,
                            baseOffset = block.basePoint
                        )
                        val combined = transform.compose(localInsert)
                        for (child in block.rawEntities) {
                            out.addAll(
                                convertRawEntity(
                                    raw = child,
                                    spaceName = spaceName,
                                    parentLayer = effectiveLayer,
                                    parentColor = effectiveColor,
                                    parentTrueColor = effectiveTrueColor,
                                    blocks = blocks,
                                    depth = depth + 1,
                                    nextIdProvider = nextIdProvider,
                                    transform = combined
                                )
                            )
                        }
                    }
                }
                out
            }
            "DIMENSION" -> {
                val dimBlockName = firstString(v, 2)
                val dimBlock = blocks[dimBlockName]
                if (dimBlock != null && dimBlock.rawEntities.isNotEmpty() && depth < 6) {
                    dimBlock.rawEntities.flatMap { child ->
                        convertRawEntity(
                            raw = child,
                            spaceName = spaceName,
                            parentLayer = effectiveLayer,
                            parentColor = effectiveColor,
                            parentTrueColor = effectiveTrueColor,
                            blocks = blocks,
                            depth = depth + 1,
                            nextIdProvider = nextIdProvider,
                            transform = transform
                        )
                    }
                } else {
                    synthesizeFallbackDimension(
                        v = v,
                        effectiveLayer = effectiveLayer,
                        spaceName = spaceName,
                        effectiveColor = effectiveColor,
                        effectiveTrueColor = effectiveTrueColor,
                        lineType = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        transform = transform,
                        nextIdProvider = nextIdProvider
                    )
                }
            }
            "HATCH" -> {
                val patternName = firstString(v, 2).ifBlank { "ANSI31" }
                val isSolid = firstInt(v, 70, 0) == 1
                val loops = extractHatchLoops(v).map { loop -> loop.map { transform.apply(it) } }
                if (loops.isEmpty()) return emptyList()
                listOf(
                    CadEntity.Hatch(
                        id = nextIdProvider(),
                        layerName = effectiveLayer,
                        spaceName = spaceName,
                        colorIndex = effectiveColor,
                        trueColor = effectiveTrueColor,
                        lineTypeName = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        loops = loops,
                        patternName = patternName,
                        isSolid = isSolid
                    )
                )
            }
            "SOLID", "3DFACE", "TRACE" -> {
                val p1 = transform.apply(Vec2(firstDouble(v, 10), firstDouble(v, 20)))
                val p2 = transform.apply(Vec2(firstDouble(v, 11), firstDouble(v, 21)))
                val p3 = transform.apply(Vec2(firstDouble(v, 12), firstDouble(v, 22)))
                val p4 = transform.apply(Vec2(firstDouble(v, 13), firstDouble(v, 23)))
                val pts = if (p3 == p4) listOf(p1, p2, p3) else listOf(p1, p2, p4, p3)
                listOf(
                    CadEntity.Solid(
                        id = nextIdProvider(),
                        layerName = effectiveLayer,
                        spaceName = spaceName,
                        colorIndex = effectiveColor,
                        trueColor = effectiveTrueColor,
                        lineTypeName = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        points = pts
                    )
                )
            }
            "POINT" -> {
                val p = transform.apply(Vec2(firstDouble(v, 10), firstDouble(v, 20)))
                listOf(
                    CadEntity.Point(
                        id = nextIdProvider(),
                        layerName = effectiveLayer,
                        spaceName = spaceName,
                        colorIndex = effectiveColor,
                        trueColor = effectiveTrueColor,
                        lineTypeName = raw.lineTypeName,
                        lineTypeScale = raw.lineTypeScale,
                        position = p
                    )
                )
            }
            else -> emptyList()
        }
    }

    private fun synthesizeFallbackDimension(
        v: List<Pair<Int, String>>,
        effectiveLayer: String,
        spaceName: String,
        effectiveColor: Int,
        effectiveTrueColor: Int?,
        lineType: String,
        lineTypeScale: Double,
        transform: Transform2D,
        nextIdProvider: () -> Int
    ): List<CadEntity> {
        val defPt = Vec2(firstDouble(v, 10), firstDouble(v, 20))
        val midPt = Vec2(firstDouble(v, 11), firstDouble(v, 21))
        val p13 = Vec2(firstDouble(v, 13), firstDouble(v, 23))
        val p14 = Vec2(firstDouble(v, 14), firstDouble(v, 24))
        val measVal = firstDouble(v, 42, -1.0)
        val overrideText = firstString(v, 1)

        val out = mutableListOf<CadEntity>()
        val dist = if (measVal > 0.0) measVal else p13.distanceTo(p14)
        val label = when {
            overrideText.isNotBlank() && overrideText != "<>" -> cleanCadText(overrideText)
            dist > 0.0 -> {
                val rounded = kotlin.math.round(dist)
                if (abs(dist - rounded) < 0.01) rounded.toLong().toString() else String.format("%.1f", dist)
            }
            else -> ""
        }
        // Compute dimension line endpoints perpendicular/parallel to extension points
        val dx = p14.x - p13.x
        val dy = p14.y - p13.y
        val len = hypot(dx, dy)
        if (len > 1e-6) {
            val dimLineP2 = defPt
            val dimLineP1 = Vec2(
                defPt.x - (p14.x - p13.x),
                defPt.y - (p14.y - p13.y)
            )
            // Extension lines
            out.add(
                CadEntity.Line(
                    nextIdProvider(), effectiveLayer, spaceName, effectiveColor, effectiveTrueColor, lineType, lineTypeScale,
                    transform.apply(p13), transform.apply(dimLineP1)
                )
            )
            out.add(
                CadEntity.Line(
                    nextIdProvider(), effectiveLayer, spaceName, effectiveColor, effectiveTrueColor, lineType, lineTypeScale,
                    transform.apply(p14), transform.apply(dimLineP2)
                )
            )
            // Main dimension line
            out.add(
                CadEntity.Line(
                    nextIdProvider(), effectiveLayer, spaceName, effectiveColor, effectiveTrueColor, lineType, lineTypeScale,
                    transform.apply(dimLineP1), transform.apply(dimLineP2)
                )
            )
            if (label.isNotBlank()) {
                val textPos = if (midPt.x == 0.0 && midPt.y == 0.0) dimLineP1.midpointTo(dimLineP2) else midPt
                val textH = max(80.0, len * 0.045)
                val angle = Math.toDegrees(atan2(dy, dx))
                out.add(
                    CadEntity.Text(
                        nextIdProvider(), effectiveLayer, spaceName, effectiveColor, effectiveTrueColor, lineType, lineTypeScale,
                        transform.apply(textPos), label, textH, angle + transform.rotationDeg, isCentered = true
                    )
                )
            }
        }
        return out
    }

    private fun extractPolylinePoints(values: List<Pair<Int, String>>): Triple<List<Vec2>, List<Double>, Boolean> {
        val pts = mutableListOf<Vec2>()
        val bulges = mutableListOf<Double>()
        var isClosed = false
        var currentX: Double? = null

        for ((code, str) in values) {
            when (code) {
                70 -> {
                    val f = str.trim().toIntOrNull() ?: 0
                    isClosed = (f and 1) != 0
                }
                10 -> {
                    currentX = str.trim().toDoubleOrNull()
                }
                20 -> {
                    if (currentX != null) {
                        val y = str.trim().toDoubleOrNull() ?: 0.0
                        pts.add(Vec2(currentX!!, y))
                        bulges.add(0.0)
                        currentX = null
                    }
                }
                42 -> {
                    if (bulges.isNotEmpty()) {
                        bulges[bulges.lastIndex] = str.trim().toDoubleOrNull() ?: 0.0
                    }
                }
            }
        }
        return Triple(pts, bulges, isClosed)
    }

    private fun tessellatePolylineWithBulges(
        pts: List<Vec2>,
        bulges: List<Double>,
        isClosed: Boolean
    ): List<Vec2> {
        if (pts.size < 2) return pts
        val out = mutableListOf<Vec2>()
        val segCount = if (isClosed) pts.size else pts.size - 1
        for (i in 0 until segCount) {
            val p1 = pts[i]
            val p2 = pts[(i + 1) % pts.size]
            val b = bulges.getOrElse(i) { 0.0 }
            out.add(p1)
            if (abs(b) > 1e-5 && p1.distanceTo(p2) > 1e-6) {
                val arcPts = sampleBulgeArc(p1, p2, b)
                out.addAll(arcPts)
            }
        }
        if (!isClosed) {
            out.add(pts.last())
        }
        return out
    }

    private fun sampleBulgeArc(p1: Vec2, p2: Vec2, bulge: Double): List<Vec2> {
        val theta = 4.0 * atan2(bulge, 1.0)
        val chord = p1.distanceTo(p2)
        val sinHalf = sin(abs(theta) * 0.5)
        if (sinHalf < 1e-6) return emptyList()
        val radius = chord / (2.0 * sinHalf)
        val mid = p1.midpointTo(p2)
        val dx = (p2.x - p1.x) / chord
        val dy = (p2.y - p1.y) / chord
        // Normal vector pointing left of p1->p2
        val nx = -dy
        val ny = dx
        val distToCenter = chord / (2.0 * tan(theta * 0.5))
        val center = Vec2(mid.x + nx * distToCenter, mid.y + ny * distToCenter)
        val startAngle = atan2(p1.y - center.y, p1.x - center.x)
        val steps = max(6, (abs(theta) / (PI / 16.0)).toInt())
        val res = mutableListOf<Vec2>()
        for (s in 1 until steps) {
            val a = startAngle + theta * (s.toDouble() / steps)
            res.add(Vec2(center.x + radius * cos(a), center.y + radius * sin(a)))
        }
        return res
    }

    private fun sampleArcPoints(c: Vec2, r: Double, startDeg: Double, endDeg: Double): List<Vec2> {
        var sweep = (endDeg - startDeg) % 360.0
        if (sweep <= 0.0) sweep += 360.0
        val steps = max(8, (sweep / 8.0).toInt())
        return (0..steps).map { i ->
            val rad = Math.toRadians(startDeg + sweep * i / steps)
            Vec2(c.x + r * cos(rad), c.y + r * sin(rad))
        }
    }

    private fun sampleEllipsePoints(
        center: Vec2,
        majorAxis: Vec2,
        ratio: Double,
        startParam: Double,
        endParam: Double
    ): List<Vec2> {
        val majorLen = hypot(majorAxis.x, majorAxis.y)
        if (majorLen < 1e-6) return emptyList()
        val rot = atan2(majorAxis.y, majorAxis.x)
        val minorLen = majorLen * ratio
        var sweep = endParam - startParam
        if (sweep <= 0.0) sweep += 2.0 * PI
        val steps = max(16, (sweep / (PI / 20.0)).toInt())
        val cosR = cos(rot)
        val sinR = sin(rot)
        return (0..steps).map { i ->
            val t = startParam + sweep * i / steps
            val lx = majorLen * cos(t)
            val ly = minorLen * sin(t)
            Vec2(center.x + lx * cosR - ly * sinR, center.y + lx * sinR + ly * cosR)
        }
    }

    private fun sampleCatmullRom(points: List<Vec2>, isClosed: Boolean): List<Vec2> {
        if (points.size < 3) return points
        val out = mutableListOf<Vec2>()
        val n = points.size
        val segs = if (isClosed) n else n - 1
        for (i in 0 until segs) {
            val p0 = points[if (isClosed) (i - 1 + n) % n else max(0, i - 1)]
            val p1 = points[i]
            val p2 = points[(i + 1) % n]
            val p3 = points[if (isClosed) (i + 2) % n else min(n - 1, i + 2)]
            val steps = 8
            for (s in 0 until steps) {
                val t = s.toDouble() / steps
                val t2 = t * t
                val t3 = t2 * t
                val x = 0.5 * ((2.0 * p1.x) +
                    (-p0.x + p2.x) * t +
                    (2.0 * p0.x - 5.0 * p1.x + 4.0 * p2.x - p3.x) * t2 +
                    (-p0.x + 3.0 * p1.x - 3.0 * p2.x + p3.x) * t3)
                val y = 0.5 * ((2.0 * p1.y) +
                    (-p0.y + p2.y) * t +
                    (2.0 * p0.y - 5.0 * p1.y + 4.0 * p2.y - p3.y) * t2 +
                    (-p0.y + 3.0 * p1.y - 3.0 * p2.y + p3.y) * t3)
                out.add(Vec2(x, y))
            }
        }
        if (!isClosed) out.add(points.last())
        return out
    }

    private fun extractHatchLoops(values: List<Pair<Int, String>>): List<List<Vec2>> {
        val loops = mutableListOf<List<Vec2>>()
        var currentLoop = mutableListOf<Vec2>()
        var pendingX: Double? = null
        var inLoop = false
        for ((code, str) in values) {
            when (code) {
                92 -> {
                    if (currentLoop.size >= 3) loops.add(currentLoop)
                    currentLoop = mutableListOf()
                    inLoop = true
                }
                10 -> if (inLoop) pendingX = str.trim().toDoubleOrNull()
                20 -> if (inLoop && pendingX != null) {
                    currentLoop.add(Vec2(pendingX!!, str.trim().toDoubleOrNull() ?: 0.0))
                    pendingX = null
                }
                97 -> {
                    if (currentLoop.size >= 3) {
                        loops.add(currentLoop)
                        currentLoop = mutableListOf()
                    }
                }
            }
        }
        if (currentLoop.size >= 3) loops.add(currentLoop)
        return loops
    }

    private fun cleanCadText(raw: String): String {
        return raw
            .replace("\\P", "\n")
            .replace("\\p", "\n")
            .replace("%%d", "°", ignoreCase = true)
            .replace("%%c", "Ø", ignoreCase = true)
            .replace("%%p", "±", ignoreCase = true)
            .replace("\\L", "")
            .replace("\\l", "")
            .replace("\\O", "")
            .replace("\\o", "")
            .replace(Regex("""\\[fFhHwWcCqQaAtT][^;]*;"""), "")
            .replace("{", "")
            .replace("}", "")
            .trim()
    }

    private fun firstDouble(values: List<Pair<Int, String>>, code: Int, default: Double = 0.0): Double {
        for ((c, v) in values) {
            if (c == code) return v.trim().toDoubleOrNull() ?: default
        }
        return default
    }

    private fun firstInt(values: List<Pair<Int, String>>, code: Int, default: Int = 0): Int {
        for ((c, v) in values) {
            if (c == code) return v.trim().toIntOrNull() ?: default
        }
        return default
    }

    private fun firstString(values: List<Pair<Int, String>>, code: Int, default: String = ""): String {
        for ((c, v) in values) {
            if (c == code) return v.trim()
        }
        return default
    }

    private data class Transform2D(
        val a: Double,
        val b: Double,
        val c: Double,
        val d: Double,
        val tx: Double,
        val ty: Double,
        val scaleX: Double = 1.0,
        val scaleY: Double = 1.0,
        val rotationDeg: Double = 0.0
    ) {
        constructor(
            translate: Vec2,
            scaleX: Double,
            scaleY: Double,
            rotationDeg: Double,
            baseOffset: Vec2 = Vec2(0.0, 0.0)
        ) : this(
            a = scaleX * cos(Math.toRadians(rotationDeg)),
            b = -scaleY * sin(Math.toRadians(rotationDeg)),
            c = scaleX * sin(Math.toRadians(rotationDeg)),
            d = scaleY * cos(Math.toRadians(rotationDeg)),
            tx = translate.x - (scaleX * cos(Math.toRadians(rotationDeg)) * baseOffset.x - scaleY * sin(Math.toRadians(rotationDeg)) * baseOffset.y),
            ty = translate.y - (scaleX * sin(Math.toRadians(rotationDeg)) * baseOffset.x + scaleY * cos(Math.toRadians(rotationDeg)) * baseOffset.y),
            scaleX = scaleX,
            scaleY = scaleY,
            rotationDeg = rotationDeg
        )

        val isUniformScale: Boolean get() = abs(abs(scaleX) - abs(scaleY)) < 1e-4
        val isUniformPositiveScale: Boolean get() = scaleX > 0 && abs(scaleX - scaleY) < 1e-4

        fun apply(p: Vec2): Vec2 = Vec2(a * p.x + b * p.y + tx, c * p.x + d * p.y + ty)

        fun compose(inner: Transform2D): Transform2D = Transform2D(
            a = a * inner.a + b * inner.c,
            b = a * inner.b + b * inner.d,
            c = c * inner.a + d * inner.c,
            d = c * inner.b + d * inner.d,
            tx = a * inner.tx + b * inner.ty + tx,
            ty = c * inner.tx + d * inner.ty + ty,
            scaleX = scaleX * inner.scaleX,
            scaleY = scaleY * inner.scaleY,
            rotationDeg = rotationDeg + inner.rotationDeg
        )

        companion object {
            val IDENTITY = Transform2D(1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 1.0, 1.0, 0.0)
        }
    }
}
