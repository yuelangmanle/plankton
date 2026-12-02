package com.plankton.one102.importer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.Point
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.StratificationConfig
import com.plankton.one102.domain.Taxonomy
import com.plankton.one102.domain.newId
import com.plankton.one102.domain.normalizeLvl1Name
import com.plankton.one102.domain.nowIso
import com.plankton.one102.domain.resolveSiteAndDepthForPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.FormulaEvaluator
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.ss.usermodel.WorkbookFactory
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import kotlin.math.roundToInt

data class SmartImportResult(
    val dataset: Dataset,
    val formatLabel: String,
    val sheetName: String? = null,
    val warnings: List<String> = emptyList(),
)

data class ExtractedFilePreview(
    val displayName: String,
    val textContent: String,
    val truncated: Boolean,
)

private val SUMMARY_ROW_TOKENS = listOf("总计", "合计", "小计", "总和", "total", "sum", "备注", "说明", "注：", "注:")
private val SUMMARY_COL_TOKENS = listOf("总计", "合计", "小计", "总和", "平均", "均值", "占比", "百分比", "备注", "说明", "total", "sum", "avg", "mean", "note")
private val BROAD_GROUP_KEYWORDS = setOf(
    "原生动物", "原生动物门", "原生", "protozoa",
    "轮虫", "轮虫类", "轮虫动物", "轮虫动物门", "rotifera", "rotifer",
    "枝角", "枝角类", "枝角目", "cladocera",
    "桡足", "桡足类", "桡足亚纲", "copepoda",
    "其他", "其它", "未分类",
)

private fun normalizeCellString(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return raw
        .replace('\uFEFF', ' ')
        .replace('\u00A0', ' ')
        .replace('　', ' ')
        .trim()
}

private fun isBroadGroupToken(raw: String?): Boolean {
    val s = normalizeCellString(raw)
        .replace(Regex("""[（(].*?[）)]"""), "")
        .trim()
        .lowercase()
    if (s.isBlank()) return false
    return s in BROAD_GROUP_KEYWORDS
}

private fun isMostlyLatin(raw: String?): Boolean {
    val s = normalizeCellString(raw)
    if (s.length < 3) return false
    val letters = s.count { it in 'a'..'z' || it in 'A'..'Z' }
    val cjk = s.count { it in '\u4E00'..'\u9FFF' }
    return letters >= 3 && cjk == 0
}

/**
 * 拆分行内中拉双语物种名，例如 "瘤棘砂壳虫（Difflugia tuberspinifera）" -> ("瘤棘砂壳虫", "Difflugia tuberspinifera")。
 */
internal fun splitInlineSpeciesAndLatin(raw: String): Pair<String, String> {
    val trimmed = normalizeCellString(raw)
    val m = Regex("""^(.+?)\s*[（(]([A-Za-z][A-Za-z0-9.\-\s]+)[）)]\s*$""").matchEntire(trimmed)
        ?: return trimmed to ""
    val cn = m.groupValues[1].trim()
    val latin = m.groupValues[2].trim()
    return if (cn.isNotBlank()) cn to latin else trimmed to ""
}

private fun parseSmartNumber(raw: String?): Double? {
    val text = normalizeCellString(raw)
        .replace("，", ",")
        .replace(",", "")
        .replace("％", "%")
    if (text.isBlank()) return null
    text.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { return it }
    val match = Regex("""[-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?""").find(text) ?: return null
    return match.value.toDoubleOrNull()?.takeIf { it.isFinite() }
}

private fun isPureNumericLike(raw: String?): Boolean {
    val text = normalizeCellString(raw)
        .replace("，", ",")
        .replace(",", "")
        .replace(" ", "")
    if (text.isBlank()) return false
    if (text == "-" || text == "—" || text == "/" || text == "+") return true
    return Regex("""^[-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?(?:ml|mL|L|个|只|ind|%)?$""", RegexOption.IGNORE_CASE).matches(text)
}

private fun isPresencePlus(raw: String?): Boolean {
    val t = normalizeCellString(raw)
    return t == "+" || t == "＋" || t == "✓" || t == "√"
}

private fun parseSmartCount(raw: String?): Int {
    if (isPresencePlus(raw)) return 1
    val v = parseSmartNumber(raw) ?: return 0
    return v.roundToInt().coerceAtLeast(0)
}

private fun isPointLabelLike(raw: String?): Boolean {
    val s = normalizeCellString(raw)
    if (s.isBlank() || isBroadGroupToken(s) || isSummaryText(s)) return false
    if (Regex("""^[A-Za-z]{1,4}\d{1,3}(?:[-_.#]\d+(?:\.\d+)?)?$""").matches(s)) return true // SS1, S1, P2, A1-0.5
    if (Regex("""^\d{1,3}[#号点位站]?$""").matches(s)) return true // 1#, 2号, 3
    if (s.contains("点位") || s.contains("采样点") || s.contains("站点") || s.contains("断面") || s.contains("库心") || s.contains("坝前") || s.contains("上游") || s.contains("下游")) return true
    return false
}

private fun isSummaryText(text: String): Boolean {
    val lower = normalizeCellString(text).lowercase()
    if (lower.isBlank()) return false
    return SUMMARY_ROW_TOKENS.any { lower == it || lower.startsWith("$it(") || lower.startsWith("$it（") || lower.startsWith(it) }
}

private fun isSummaryColumnHeader(text: String): Boolean {
    val lower = normalizeCellString(text).lowercase()
    if (lower.isBlank()) return true
    return SUMMARY_COL_TOKENS.any { lower == it || lower.startsWith("$it(") || lower.startsWith("$it（") }
}

private fun cleanTitlePrefix(raw: String): String {
    var t = normalizeCellString(raw)
    if (t.isBlank()) return ""
    t = t.substringBeforeLast('.')
    val suffixes = listOf("浮游动物计数", "浮游动物密度", "浮游动物生物量", "计数表", "计数", "表1简表", "表2简表", "简表", "Table1", "表1")
    for (s in suffixes) {
        if (t.endsWith(s, ignoreCase = true)) {
            t = t.removeSuffix(s).trim(' ', '-', '_', '—')
        }
    }
    return t.trim()
}

private fun queryDisplayName(contentResolver: ContentResolver, uri: Uri): String {
    return runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull().orEmpty()
}

private fun colIndexToExcelLetters(index: Int): String {
    var n = index + 1
    val sb = StringBuilder()
    while (n > 0) {
        val rem = (n - 1) % 26
        sb.append(('A'.code + rem).toChar())
        n = (n - 1) / 26
    }
    return sb.reverse().toString()
}

internal fun decodeTextBytes(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    val utf8 = String(bytes, Charsets.UTF_8)
    val replacementCount = utf8.count { it == '\uFFFD' }
    if (replacementCount == 0) return utf8
    val gbkCharset = runCatching { Charset.forName("GB18030") }.getOrElse { Charsets.UTF_8 }
    return String(bytes, gbkCharset)
}

internal fun parseDelimitedGrid(text: String): List<List<String>> {
    val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    val sampleLines = lines.filter { it.isNotBlank() && !it.trimStart().startsWith("#") }.take(15)
    if (sampleLines.isEmpty()) return emptyList()

    val candidates = listOf('\t', ',', '，', ';', '|')
    val bestChar = candidates.maxByOrNull { sep ->
        sampleLines.sumOf { line -> line.count { it == sep } }
    }
    val bestCharHits = bestChar?.let { sep -> sampleLines.sumOf { it.count { ch -> ch == sep } } } ?: 0

    val useWhitespaceSplit = bestCharHits < sampleLines.size &&
        sampleLines.count { Regex("""\s{2,}""").containsMatchIn(it.trim()) || it.trim().split(Regex("""\s+""")).size >= 2 } >= (sampleLines.size + 1) / 2

    if (useWhitespaceSplit) {
        val multiSpaceMode = sampleLines.count { Regex("""\s{2,}""").containsMatchIn(it.trim()) } >= sampleLines.size / 2
        val splitter = if (multiSpaceMode) Regex("""\s{2,}""") else Regex("""\s+""")
        return lines.map { raw ->
            val trimmed = raw.trim()
            if (trimmed.isBlank() || trimmed.startsWith("#")) emptyList()
            else trimmed.split(splitter).map { normalizeCellString(it) }
        }
    }

    val delimiter = bestChar ?: ','
    val grid = mutableListOf<List<String>>()
    for (rawLine in lines) {
        if (rawLine.isBlank() || rawLine.trimStart().startsWith("#")) {
            grid += emptyList<String>()
            continue
        }
        val row = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < rawLine.length) {
            val ch = rawLine[i]
            when {
                ch == '"' && inQuotes && i + 1 < rawLine.length && rawLine[i + 1] == '"' -> {
                    cur.append('"')
                    i += 1
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == delimiter && !inQuotes -> {
                    row += normalizeCellString(cur.toString())
                    cur.clear()
                }
                else -> cur.append(ch)
            }
            i += 1
        }
        row += normalizeCellString(cur.toString())
        grid += row
    }
    return grid
}

fun parseDatasetFromFreeformTxt(
    text: String,
    titleHint: String = "",
    defaultVOrigL: Double = 20.0,
): SmartImportResult? {
    val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        .map { normalizeCellString(it) }
        .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("//") }
    if (lines.isEmpty()) return null

    val pointsByLabel = LinkedHashMap<String, Point>()
    val speciesByName = LinkedHashMap<String, Species>()
    val countsBySpecies = LinkedHashMap<String, MutableMap<String, Int>>()
    var currentPointLabel: String? = null
    var currentLvl1 = ""

    fun ensurePoint(label: String, vc: Double? = null, vo: Double? = null): Point {
        val clean = label.trim().ifBlank { "1" }
        val existing = pointsByLabel[clean]
        if (existing != null) {
            val updated = existing.copy(
                vConcMl = existing.vConcMl ?: vc?.takeIf { it > 0 },
                vOrigL = vo?.takeIf { it > 0 } ?: existing.vOrigL,
            )
            pointsByLabel[clean] = updated
            return updated
        }
        val (site, depthM) = resolveSiteAndDepthForPoint(label = clean, site = null, depthM = null)
        val created = Point(
            id = newId(),
            label = clean,
            vConcMl = vc?.takeIf { it > 0 },
            vOrigL = vo?.takeIf { it > 0 } ?: defaultVOrigL,
            site = site,
            depthM = depthM,
        )
        pointsByLabel[clean] = created
        return created
    }

    fun extractVcVo(line: String): Pair<Double?, Double?> {
        val vc = Regex("""(?i)(?:浓缩体积|浓缩|vc)\s*[:：=]?\s*(\d+(?:\.\d+)?)\s*(?:ml|mL)?""")
            .find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it > 0 }
        val vo = Regex("""(?i)(?:原水体积|原水|采水|vo)\s*[:：=]?\s*(\d+(?:\.\d+)?)\s*(?:l|L)?""")
            .find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it > 0 }
        return vc to vo
    }

    fun addRecord(point: Point, rawSpecies: String, count: Int) {
        val (spNameRaw, inlineLatin) = splitInlineSpeciesAndLatin(rawSpecies)
        val spName = spNameRaw.trim().trim('•', '-', '—', '*', '·', ' ')
        if (spName.isBlank() || isSummaryText(spName) || isBroadGroupToken(spName)) return
        if (spName.all { it.isDigit() || it == '.' }) return
        val map = countsBySpecies.getOrPut(spName) { LinkedHashMap() }
        map[point.id] = (map[point.id] ?: 0) + count.coerceAtLeast(0)
        if (!speciesByName.containsKey(spName)) {
            speciesByName[spName] = Species(
                id = newId(),
                nameCn = spName,
                nameLatin = inlineLatin,
                taxonomy = Taxonomy(lvl1 = currentLvl1),
            )
        }
    }

    val pointHeaderRegex = Regex("""^(?:点位|采样点|站点|样点|断面|Point|Site|Station)\s*[:：#]?\s*([^\s,，;；(（]+)(.*)$""", RegexOption.IGNORE_CASE)
    val bracketPointRegex = Regex("""^[\[【]([^\]】]+)[\]】](.*)$""")
    val groupHeaderRegex = Regex("""^(?:大类|类群)\s*[:：]\s*(.+)$""")
    val itemRegex = Regex("""^(.+?)\s*(?:[:：=×xX\*]|\s+)\s*(\d+(?:\.\d+)?)\s*(?:个|只|ind)?$""")

    for (line in lines) {
        val groupMatch = groupHeaderRegex.matchEntire(line)
        if (groupMatch != null) {
            currentLvl1 = normalizeLvl1Name(groupMatch.groupValues[1])
            continue
        }
        if (isBroadGroupToken(line)) {
            currentLvl1 = normalizeLvl1Name(line)
            continue
        }

        val (inlineVc, inlineVo) = extractVcVo(line)

        val pMatch = pointHeaderRegex.matchEntire(line) ?: bracketPointRegex.matchEntire(line)
        if (pMatch != null) {
            val label = pMatch.groupValues[1].trim()
            val rest = pMatch.groupValues[2].trim()
            val pt = ensurePoint(label, inlineVc, inlineVo)
            currentPointLabel = pt.label
            val afterSep = rest.removePrefix(":").removePrefix("：").trim()
            if (afterSep.isNotBlank() && !afterSep.lowercase().contains("ml") && !afterSep.contains("体积")) {
                for (seg in afterSep.split(Regex("""[,，;；、]"""))) {
                    val m = itemRegex.matchEntire(seg.trim()) ?: continue
                    addRecord(pt, m.groupValues[1], parseSmartCount(m.groupValues[2]))
                }
            }
            continue
        }

        val activePtLabel = currentPointLabel
        if ((inlineVc != null || inlineVo != null) && activePtLabel != null) {
            ensurePoint(activePtLabel, inlineVc, inlineVo)
            continue
        }

        val colonIdx = line.indexOfFirst { it == ':' || it == '：' }
        if (colonIdx in 1..20) {
            val left = line.substring(0, colonIdx).trim()
            val right = line.substring(colonIdx + 1).trim()
            val segs = right.split(Regex("""[,，;；、]""")).map { it.trim() }.filter { it.isNotBlank() }
            if (segs.size >= 2 && segs.all { itemRegex.matches(it) }) {
                val pt = ensurePoint(left, inlineVc, inlineVo)
                currentPointLabel = pt.label
                for (seg in segs) {
                    val m = itemRegex.matchEntire(seg) ?: continue
                    addRecord(pt, m.groupValues[1], parseSmartCount(m.groupValues[2]))
                }
                continue
            }
        }

        val itemMatch = itemRegex.matchEntire(line)
        if (itemMatch != null) {
            val left = itemMatch.groupValues[1].trim()
            val count = parseSmartCount(itemMatch.groupValues[2])
            if (!left.contains("体积") && !left.equals("vc", true) && !left.equals("vo", true)) {
                val pt = ensurePoint(currentPointLabel ?: "1")
                currentPointLabel = pt.label
                addRecord(pt, left, count)
            }
        }
    }

    val points = pointsByLabel.values.toList()
    if (points.isEmpty() || speciesByName.isEmpty()) return null

    val species = speciesByName.values.map { sp ->
        val counts = points.associate { p -> p.id to (countsBySpecies[sp.nameCn]?.get(p.id) ?: 0) }
        sp.copy(countsByPointId = counts)
    }
    val enableStrat = points
        .filter { it.depthM != null && !it.site.isNullOrBlank() }
        .groupBy { it.site!!.trim() }
        .any { (_, list) -> list.size >= 2 }

    val warnings = buildList {
        if (points.all { it.vConcMl == null }) {
            add("TXT 文本中未包含浓缩体积，导入后请在「采样点」页补充浓缩体积（mL）")
        }
    }
    val now = nowIso()
    return SmartImportResult(
        dataset = Dataset(
            id = newId(),
            titlePrefix = cleanTitlePrefix(titleHint),
            createdAt = now,
            updatedAt = now,
            points = points,
            species = species,
            stratification = StratificationConfig(enabled = enableStrat),
        ),
        formatLabel = "TXT 文本点位块",
        sheetName = null,
        warnings = warnings,
    )
}

fun parseDatasetFromText(
    text: String,
    titleHint: String = "",
    defaultVOrigL: Double = 20.0,
): SmartImportResult {
    val hasFreeformPointHeader = text.lineSequence().any { raw ->
        val line = normalizeCellString(raw)
        Regex("""^(?:点位|采样点|站点|样点|断面|Point|Site|Station)\s*[:：#]\s*\S+""", RegexOption.IGNORE_CASE).containsMatchIn(line) ||
            Regex("""^[\[【][^\]】]+[\]】]""").containsMatchIn(line)
    }
    if (hasFreeformPointHeader) {
        parseDatasetFromFreeformTxt(text = text, titleHint = titleHint, defaultVOrigL = defaultVOrigL)?.let { return it }
    }

    val gridAttempt = runCatching {
        val grid = parseDelimitedGrid(text)
        parseDatasetFromGrid(grid = grid, titleHint = titleHint, defaultVOrigL = defaultVOrigL, sheetName = null)
    }
    if (gridAttempt.isSuccess) return gridAttempt.getOrThrow()

    parseDatasetFromFreeformTxt(text = text, titleHint = titleHint, defaultVOrigL = defaultVOrigL)?.let { return it }

    throw (gridAttempt.exceptionOrNull() ?: IllegalArgumentException("无法从文本中识别出有效的浮游动物点位与物种计数"))
}

private fun sheetToGrid(sheet: Sheet, formatter: DataFormatter, evaluator: FormulaEvaluator?): List<List<String>> {
    val maxRow = sheet.lastRowNum.coerceAtMost(5000)
    if (maxRow < 0) return emptyList()
    var maxCol = 0
    for (r in 0..maxRow) {
        val lastCell = sheet.getRow(r)?.lastCellNum?.toInt() ?: 0
        if (lastCell > maxCol) maxCol = lastCell
    }
    maxCol = maxCol.coerceAtMost(300)
    if (maxCol <= 0) return emptyList()

    val mergedTopLeft = HashMap<Long, Pair<Int, Int>>()
    for (idx in 0 until sheet.numMergedRegions) {
        val region = sheet.getMergedRegion(idx)
        val rStart = region.firstRow.coerceAtLeast(0)
        val rEnd = region.lastRow.coerceAtMost(maxRow)
        val cStart = region.firstColumn.coerceAtLeast(0)
        val cEnd = region.lastColumn.coerceAtMost(maxCol - 1)
        for (r in rStart..rEnd) {
            for (c in cStart..cEnd) {
                if (r != rStart || c != cStart) {
                    mergedTopLeft[(r.toLong() shl 32) or (c.toLong() and 0xFFFFFFFFL)] = rStart to cStart
                }
            }
        }
    }

    fun readCell(cell: Cell?): String {
        if (cell == null) return ""
        return normalizeCellString(
            runCatching {
                when (cell.cellType) {
                    CellType.FORMULA -> formatter.formatCellValue(cell, evaluator)
                    else -> formatter.formatCellValue(cell)
                }
            }.getOrElse { "" },
        )
    }

    val grid = ArrayList<List<String>>(maxRow + 1)
    for (r in 0..maxRow) {
        val row = sheet.getRow(r)
        val out = ArrayList<String>(maxCol)
        for (c in 0 until maxCol) {
            var v = readCell(row?.getCell(c))
            if (v.isEmpty()) {
                val origin = mergedTopLeft[(r.toLong() shl 32) or (c.toLong() and 0xFFFFFFFFL)]
                if (origin != null && origin.second == c) {
                    v = readCell(sheet.getRow(origin.first)?.getCell(origin.second))
                }
            }
            out += v
        }
        grid += out
    }
    return grid
}

private enum class ColRole {
    Ignore,
    Lvl1,
    Lvl2,
    Lvl3,
    Lvl4,
    Lvl5,
    SpeciesName,
    LatinName,
    WetWeight,
    PointName,
    CountValue,
    VConc,
    VOrig,
}

private fun classifyHeaderCell(raw: String): ColRole? {
    val s = normalizeCellString(raw).lowercase()
    if (s.isBlank()) return null
    return when {
        s in listOf("序号", "编号", "no", "no.", "id", "index") -> ColRole.Ignore
        s.contains("拉丁") || s.contains("latin") || s.contains("学名") -> ColRole.LatinName
        s.contains("湿重") || s.contains("wet") || s.contains("weight") -> ColRole.WetWeight
        s.contains("浓缩") || s == "vc" || s.contains("vc(") || s.contains("vc（") -> ColRole.VConc
        s.contains("原水") || s.contains("采水") || s == "vo" || s.contains("vo(") || s.contains("vo（") -> ColRole.VOrig
        s in listOf("大类", "类群", "类", "门类", "门", "group", "lvl1") || s.startsWith("大类") -> ColRole.Lvl1
        s in listOf("纲", "class", "lvl2") -> ColRole.Lvl2
        s in listOf("目", "order", "lvl3") -> ColRole.Lvl3
        s in listOf("科", "family", "lvl4") -> ColRole.Lvl4
        s in listOf("属", "genus", "lvl5") -> ColRole.Lvl5
        s in listOf("物种", "物种名", "物种名称", "中文名", "种类", "种名", "种", "名称", "species", "name") ||
            s.contains("物种名") || s.contains("中文名") || s.contains("种类") -> ColRole.SpeciesName
        s in listOf("点位", "所在点位", "采样点", "站点", "样点", "断面", "点位名", "点位名称", "采样点名", "采样点名称", "point", "site", "station") -> ColRole.PointName
        s in listOf("计数", "数量", "个数", "个体数", "count", "n", "数量(个)", "计数(个)") ||
            s.contains("计数") || s.contains("个体数") || s.contains("数量") -> ColRole.CountValue
        else -> null
    }
}

private fun isConcRow(row: List<String>): Boolean {
    val prefix = row.take(8).joinToString(" ")
    val lower = prefix.lowercase()
    return lower.contains("浓缩") || lower.contains("vc") || (lower.contains("体积") && lower.contains("ml"))
}

private fun isOrigRow(row: List<String>): Boolean {
    val prefix = row.take(8).joinToString(" ")
    val lower = prefix.lowercase()
    return lower.contains("原水") || lower.contains("vo") || (lower.contains("采水") && lower.contains("l"))
}

/**
 * 判断某行是否是「无文字标签的浓缩体积行」：
 * 左侧分类/物种列全部为空，而右侧采样点列几乎全是正数（例如吊钟表1 R4：A4..F4全空，G4..L4为 45,45,44,58,57,45）。
 */
private fun isUnlabeledConcRow(row: List<String>, leftEndExclusive: Int, pointColIndices: List<Int>): Boolean {
    if (pointColIndices.isEmpty()) return false
    val leftAllEmpty = (0 until leftEndExclusive).all { c -> row.getOrNull(c).isNullOrBlank() }
    if (!leftAllEmpty) return false
    val pointVals = pointColIndices.mapNotNull { c -> parseSmartNumber(row.getOrNull(c)) }
    if (pointVals.size < maxOf(1, (pointColIndices.size + 1) / 2)) return false
    return pointVals.all { it > 0.0 }
}

fun parseDatasetFromGrid(
    grid: List<List<String>>,
    titleHint: String = "",
    defaultVOrigL: Double = 20.0,
    sheetName: String? = null,
): SmartImportResult {
    val nonEmptyRows = grid.filter { row -> row.any { it.isNotBlank() } }
    if (nonEmptyRows.isEmpty()) {
        throw IllegalArgumentException("文件内容为空，未检测到有效数据行")
    }

    // 1. 有表头的长表（支持任意列序：点位/物种/计数、物种/数量/所在点位 等）
    parseLongTableIfMatched(grid, titleHint, defaultVOrigL, sheetName)?.let { return it }

    // 2. 无表头的 3 列流水长表（如：物种 | 数量 | 点位，或 点位 | 物种 | 数量，缺体积也能直接导入）
    parseHeaderlessLongTableIfMatched(grid, titleHint, defaultVOrigL, sheetName)?.let { return it }

    // 3. 转置宽表（行=点位，列=物种）
    parseTransposedWideTableIfMatched(grid, titleHint, defaultVOrigL, sheetName)?.let { return it }

    // 4. 数据驱动的智能宽表解析（完美支持吊钟表1空A-F表头+无标签浓缩体积行、表2分布+、简表、合并表头等）
    return parseFlexibleWideTable(grid, titleHint, defaultVOrigL, sheetName)
}

/**
 * 识别完全没有表头的 3 列流水长表，例如：
 *   萼花臂尾轮虫 | 12 | SS1
 *   萼花臂尾轮虫 | 5  | SS2
 *   长额象鼻溞   | 3  | SS1
 */
private fun parseHeaderlessLongTableIfMatched(
    grid: List<List<String>>,
    titleHint: String,
    defaultVOrigL: Double,
    sheetName: String?,
): SmartImportResult? {
    val activeRows = grid.filter { r -> r.any { it.isNotBlank() } }
    if (activeRows.size < 2) return null

    // 只在列数紧凑（3~4 列）且没有明显表头行时触发，避免误伤宽表
    val activeCols = (0 until (activeRows.maxOfOrNull { it.size } ?: 0)).filter { c ->
        activeRows.any { it.getOrNull(c).orEmpty().isNotBlank() }
    }
    if (activeCols.size !in 3..4) return null

    val firstRow = activeRows.first()
    val firstRoles = firstRow.map { classifyHeaderCell(it) }
    if (firstRoles.count { it != null } >= 2) return null // 有表头的走 parseLongTableIfMatched / parseFlexibleWideTable

    val profiles = profileColumns(activeRows, activeCols.max() + 1)
    val numericCols = activeCols.filter { c -> profiles[c].nonEmptyCount > 0 && profiles[c].numericRatio >= 0.8 }
    val textCols = activeCols.filter { c -> profiles[c].nonEmptyCount > 0 && profiles[c].numericRatio < 0.3 }
    if (numericCols.size != 1 || textCols.size < 2) return null

    // 剔除全是大类词的列
    val lvl1Col = textCols.firstOrNull { c -> profiles[c].groupRatio >= 0.5 }
    val nonGroupTextCols = textCols.filter { it != lvl1Col }
    if (nonGroupTextCols.size != 2) return null

    val cA = nonGroupTextCols[0]
    val cB = nonGroupTextCols[1]
    val countCol = numericCols[0]

    val valsA = activeRows.mapNotNull { it.getOrNull(cA)?.trim()?.takeIf { s -> s.isNotBlank() } }
    val valsB = activeRows.mapNotNull { it.getOrNull(cB)?.trim()?.takeIf { s -> s.isNotBlank() } }
    val pointLikeA = valsA.count { isPointLabelLike(it) }.toDouble() / valsA.size.coerceAtLeast(1)
    val pointLikeB = valsB.count { isPointLabelLike(it) }.toDouble() / valsB.size.coerceAtLeast(1)

    // 判定哪一列是点位、哪一列是物种：
    // 1) 点位命名特征更明显（如 SS1 / S1 / 1# / 点位1）的列是点位；
    // 2) 若特征接近，则短文本或唯一值更少（或更靠右，兼容“物种 | 数量 | 点位”）的一列是点位。
    val (speciesCol, pointCol) = when {
        pointLikeB > pointLikeA + 0.15 -> cA to cB
        pointLikeA > pointLikeB + 0.15 -> cB to cA
        valsB.toSet().size < valsA.toSet().size -> cA to cB
        valsA.toSet().size < valsB.toSet().size -> cB to cA
        else -> cA to cB // 默认兼容：第1列物种，第2列数量，第3列点位
    }

    val pointsByLabel = LinkedHashMap<String, Point>()
    val speciesByName = LinkedHashMap<String, Species>()
    val countsBySpecies = LinkedHashMap<String, MutableMap<String, Int>>()

    for (row in activeRows) {
        val rawSp = row.getOrNull(speciesCol).orEmpty().trim()
        val pLabel = row.getOrNull(pointCol).orEmpty().trim()
        if (rawSp.isBlank() || pLabel.isBlank() || isSummaryText(rawSp) || isSummaryText(pLabel)) continue
        val (spName, inlineLatin) = splitInlineSpeciesAndLatin(rawSp)
        if (spName.isBlank() || isBroadGroupToken(spName)) continue

        val point = pointsByLabel.getOrPut(pLabel) {
            val (site, depthM) = resolveSiteAndDepthForPoint(label = pLabel, site = null, depthM = null)
            Point(id = newId(), label = pLabel, vConcMl = null, vOrigL = defaultVOrigL, site = site, depthM = depthM)
        }
        val cnt = parseSmartCount(row.getOrNull(countCol))
        val map = countsBySpecies.getOrPut(spName) { LinkedHashMap() }
        map[point.id] = (map[point.id] ?: 0) + cnt

        if (!speciesByName.containsKey(spName)) {
            speciesByName[spName] = Species(
                id = newId(),
                nameCn = spName,
                nameLatin = inlineLatin,
                taxonomy = Taxonomy(lvl1 = normalizeLvl1Name(lvl1Col?.let { row.getOrNull(it) }.orEmpty())),
            )
        }
    }

    val points = pointsByLabel.values.toList()
    if (points.isEmpty() || speciesByName.isEmpty()) return null
    val species = speciesByName.values.map { sp ->
        sp.copy(countsByPointId = points.associate { p -> p.id to (countsBySpecies[sp.nameCn]?.get(p.id) ?: 0) })
    }
    val now = nowIso()
    return SmartImportResult(
        dataset = Dataset(
            id = newId(),
            titlePrefix = cleanTitlePrefix(titleHint),
            createdAt = now,
            updatedAt = now,
            points = points,
            species = species,
        ),
        formatLabel = "无表头流水长表（物种/数量/点位）",
        sheetName = sheetName,
        warnings = listOf("未检测到浓缩体积列，导入后可在「采样点」页表格速览中批量补填"),
    )
}

private fun parseTransposedWideTableIfMatched(
    grid: List<List<String>>,
    titleHint: String,
    defaultVOrigL: Double,
    sheetName: String?,
): SmartImportResult? {
    val scanLimit = minOf(grid.size - 1, 20)
    for (r in 0..scanLimit) {
        val header = grid[r]
        val roles = header.map { classifyHeaderCell(it) }
        val pointCol = roles.indexOf(ColRole.PointName)
        val hasSpeciesCol = roles.any { it == ColRole.SpeciesName }
        val hasCountCol = roles.any { it == ColRole.CountValue }
        if (pointCol < 0 || pointCol > 1 || hasSpeciesCol || hasCountCol) continue

        val vcCol = roles.indexOf(ColRole.VConc).takeIf { it >= 0 }
        val voCol = roles.indexOf(ColRole.VOrig).takeIf { it >= 0 }
        val metaCols = mutableSetOf<Int>()
        for (c in header.indices) {
            if (roles[c] != null) metaCols += c
        }

        val speciesCols = header.indices.filter { c ->
            c !in metaCols && header[c].isNotBlank() && !isSummaryColumnHeader(header[c])
        }
        if (speciesCols.isEmpty()) continue

        val points = mutableListOf<Point>()
        val countsBySpecies = LinkedHashMap<String, MutableMap<String, Int>>()
        for (c in speciesCols) {
            countsBySpecies.putIfAbsent(header[c].trim(), LinkedHashMap())
        }

        for (i in (r + 1) until grid.size) {
            val row = grid[i]
            if (row.all { it.isBlank() }) continue
            val pLabel = row.getOrNull(pointCol).orEmpty().trim()
            if (pLabel.isBlank() || isSummaryText(pLabel)) continue

            val vc = vcCol?.let { parseSmartNumber(row.getOrNull(it)) }?.takeIf { it > 0 }
            val vo = voCol?.let { parseSmartNumber(row.getOrNull(it)) }?.takeIf { it > 0 } ?: defaultVOrigL
            val (site, depthM) = resolveSiteAndDepthForPoint(label = pLabel, site = null, depthM = null)
            val point = Point(id = newId(), label = pLabel, vConcMl = vc, vOrigL = vo, site = site, depthM = depthM)
            points += point
            for (c in speciesCols) {
                val (spName, _) = splitInlineSpeciesAndLatin(header[c])
                val cnt = parseSmartCount(row.getOrNull(c))
                val map = countsBySpecies.getOrPut(spName) { LinkedHashMap() }
                map[point.id] = (map[point.id] ?: 0) + cnt
            }
        }

        if (points.isEmpty()) continue
        val species = countsBySpecies.entries.map { (name, map) ->
            Species(
                id = newId(),
                nameCn = name,
                countsByPointId = points.associate { p -> p.id to (map[p.id] ?: 0) },
            )
        }
        val enableStrat = points
            .filter { it.depthM != null && !it.site.isNullOrBlank() }
            .groupBy { it.site!!.trim() }
            .any { (_, list) -> list.size >= 2 }
        val warnings = buildList {
            if (vcCol == null) add("转置表中未检测到浓缩体积列，导入后请在「采样点」页补充浓缩体积（mL）")
        }
        val now = nowIso()
        return SmartImportResult(
            dataset = Dataset(
                id = newId(),
                titlePrefix = cleanTitlePrefix(titleHint),
                createdAt = now,
                updatedAt = now,
                points = points,
                species = species,
                stratification = StratificationConfig(enabled = enableStrat),
            ),
            formatLabel = "转置宽表（行=点位，列=物种）",
            sheetName = sheetName,
            warnings = warnings,
        )
    }
    return null
}

private fun parseLongTableIfMatched(
    grid: List<List<String>>,
    titleHint: String,
    defaultVOrigL: Double,
    sheetName: String?,
): SmartImportResult? {
    val scanLimit = minOf(grid.size - 1, 25)
    for (r in 0..scanLimit) {
        val row = grid[r]
        val roles = row.map { classifyHeaderCell(it) }
        val pointCol = roles.indexOf(ColRole.PointName)
        val speciesCol = roles.indexOf(ColRole.SpeciesName)
        val countCol = roles.indexOf(ColRole.CountValue)
        if (pointCol < 0 || speciesCol < 0 || countCol < 0) continue

        val lvl1Col = roles.indexOf(ColRole.Lvl1).takeIf { it >= 0 }
        val lvl2Col = roles.indexOf(ColRole.Lvl2).takeIf { it >= 0 }
        val lvl3Col = roles.indexOf(ColRole.Lvl3).takeIf { it >= 0 }
        val lvl4Col = roles.indexOf(ColRole.Lvl4).takeIf { it >= 0 }
        val lvl5Col = roles.indexOf(ColRole.Lvl5).takeIf { it >= 0 }
        val latinCol = roles.indexOf(ColRole.LatinName).takeIf { it >= 0 }
        val wetCol = roles.indexOf(ColRole.WetWeight).takeIf { it >= 0 }
        val vcCol = roles.indexOf(ColRole.VConc).takeIf { it >= 0 }
        val voCol = roles.indexOf(ColRole.VOrig).takeIf { it >= 0 }

        val pointsByLabel = LinkedHashMap<String, Point>()
        val speciesByName = LinkedHashMap<String, Species>()
        val countsBySpecies = LinkedHashMap<String, MutableMap<String, Int>>()
        var skippedRows = 0

        for (i in (r + 1) until grid.size) {
            val data = grid[i]
            if (data.all { it.isBlank() }) continue
            val pLabel = data.getOrNull(pointCol).orEmpty().trim()
            val rawSName = data.getOrNull(speciesCol).orEmpty().trim()
            if (isSummaryText(pLabel) || isSummaryText(rawSName)) continue
            if (pLabel.isBlank() || rawSName.isBlank()) {
                skippedRows += 1
                continue
            }
            val (sName, inlineLatin) = splitInlineSpeciesAndLatin(rawSName)

            val vc = vcCol?.let { parseSmartNumber(data.getOrNull(it)) }?.takeIf { it > 0 }
            val vo = voCol?.let { parseSmartNumber(data.getOrNull(it)) }?.takeIf { it > 0 } ?: defaultVOrigL
            val point = pointsByLabel.getOrPut(pLabel) {
                val (site, depthM) = resolveSiteAndDepthForPoint(label = pLabel, site = null, depthM = null)
                Point(id = newId(), label = pLabel, vConcMl = vc, vOrigL = vo, site = site, depthM = depthM)
            }
            if (point.vConcMl == null && vc != null) {
                pointsByLabel[pLabel] = point.copy(vConcMl = vc)
            }

            val cnt = parseSmartCount(data.getOrNull(countCol))
            val map = countsBySpecies.getOrPut(sName) { LinkedHashMap() }
            map[point.id] = (map[point.id] ?: 0) + cnt

            if (!speciesByName.containsKey(sName)) {
                speciesByName[sName] = Species(
                    id = newId(),
                    nameCn = sName,
                    nameLatin = latinCol?.let { data.getOrNull(it).orEmpty().trim() }.orEmpty().ifBlank { inlineLatin },
                    taxonomy = Taxonomy(
                        lvl1 = normalizeLvl1Name(lvl1Col?.let { data.getOrNull(it) }.orEmpty()),
                        lvl2 = lvl2Col?.let { data.getOrNull(it).orEmpty().trim() }.orEmpty(),
                        lvl3 = lvl3Col?.let { data.getOrNull(it).orEmpty().trim() }.orEmpty(),
                        lvl4 = lvl4Col?.let { data.getOrNull(it).orEmpty().trim() }.orEmpty(),
                        lvl5 = lvl5Col?.let { data.getOrNull(it).orEmpty().trim() }.orEmpty(),
                    ),
                    avgWetWeightMg = wetCol?.let { parseSmartNumber(data.getOrNull(it)) }?.takeIf { it > 0 },
                )
            }
        }

        val points = pointsByLabel.values.toList()
        if (points.isEmpty() || speciesByName.isEmpty()) continue

        val species = speciesByName.values.map { sp ->
            val counts = points.associate { p -> p.id to (countsBySpecies[sp.nameCn]?.get(p.id) ?: 0) }
            sp.copy(countsByPointId = counts)
        }
        val enableStrat = points
            .filter { it.depthM != null && !it.site.isNullOrBlank() }
            .groupBy { it.site!!.trim() }
            .any { (_, list) -> list.size >= 2 }

        val now = nowIso()
        val warnings = buildList {
            if (skippedRows > 0) add("已跳过 $skippedRows 行点位或物种为空的记录")
            if (points.all { it.vConcMl == null }) add("未包含浓缩体积列，导入后可在「采样点」页补填浓缩体积（mL）")
        }
        return SmartImportResult(
            dataset = Dataset(
                id = newId(),
                titlePrefix = cleanTitlePrefix(titleHint),
                createdAt = now,
                updatedAt = now,
                points = points,
                species = species,
                stratification = StratificationConfig(enabled = enableStrat),
            ),
            formatLabel = "长表（物种/数量/点位）",
            sheetName = sheetName,
            warnings = warnings,
        )
    }
    return null
}

private data class ColumnProfile(
    val index: Int,
    val nonEmptyCount: Int,
    val numericRatio: Double,
    val presencePlusRatio: Double,
    val groupRatio: Double,
    val latinRatio: Double,
    val endsWithClassRatio: Double,
    val endsWithOrderRatio: Double,
    val endsWithFamilyRatio: Double,
    val endsWithGenusRatio: Double,
    val distinctNonGroupTextCount: Int,
)

private fun profileColumns(rows: List<List<String>>, colCount: Int): List<ColumnProfile> {
    val sample = rows.filter { r -> r.any { it.isNotBlank() } }.take(80)
    return (0 until colCount).map { c ->
        val vals = sample.mapNotNull { r -> r.getOrNull(c)?.trim()?.takeIf { it.isNotBlank() } }
        val total = vals.size
        if (total == 0) {
            ColumnProfile(c, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0)
        } else {
            val numCnt = vals.count { isPureNumericLike(it) }
            val plusCnt = vals.count { isPresencePlus(it) }
            val grpCnt = vals.count { isBroadGroupToken(it) }
            val latCnt = vals.count { isMostlyLatin(it) }
            val c2 = vals.count { it.endsWith("纲") }
            val c3 = vals.count { it.endsWith("目") }
            val c4 = vals.count { it.endsWith("科") }
            val c5 = vals.count { it.endsWith("属") }
            val distinctSpeciesLike = vals.filterNot { isPureNumericLike(it) || isBroadGroupToken(it) || isMostlyLatin(it) || isSummaryText(it) }
                .toSet().size
            ColumnProfile(
                index = c,
                nonEmptyCount = total,
                numericRatio = numCnt.toDouble() / total,
                presencePlusRatio = plusCnt.toDouble() / total,
                groupRatio = grpCnt.toDouble() / total,
                latinRatio = latCnt.toDouble() / total,
                endsWithClassRatio = c2.toDouble() / total,
                endsWithOrderRatio = c3.toDouble() / total,
                endsWithFamilyRatio = c4.toDouble() / total,
                endsWithGenusRatio = c5.toDouble() / total,
                distinctNonGroupTextCount = distinctSpeciesLike,
            )
        }
    }
}

private fun parseFlexibleWideTable(
    grid: List<List<String>>,
    titleHint: String,
    defaultVOrigL: Double,
    sheetName: String?,
): SmartImportResult {
    val scanLimit = minOf(grid.size - 1, 25)

    // 给候选表头行打分：
    // 关键原则：
    // 1) 绝不把含大类词（原生动物/轮虫类等）或含大量纯数字（0.0, 1.0）的数据行当表头！
    // 2) 若某行自身右侧全是文本（如 SS1..SS6），且下方几行同列主要是数字或 "+"，给最高分！
    var bestHeaderRow = -1
    var bestScore = Int.MIN_VALUE
    for (r in 0..scanLimit) {
        val row = grid[r]
        val nonEmptyCols = row.indices.filter { row[it].isNotBlank() }
        if (nonEmptyCols.size < 2) continue
        if (isConcRow(row) || isOrigRow(row)) continue

        // 如果首列已经是“原生动物/轮虫/枝角类/桡足类”等具体数据，绝不是表头行
        val firstNonEmptyText = row[nonEmptyCols.first()]
        if (isBroadGroupToken(firstNonEmptyText) || isSummaryText(firstNonEmptyText)) continue

        val pureNumericInRow = nonEmptyCols.count { isPureNumericLike(row[it]) && !isPointLabelLike(row[it]) }
        val nonNumericInRow = nonEmptyCols.size - pureNumericInRow
        // 数据行右侧往往全是 0.0 / 1.0 / 2.0，直接重罚
        if (pureNumericInRow >= 2 && pureNumericInRow >= nonNumericInRow) continue

        val roles = row.map { classifyHeaderCell(it) }
        val knownMetaCount = roles.count { it != null }
        val hasNameOrTax = roles.any {
            it == ColRole.SpeciesName || it == ColRole.Lvl1 || it == ColRole.Lvl2 || it == ColRole.Lvl3 || it == ColRole.Lvl4 || it == ColRole.Lvl5
        }
        val pointLikeCells = nonEmptyCols.count { isPointLabelLike(row[it]) }

        // 检查紧随其后的若干行在 nonEmptyCols 对应位置是否主要是数值（强烈证明当前行是表头！）
        val belowRows = grid.drop(r + 1).filter { br -> br.any { it.isNotBlank() } }.take(6)
        val colsWithNumericBelow = nonEmptyCols.count { c ->
            if (roles[c] != null) return@count false
            val belowVals = belowRows.mapNotNull { it.getOrNull(c)?.trim()?.takeIf { s -> s.isNotBlank() } }
            belowVals.isNotEmpty() && belowVals.count { isPureNumericLike(it) || isPresencePlus(it) } * 2 >= belowVals.size
        }

        val nextIsConc = r + 1 < grid.size && isConcRow(grid[r + 1])
        val nextIsUnlabeledConc = r + 1 < grid.size && nonEmptyCols.first() > 0 &&
            isUnlabeledConcRow(grid[r + 1], nonEmptyCols.first(), nonEmptyCols)

        val score = (if (nextIsConc) 120 else 0) +
            (if (nextIsUnlabeledConc) 130 else 0) +
            colsWithNumericBelow * 25 +
            pointLikeCells * 15 +
            (if (hasNameOrTax) 45 else 0) +
            knownMetaCount * 14 +
            nonNumericInRow * 3 -
            pureNumericInRow * 30 -
            r // 同分时优先更靠上的行

        if (score > bestScore) {
            bestScore = score
            bestHeaderRow = r
        }
    }

    if (bestHeaderRow < 0) {
        throw IllegalArgumentException("未识别到有效表头行，请确认表格至少包含物种列和采样点列")
    }

    // 支持两行复合表头（例如上行“浮游动物名称 / 采样点计数”，下行“大类 / 种名 / S1 / S2”）
    var dataStartRow = bestHeaderRow + 1
    var header = grid[bestHeaderRow]
    if (dataStartRow < grid.size && !isConcRow(grid[dataStartRow]) && !isOrigRow(grid[dataStartRow])) {
        val nextRow = grid[dataStartRow]
        val nextFirstText = nextRow.firstOrNull { it.isNotBlank() }.orEmpty()
        val nextRoles = nextRow.map { classifyHeaderCell(it) }
        val nextRecognizedHeaders = nextRoles.count { it != null }
        val nextNumericCount = nextRow.count { it.isNotBlank() && isPureNumericLike(it) }
        if (!isBroadGroupToken(nextFirstText) && nextRecognizedHeaders >= 2 && nextNumericCount == 0) {
            val width = maxOf(header.size, nextRow.size)
            header = (0 until width).map { c ->
                val sub = nextRow.getOrNull(c).orEmpty().trim()
                val top = header.getOrNull(c).orEmpty().trim()
                sub.ifBlank { top }
            }
            dataStartRow += 1
        }
    }

    val colCount = maxOf(header.size, grid.drop(dataStartRow).take(60).maxOfOrNull { it.size } ?: 0)
    val paddedHeader = (0 until colCount).map { header.getOrNull(it).orEmpty() }
    val roles = paddedHeader.map { classifyHeaderCell(it) }

    // 探测表头下方紧邻的浓缩体积行（支持带文字标签与无文字标签两种！）与原水体积行
    var concRowIdx: Int? = null
    var origRowIdx: Int? = null
    val firstHeaderTextCol = paddedHeader.indexOfFirst { it.isNotBlank() }.coerceAtLeast(0)
    val nonEmptyHeaderCols = paddedHeader.indices.filter { paddedHeader[it].isNotBlank() && roles[it] == null }

    for (offset in 0..1) {
        val idx = dataStartRow
        if (idx >= grid.size) break
        val row = grid[idx]
        when {
            concRowIdx == null && (isConcRow(row) || (firstHeaderTextCol > 0 && isUnlabeledConcRow(row, firstHeaderTextCol, nonEmptyHeaderCols))) -> {
                concRowIdx = idx
                dataStartRow += 1
            }
            origRowIdx == null && isOrigRow(row) -> {
                origRowIdx = idx
                dataStartRow += 1
            }
            else -> break
        }
    }

    val sampleDataRows = grid.drop(dataStartRow).filter { row ->
        row.any { it.isNotBlank() } && !isSummaryText(row.firstOrNull { it.isNotBlank() }.orEmpty())
    }
    val profiles = profileColumns(sampleDataRows, colCount)

    // --- 第一步：数据驱动识别“采样点列”与“左侧分类/物种区块” ---
    val isClassicTable1 = paddedHeader.size > 6 &&
        paddedHeader.subList(0, 6).all { it.isBlank() || it.contains("名称") } &&
        paddedHeader[6].isNotBlank() &&
        profiles.getOrNull(0)?.groupRatio.let { (it ?: 0.0) >= 0.4 }

    val isClassicSimple = !isClassicTable1 &&
        paddedHeader.getOrNull(0)?.contains("名称") == true &&
        paddedHeader.size > 2 &&
        paddedHeader[1].isBlank() &&
        paddedHeader[2].isNotBlank()

    var colLvl1 = roles.indexOf(ColRole.Lvl1).takeIf { it >= 0 }
    var colLvl2 = roles.indexOf(ColRole.Lvl2).takeIf { it >= 0 }
    var colLvl3 = roles.indexOf(ColRole.Lvl3).takeIf { it >= 0 }
    var colLvl4 = roles.indexOf(ColRole.Lvl4).takeIf { it >= 0 }
    var colLvl5 = roles.indexOf(ColRole.Lvl5).takeIf { it >= 0 }
    var colSpecies = roles.indexOf(ColRole.SpeciesName).takeIf { it >= 0 }
    var colLatin = roles.indexOf(ColRole.LatinName).takeIf { it >= 0 }
    val colWet = roles.indexOf(ColRole.WetWeight).takeIf { it >= 0 }

    val metaCols = mutableSetOf<Int>()

    if (isClassicTable1) {
        colLvl1 = 0; colLvl2 = 1; colLvl3 = 2; colLvl4 = 3; colLvl5 = 4; colSpecies = 5
        metaCols += listOf(0, 1, 2, 3, 4, 5)
    } else if (isClassicSimple) {
        colLvl1 = 0; colSpecies = 1
        metaCols += listOf(0, 1)
    } else {
        for (c in paddedHeader.indices) {
            if (roles[c] != null) metaCols += c
        }

        val firstNumericPointCol = (0 until colCount).firstOrNull { c ->
            val r = roles[c]
            val p = profiles[c]
            r != ColRole.Ignore &&
                r != ColRole.WetWeight &&
                r != ColRole.LatinName &&
                !isSummaryColumnHeader(paddedHeader[c]) &&
                paddedHeader[c].isNotBlank() &&
                p.nonEmptyCount > 0 &&
                (p.numericRatio >= 0.55 || p.presencePlusRatio >= 0.5) &&
                p.groupRatio < 0.2
        }

        val leftBoundary = firstNumericPointCol ?: firstHeaderTextCol.takeIf { it > 0 } ?: minOf(colCount, 6)
        for (c in 0 until leftBoundary) {
            val r = roles[c]
            val p = profiles[c]
            if (r == ColRole.Ignore || r == ColRole.WetWeight) continue
            if (p.groupRatio >= 0.45) {
                colLvl1 = c
                if (colSpecies == c) colSpecies = null
                metaCols += c
                continue
            }
            if (p.latinRatio >= 0.5 && colLatin == null) {
                colLatin = c
                if (colSpecies == c) colSpecies = null
                metaCols += c
                continue
            }
            if (p.endsWithClassRatio >= 0.4 && colLvl2 == null) { colLvl2 = c; metaCols += c }
            if (p.endsWithOrderRatio >= 0.4 && colLvl3 == null) { colLvl3 = c; metaCols += c }
            if (p.endsWithFamilyRatio >= 0.4 && colLvl4 == null) { colLvl4 = c; metaCols += c }
            if (p.endsWithGenusRatio >= 0.4 && colLvl5 == null) { colLvl5 = c; metaCols += c }
            if (paddedHeader[c].isBlank() && p.nonEmptyCount > 0 && p.numericRatio < 0.5) {
                metaCols += c
            }
        }

        val currentSpProfile = colSpecies?.let { profiles.getOrNull(it) }
        val needReinferSpecies = colSpecies == null ||
            colSpecies == colLvl1 ||
            colSpecies == colLatin ||
            (currentSpProfile != null && currentSpProfile.groupRatio >= 0.45)

        if (needReinferSpecies) {
            val taxSet = setOfNotNull(colLvl1, colLvl2, colLvl3, colLvl4, colLvl5, colLatin, colWet)
            val candidates = (0 until leftBoundary).filter { c ->
                val r = roles[c]
                val p = profiles[c]
                r != ColRole.Ignore &&
                    r != ColRole.WetWeight &&
                    c !in taxSet &&
                    p.nonEmptyCount > 0 &&
                    p.numericRatio < 0.5 &&
                    p.groupRatio < 0.45 &&
                    p.latinRatio < 0.5
            }
            val bestSpeciesCol = candidates.maxWithOrNull(
                compareBy<Int> { profiles[it].distinctNonGroupTextCount }.thenBy { it },
            ) ?: (0 until leftBoundary).lastOrNull { c ->
                val p = profiles[c]
                roles[c] != ColRole.Ignore && roles[c] != ColRole.WetWeight && c != colLatin && p.nonEmptyCount > 0 && p.numericRatio < 0.5
            } ?: 0

            colSpecies = bestSpeciesCol
            metaCols += bestSpeciesCol
        }

        val spIdx = colSpecies ?: 0
        for (c in 0..spIdx) {
            if (c < leftBoundary) metaCols += c
        }
    }

    // --- 第二步：确定采样点列 ---
    val pointCols = mutableListOf<Pair<Int, String>>()
    val seenPointLabels = LinkedHashMap<String, MutableList<Int>>()
    for (c in paddedHeader.indices) {
        if (c in metaCols) continue
        val label = normalizeCellString(paddedHeader[c])
        if (label.isBlank() || isSummaryColumnHeader(label)) continue
        pointCols += c to label
        seenPointLabels.getOrPut(label) { mutableListOf() } += c
    }

    val countColFallback = roles.indexOf(ColRole.CountValue).takeIf { it >= 0 }
    if (pointCols.isEmpty() && countColFallback != null) {
        val fallbackLabel = sheetName?.trim()?.takeIf { it.isNotBlank() } ?: "1"
        pointCols += countColFallback to fallbackLabel
        seenPointLabels.getOrPut(fallbackLabel) { mutableListOf() } += countColFallback
    }

    if (pointCols.isEmpty()) {
        throw IllegalArgumentException("未识别到任何采样点列（表头行第 ${bestHeaderRow + 1} 行未找到有效点位名）")
    }

    val warnings = mutableListOf<String>()
    val uniqueLabels = seenPointLabels.keys.toList()
    if (uniqueLabels.size < pointCols.size) {
        warnings += "检测到重复采样点列名，已自动合并同名点位计数"
    }
    val hasPresenceMatrix = pointCols.any { (c, _) -> (profiles.getOrNull(c)?.presencePlusRatio ?: 0.0) >= 0.5 }
    if (hasPresenceMatrix) {
        warnings += "检测到分布表“+”标记，已按出现=1导入（如需真实计数请改导计数表）"
    }

    val points = uniqueLabels.map { label ->
        val cols = seenPointLabels[label].orEmpty()
        val vc = concRowIdx?.let { r -> cols.firstNotNullOfOrNull { c -> parseSmartNumber(grid.getOrNull(r)?.getOrNull(c)) } }
            ?.takeIf { it > 0 }
        val vo = origRowIdx?.let { r -> cols.firstNotNullOfOrNull { c -> parseSmartNumber(grid.getOrNull(r)?.getOrNull(c)) } }
            ?.takeIf { it > 0 }
            ?: defaultVOrigL
        val (site, depthM) = resolveSiteAndDepthForPoint(label = label, site = null, depthM = null)
        Point(id = newId(), label = label, vConcMl = vc, vOrigL = vo, site = site, depthM = depthM)
    }

    // --- 第三步：逐行提取物种与分类 ---
    var curLvl1 = ""
    var curLvl2 = ""
    var curLvl3 = ""
    var curLvl4 = ""
    var curLvl5 = ""

    val speciesMap = LinkedHashMap<String, Species>()
    var mergedDuplicateSpecies = 0
    val leftFallbackCols = (0 until colCount).filter { c ->
        c in metaCols && c != colLvl1 && c != colLatin && c != colWet && roles[c] != ColRole.Ignore
    }.sortedDescending()

    for (r in dataStartRow until grid.size) {
        val row = grid[r]
        if (row.all { it.isBlank() }) continue

        val firstNonEmpty = row.firstOrNull { it.isNotBlank() }.orEmpty()
        var rawSpeciesCell = colSpecies?.let { row.getOrNull(it) }.orEmpty().trim()
        if (isSummaryText(firstNonEmpty) || isSummaryText(rawSpeciesCell)) {
            if (speciesMap.isNotEmpty()) break else continue
        }

        val t1 = colLvl1?.let { row.getOrNull(it) }.orEmpty().trim()
        val t2 = colLvl2?.let { row.getOrNull(it) }.orEmpty().trim()
        val t3 = colLvl3?.let { row.getOrNull(it) }.orEmpty().trim()
        val t4 = colLvl4?.let { row.getOrNull(it) }.orEmpty().trim()
        val t5 = colLvl5?.let { row.getOrNull(it) }.orEmpty().trim()

        if (t1.isNotBlank()) {
            curLvl1 = normalizeLvl1Name(t1)
            curLvl2 = ""; curLvl3 = ""; curLvl4 = ""; curLvl5 = ""
        }
        if (t2.isNotBlank()) {
            curLvl2 = t2; curLvl3 = ""; curLvl4 = ""; curLvl5 = ""
        }
        if (t3.isNotBlank()) {
            curLvl3 = t3; curLvl4 = ""; curLvl5 = ""
        }
        if (t4.isNotBlank()) {
            curLvl4 = t4; curLvl5 = ""
        }
        if (t5.isNotBlank()) {
            curLvl5 = t5
        }

        val rowCounts = LinkedHashMap<String, Int>()
        var rowTotalCount = 0
        for (p in points) {
            val cols = seenPointLabels[p.label].orEmpty()
            val sum = cols.sumOf { c -> parseSmartCount(row.getOrNull(c)) }
            rowCounts[p.id] = sum
            rowTotalCount += sum
        }

        if (rawSpeciesCell.isBlank() && rowTotalCount > 0) {
            rawSpeciesCell = leftFallbackCols.firstNotNullOfOrNull { c ->
                val v = row.getOrNull(c).orEmpty().trim()
                if (v.isNotBlank() && !isBroadGroupToken(v) && !isPureNumericLike(v) && !isMostlyLatin(v)) v else null
            }.orEmpty()
        }

        if (isBroadGroupToken(rawSpeciesCell)) {
            curLvl1 = normalizeLvl1Name(rawSpeciesCell)
            if (rowTotalCount == 0) continue
        }

        if (rawSpeciesCell.isBlank()) continue
        val (rawSpecies, inlineLatin) = splitInlineSpeciesAndLatin(rawSpeciesCell)
        if (rawSpecies.isBlank()) continue

        val latin = colLatin?.let { row.getOrNull(it) }.orEmpty().trim().ifBlank { inlineLatin }
        val wet = colWet?.let { parseSmartNumber(row.getOrNull(it)) }?.takeIf { it > 0 }
        val existing = speciesMap[rawSpecies]
        if (existing == null) {
            speciesMap[rawSpecies] = Species(
                id = newId(),
                nameCn = rawSpecies,
                nameLatin = latin,
                taxonomy = Taxonomy(lvl1 = curLvl1, lvl2 = curLvl2, lvl3 = curLvl3, lvl4 = curLvl4, lvl5 = curLvl5),
                avgWetWeightMg = wet,
                countsByPointId = rowCounts,
            )
        } else {
            mergedDuplicateSpecies += 1
            val mergedCounts = points.associate { p ->
                p.id to ((existing.countsByPointId[p.id] ?: 0) + (rowCounts[p.id] ?: 0))
            }
            speciesMap[rawSpecies] = existing.copy(
                nameLatin = existing.nameLatin.ifBlank { latin },
                avgWetWeightMg = existing.avgWetWeightMg ?: wet,
                countsByPointId = mergedCounts,
            )
        }
    }

    if (speciesMap.isEmpty()) {
        throw IllegalArgumentException("已识别到 ${points.size} 个点位，但未解析到有效物种行")
    }
    if (mergedDuplicateSpecies > 0) {
        warnings += "检测到 $mergedDuplicateSpecies 条同名物种，已自动合并并累加计数"
    }
    if (concRowIdx == null) {
        warnings += "未检测到浓缩体积行，导入后可在「采样点」页批量补充浓缩体积（mL）"
    }

    val enableStrat = points
        .filter { it.depthM != null && !it.site.isNullOrBlank() }
        .groupBy { it.site!!.trim() }
        .any { (_, list) -> list.size >= 2 }

    val topTitleCell = if (bestHeaderRow > 0) {
        grid.take(bestHeaderRow).firstNotNullOfOrNull { row -> row.firstOrNull { it.isNotBlank() } }.orEmpty()
    } else {
        ""
    }
    val titlePrefix = cleanTitlePrefix(topTitleCell.ifBlank { titleHint })
    val formatLabel = when {
        isClassicTable1 -> "表1格式（浮游动物计数）"
        isClassicSimple -> "简表格式（四大类+物种）"
        hasPresenceMatrix -> "表2分布表（+ 标记）"
        else -> "智能宽表（已自动识别物种列第 ${(colSpecies ?: 0) + 1} 列）"
    }

    val now = nowIso()
    return SmartImportResult(
        dataset = Dataset(
            id = newId(),
            titlePrefix = titlePrefix,
            createdAt = now,
            updatedAt = now,
            points = points,
            species = speciesMap.values.toList(),
            stratification = StratificationConfig(enabled = enableStrat),
        ),
        formatLabel = formatLabel,
        sheetName = sheetName,
        warnings = warnings,
    )
}

internal fun mergeMultiSheetSinglePointResults(
    sheetResults: List<SmartImportResult>,
    titleHint: String,
): SmartImportResult? {
    if (sheetResults.size < 2) return null
    if (sheetResults.any { it.dataset.points.size != 1 }) return null

    val points = mutableListOf<Point>()
    val speciesMap = LinkedHashMap<String, Species>()
    val countsBySpecies = LinkedHashMap<String, MutableMap<String, Int>>()

    for (res in sheetResults) {
        val rawPoint = res.dataset.points.first()
        val label = res.sheetName?.trim().takeIf { !it.isNullOrBlank() } ?: rawPoint.label
        val (site, depthM) = resolveSiteAndDepthForPoint(label = label, site = rawPoint.site, depthM = rawPoint.depthM)
        val point = rawPoint.copy(id = newId(), label = label, site = site, depthM = depthM)
        points += point

        for (sp in res.dataset.species) {
            val cnt = sp.countsByPointId.values.sum()
            val map = countsBySpecies.getOrPut(sp.nameCn) { LinkedHashMap() }
            map[point.id] = (map[point.id] ?: 0) + cnt
            val existing = speciesMap[sp.nameCn]
            if (existing == null) {
                speciesMap[sp.nameCn] = sp.copy(id = newId(), countsByPointId = emptyMap())
            } else {
                speciesMap[sp.nameCn] = existing.copy(
                    nameLatin = existing.nameLatin.ifBlank { sp.nameLatin },
                    avgWetWeightMg = existing.avgWetWeightMg ?: sp.avgWetWeightMg,
                )
            }
        }
    }

    val mergedSpecies = speciesMap.values.map { sp ->
        sp.copy(countsByPointId = points.associate { p -> p.id to (countsBySpecies[sp.nameCn]?.get(p.id) ?: 0) })
    }
    val now = nowIso()
    return SmartImportResult(
        dataset = Dataset(
            id = newId(),
            titlePrefix = cleanTitlePrefix(titleHint),
            createdAt = now,
            updatedAt = now,
            points = points,
            species = mergedSpecies,
        ),
        formatLabel = "多工作表分点位合并（${points.size} 个工作表）",
        sheetName = points.joinToString(" / ") { it.label }.take(40),
        warnings = listOf("已自动将 ${points.size} 个单点位工作表按工作表名合并为一个数据集"),
    )
}

/**
 * 提取任意文件（Excel / CSV / TSV / TXT）的带精确列标摘要，供 2026 年末大上下文云端 AI 清洗使用（默认上限 200,000 字符）。
 */
suspend fun extractRawContentForAiCleaning(
    contentResolver: ContentResolver,
    uri: Uri,
    maxChars: Int = 200_000,
): ExtractedFilePreview = withContext(Dispatchers.IO) {
    val displayName = queryDisplayName(contentResolver, uri).ifBlank { "未命名文件" }
    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: throw IllegalArgumentException("无法读取所选文件")
    if (bytes.isEmpty()) throw IllegalArgumentException("所选文件为空（0 字节）")

    val lowerName = displayName.lowercase()
    val looksLikeText = lowerName.endsWith(".csv") || lowerName.endsWith(".tsv") || lowerName.endsWith(".txt")

    val fullText = if (!looksLikeText) {
        val excelText = runCatching {
            ByteArrayInputStream(bytes).use { input ->
                val wb = WorkbookFactory.create(input)
                try {
                    val formatter = DataFormatter()
                    val evaluator = runCatching { wb.creationHelper.createFormulaEvaluator() }.getOrNull()
                    buildString {
                        for (sIdx in 0 until minOf(wb.numberOfSheets, 12)) {
                            val sheet = wb.getSheetAt(sIdx)
                            val grid = sheetToGrid(sheet, formatter, evaluator)
                            val nonEmpty = grid.withIndex().filter { (_, r) -> r.any { it.isNotBlank() } }
                            if (nonEmpty.isEmpty()) continue
                            appendLine("=== 工作表：${sheet.sheetName} ===")
                            for ((rowIdx, row) in nonEmpty.take(2000)) {
                                // 使用显式列字母（如 G=SS1 | H=SS2），彻底杜绝左侧合并空列导致 AI 对齐错位！
                                val cells = row.withIndex()
                                    .filter { (_, v) -> v.isNotBlank() }
                                    .joinToString(" | ") { (cIdx, v) -> "${colIndexToExcelLetters(cIdx)}=$v" }
                                if (cells.isNotBlank()) appendLine("R${rowIdx + 1}: $cells")
                            }
                            appendLine()
                        }
                    }.trim()
                } finally {
                    wb.close()
                }
            }
        }.getOrNull()
        excelText?.takeIf { it.isNotBlank() } ?: decodeTextBytes(bytes)
    } else {
        decodeTextBytes(bytes)
    }

    val truncated = fullText.length > maxChars
    val clipped = if (truncated) fullText.take(maxChars) + "\n…（内容较长，已截断前 $maxChars 字符）" else fullText
    ExtractedFilePreview(
        displayName = displayName,
        textContent = clipped,
        truncated = truncated,
    )
}

suspend fun importDatasetSmart(
    contentResolver: ContentResolver,
    uri: Uri,
    defaultVOrigL: Double,
): SmartImportResult = withContext(Dispatchers.IO) {
    val displayName = queryDisplayName(contentResolver, uri)
    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: throw IllegalArgumentException("无法读取所选文件")
    if (bytes.isEmpty()) throw IllegalArgumentException("所选文件为空（0 字节）")

    val lowerName = displayName.lowercase()
    val looksLikeText = lowerName.endsWith(".csv") || lowerName.endsWith(".tsv") || lowerName.endsWith(".txt")

    if (!looksLikeText) {
        val excelResult = runCatching {
            ByteArrayInputStream(bytes).use { input ->
                val wb = WorkbookFactory.create(input)
                try {
                    val formatter = DataFormatter()
                    val evaluator = runCatching { wb.creationHelper.createFormulaEvaluator() }.getOrNull()
                    val allSheets = (0 until wb.numberOfSheets).map { wb.getSheetAt(it) }
                    val orderedSheets = allSheets.sortedByDescending { s ->
                        val n = s.sheetName.lowercase()
                        when {
                            n.contains("浮游动物计数") -> 100
                            n.contains("计数") || n.contains("count") -> 80
                            n.contains("浮游动物") || n.contains("data") || n.contains("原始") -> 50
                            n.contains("说明") || n.contains("备注") -> -20
                            else -> 10
                        }
                    }

                    val singlePointSheetResults = mutableListOf<SmartImportResult>()
                    var lastError: Throwable? = null
                    for (sheet in orderedSheets) {
                        val nameLower = sheet.sheetName.lowercase()
                        if (nameLower.contains("说明") || nameLower.contains("备注")) continue
                        val grid = sheetToGrid(sheet, formatter, evaluator)
                        val parsed = runCatching {
                            parseDatasetFromGrid(
                                grid = grid,
                                titleHint = displayName,
                                defaultVOrigL = defaultVOrigL,
                                sheetName = sheet.sheetName,
                            )
                        }
                        if (parsed.isSuccess) {
                            val r = parsed.getOrThrow()
                            if (r.dataset.points.size >= 2 || orderedSheets.size == 1) {
                                return@use r
                            }
                            singlePointSheetResults += r
                        } else {
                            lastError = parsed.exceptionOrNull()
                        }
                    }

                    mergeMultiSheetSinglePointResults(singlePointSheetResults, displayName)?.let { return@use it }
                    singlePointSheetResults.firstOrNull()?.let { return@use it }

                    throw (lastError ?: IllegalArgumentException("工作簿中未找到可导入的计数数据"))
                } finally {
                    wb.close()
                }
            }
        }
        if (excelResult.isSuccess) return@withContext excelResult.getOrThrow()

        val textAttempt = runCatching {
            parseDatasetFromText(
                text = decodeTextBytes(bytes),
                titleHint = displayName,
                defaultVOrigL = defaultVOrigL,
            )
        }
        if (textAttempt.isSuccess) return@withContext textAttempt.getOrThrow()
        throw (excelResult.exceptionOrNull() ?: IllegalArgumentException("无法解析该表格文件"))
    }

    parseDatasetFromText(
        text = decodeTextBytes(bytes),
        titleHint = displayName,
        defaultVOrigL = defaultVOrigL,
    )
}
