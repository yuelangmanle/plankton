package com.plankton.one102.export

import com.plankton.one102.domain.BiomassCell
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.DatasetCalc
import com.plankton.one102.domain.ExcelMetadataConfig
import com.plankton.one102.domain.LVL1_ORDER
import com.plankton.one102.domain.LibraryMeta
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.calcDataset
import com.plankton.one102.domain.normalizeLvl1Name
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.xssf.streaming.SXSSFWorkbook
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.Optional

data class WetWeightExportRow(
    val nameCn: String,
    val nameLatin: String?,
    val wetWeightMg: Double,
    val group: String?,
    val sub: String?,
    val sourceLabel: String,
)

/**
 * 解析常见日期/时间字符串为 Date，用于写入 Excel 核心属性（创建日期 / 修改日期）。
 */
fun parseExcelMetadataDate(raw: String?): Date? {
    val text = raw?.trim().orEmpty()
    if (text.isBlank()) return null

    // ISO-8601 Instant
    runCatching { Instant.parse(text) }.getOrNull()?.let { return Date.from(it) }

    val normalized = text
        .replace('/', '-')
        .replace('年', '-')
        .replace('月', '-')
        .replace("日", "")
        .replace('T', ' ')
        .trim()

    val dateTimePatterns = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy-M-d H:mm:ss",
        "yyyy-M-d H:mm",
    )
    for (p in dateTimePatterns) {
        runCatching {
            val ldt = LocalDateTime.parse(normalized, DateTimeFormatter.ofPattern(p, Locale.CHINA))
            Date.from(ldt.atZone(ZoneId.systemDefault()).toInstant())
        }.getOrNull()?.let { return it }
    }

    val datePatterns = listOf("yyyy-MM-dd", "yyyy-M-d")
    for (p in datePatterns) {
        runCatching {
            val ld = LocalDate.parse(normalized, DateTimeFormatter.ofPattern(p, Locale.CHINA))
            Date.from(ld.atStartOfDay(ZoneId.systemDefault()).toInstant())
        }.getOrNull()?.let { return it }
    }

    return runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { isLenient = false }.parse(normalized)
    }.getOrNull()
}

/**
 * 统一处理 Excel 元数据清理与自定义属性写入（作者、最后修改人、创建日期、修改日期、标题、主题、关键词、备注、单位等）。
 */
fun applyWorkbookMetadata(
    wb: Workbook,
    metadata: ExcelMetadataConfig?,
    libraryMeta: LibraryMeta?,
) {
    val xssf = when (wb) {
        is XSSFWorkbook -> wb
        is SXSSFWorkbook -> wb.xssfWorkbook
        else -> null
    } ?: return

    val cfg = metadata ?: ExcelMetadataConfig()
    val core = xssf.properties.coreProperties
    val ext = xssf.properties.extendedProperties
    val custom = xssf.properties.customProperties

    if (cfg.cleanMetadata) {
        runCatching { core.creator = "" }
        runCatching { core.lastModifiedByUser = "" }
        runCatching { core.title = "" }
        runCatching { core.setSubjectProperty("") }
        runCatching { core.keywords = "" }
        runCatching { core.description = "" }
        runCatching { core.category = "" }
        runCatching { core.contentStatus = "" }
        runCatching { core.identifier = "" }
        runCatching { core.setCreated(Optional.empty()) }
        runCatching { core.setModified(Optional.empty()) }
        runCatching { core.setLastPrinted(Optional.empty()) }
        runCatching {
            val underlying = ext.underlyingProperties
            underlying.application = ""
            underlying.appVersion = ""
            underlying.company = ""
            underlying.manager = ""
            underlying.template = ""
        }
        runCatching {
            val underlying = custom.underlyingProperties
            while (underlying.sizeOfPropertyArray() > 0) {
                underlying.removeProperty(0)
            }
        }
    }

    if (cfg.author.isNotBlank()) runCatching { core.creator = cfg.author.trim() }
    if (cfg.lastModifiedBy.isNotBlank()) runCatching { core.lastModifiedByUser = cfg.lastModifiedBy.trim() }
    if (cfg.title.isNotBlank()) runCatching { core.title = cfg.title.trim() }
    if (cfg.subject.isNotBlank()) runCatching { core.setSubjectProperty(cfg.subject.trim()) }
    if (cfg.keywords.isNotBlank()) runCatching { core.keywords = cfg.keywords.trim() }
    if (cfg.description.isNotBlank()) runCatching { core.description = cfg.description.trim() }
    if (cfg.company.isNotBlank()) {
        runCatching { ext.underlyingProperties.company = cfg.company.trim() }
    }
    parseExcelMetadataDate(cfg.createdAt)?.let { date ->
        runCatching { core.setCreated(Optional.of(date)) }
    }
    parseExcelMetadataDate(cfg.modifiedAt)?.let { date ->
        runCatching { core.setModified(Optional.of(date)) }
    }

    // 仅在未开启清理且未勾选剥离内部库属性时，才写入库版本追踪属性
    if (libraryMeta != null && !cfg.cleanMetadata && !cfg.stripLibraryCustomProps) {
        fun putCustom(name: String, value: String) {
            runCatching {
                if (!custom.contains(name)) {
                    custom.addProperty(name, value)
                }
            }
        }
        putCustom("taxonomy_version", libraryMeta.taxonomyVersion.toString())
        putCustom("taxonomy_custom_count", libraryMeta.taxonomyCustomCount.toString())
        putCustom("taxonomy_updated_at", libraryMeta.taxonomyUpdatedAt.orEmpty())
        putCustom("wetweight_version", libraryMeta.wetWeightVersion.toString())
        putCustom("wetweight_custom_count", libraryMeta.wetWeightCustomCount.toString())
        putCustom("wetweight_updated_at", libraryMeta.wetWeightUpdatedAt.orEmpty())
        putCustom("alias_source", libraryMeta.aliasSource)
        putCustom("alias_count", libraryMeta.aliasCount.toString())
        putCustom("alias_updated_at", libraryMeta.aliasUpdatedAt.orEmpty())
    }
}

/**
 * 导出平均湿重工作簿：
 * - Sheet 1：当前数据集物种平均湿重（按四大类排序，含总计数与湿重状态）
 * - Sheet 2：当前湿重库完整清单（如提供 libraryEntries）
 */
fun fillWetWeightWorkbook(
    wb: Workbook,
    dataset: Dataset,
    libraryEntries: List<WetWeightExportRow> = emptyList(),
    formatted: Boolean = true,
) {
    val headerStyle = if (formatted) {
        val font = wb.createFont().apply {
            fontName = "宋体"
            fontHeightInPoints = 11
            bold = true
        }
        wb.createCellStyle().apply {
            setFont(font)
            alignment = HorizontalAlignment.CENTER
            verticalAlignment = VerticalAlignment.CENTER
            fillForegroundColor = IndexedColors.LIGHT_CORNFLOWER_BLUE.index
            fillPattern = FillPatternType.SOLID_FOREGROUND
            borderTop = BorderStyle.THIN
            borderBottom = BorderStyle.THIN
            borderLeft = BorderStyle.THIN
            borderRight = BorderStyle.THIN
        }
    } else null

    val textStyle = if (formatted) {
        val font = wb.createFont().apply {
            fontName = "宋体"
            fontHeightInPoints = 11
        }
        wb.createCellStyle().apply {
            setFont(font)
            alignment = HorizontalAlignment.LEFT
            verticalAlignment = VerticalAlignment.CENTER
            borderTop = BorderStyle.THIN
            borderBottom = BorderStyle.THIN
            borderLeft = BorderStyle.THIN
            borderRight = BorderStyle.THIN
        }
    } else null

    val numStyle = if (formatted) {
        val font = wb.createFont().apply {
            fontName = "Times New Roman"
            fontHeightInPoints = 11
        }
        wb.createCellStyle().apply {
            setFont(font)
            alignment = HorizontalAlignment.RIGHT
            verticalAlignment = VerticalAlignment.CENTER
            borderTop = BorderStyle.THIN
            borderBottom = BorderStyle.THIN
            borderLeft = BorderStyle.THIN
            borderRight = BorderStyle.THIN
        }
    } else null

    fun applyStyle(cell: Cell, style: org.apache.poi.ss.usermodel.CellStyle?) {
        if (style != null) cell.cellStyle = style
    }

    // --- Sheet 1: 当前数据集物种平均湿重 ---
    val ws1 = wb.createSheet("数据集平均湿重")
    val headers1 = listOf("序号", "大类", "纲", "目", "科", "属", "物种中文名", "拉丁名", "平均湿重(mg/个)", "总计数", "湿重状态")
    val headerRow1 = ws1.createRow(0)
    headers1.forEachIndexed { idx, title ->
        val cell = headerRow1.createCell(idx)
        cell.setCellValue(title)
        applyStyle(cell, headerStyle)
    }

    val orderIndex = LVL1_ORDER.withIndex().associate { it.value to it.index }
    val sortedSpecies = dataset.species.sortedWith(
        compareBy<Species> {
            val key = normalizeLvl1Name(it.taxonomy.lvl1).ifBlank { "未分类" }
            orderIndex[key] ?: Int.MAX_VALUE
        }.thenBy { normalizeLvl1Name(it.taxonomy.lvl1) }.thenBy { it.nameCn },
    )

    sortedSpecies.forEachIndexed { idx, sp ->
        val row = ws1.createRow(idx + 1)
        val totalCount = sp.countsByPointId.values.sum()
        val wet = sp.avgWetWeightMg
        val status = when {
            wet != null && wet.isFinite() && wet > 0 -> "已填写"
            totalCount > 0 -> "缺失湿重"
            else -> "未计数/空"
        }

        row.createCell(0).apply { setCellValue((idx + 1).toDouble()); applyStyle(this, numStyle) }
        row.createCell(1).apply { setCellValue(normalizeLvl1Name(sp.taxonomy.lvl1)); applyStyle(this, textStyle) }
        row.createCell(2).apply { setCellValue(sp.taxonomy.lvl2.trim()); applyStyle(this, textStyle) }
        row.createCell(3).apply { setCellValue(sp.taxonomy.lvl3.trim()); applyStyle(this, textStyle) }
        row.createCell(4).apply { setCellValue(sp.taxonomy.lvl4.trim()); applyStyle(this, textStyle) }
        row.createCell(5).apply { setCellValue(sp.taxonomy.lvl5.trim()); applyStyle(this, textStyle) }
        row.createCell(6).apply { setCellValue(sp.nameCn.trim()); applyStyle(this, textStyle) }
        row.createCell(7).apply { setCellValue(sp.nameLatin.trim()); applyStyle(this, textStyle) }
        row.createCell(8).apply {
            if (wet != null && wet.isFinite() && wet > 0) setCellValue(wet) else setBlank()
            applyStyle(this, numStyle)
        }
        row.createCell(9).apply { setCellValue(totalCount.toDouble()); applyStyle(this, numStyle) }
        row.createCell(10).apply { setCellValue(status); applyStyle(this, textStyle) }
    }

    if (formatted) {
        val widths1 = listOf(8, 12, 14, 14, 14, 14, 22, 24, 18, 10, 12)
        widths1.forEachIndexed { idx, w -> ws1.setColumnWidth(idx, w * 256) }
    }

    // --- Sheet 2: 当前湿重库完整清单 ---
    if (libraryEntries.isNotEmpty()) {
        val ws2 = wb.createSheet("湿重库参考清单")
        val headers2 = listOf("序号", "大类", "亚类/科", "物种中文名", "拉丁名", "平均湿重(mg/个)", "来源")
        val headerRow2 = ws2.createRow(0)
        headers2.forEachIndexed { idx, title ->
            val cell = headerRow2.createCell(idx)
            cell.setCellValue(title)
            applyStyle(cell, headerStyle)
        }
        val sortedLib = libraryEntries.sortedWith(
            compareBy<WetWeightExportRow> {
                val key = normalizeLvl1Name(it.group.orEmpty()).ifBlank { "未分类" }
                orderIndex[key] ?: Int.MAX_VALUE
            }.thenBy { it.nameCn },
        )
        sortedLib.forEachIndexed { idx, item ->
            val row = ws2.createRow(idx + 1)
            row.createCell(0).apply { setCellValue((idx + 1).toDouble()); applyStyle(this, numStyle) }
            row.createCell(1).apply { setCellValue(normalizeLvl1Name(item.group.orEmpty())); applyStyle(this, textStyle) }
            row.createCell(2).apply { setCellValue(item.sub.orEmpty().trim()); applyStyle(this, textStyle) }
            row.createCell(3).apply { setCellValue(item.nameCn.trim()); applyStyle(this, textStyle) }
            row.createCell(4).apply { setCellValue(item.nameLatin.orEmpty().trim()); applyStyle(this, textStyle) }
            row.createCell(5).apply { setCellValue(item.wetWeightMg); applyStyle(this, numStyle) }
            row.createCell(6).apply { setCellValue(item.sourceLabel); applyStyle(this, textStyle) }
        }
        if (formatted) {
            val widths2 = listOf(8, 12, 16, 22, 24, 18, 14)
            widths2.forEachIndexed { idx, w -> ws2.setColumnWidth(idx, w * 256) }
        }
    }
}

/**
 * 从「数据库 / 湿重库」导出指定筛选后的平均湿重清单（支持单选、多选、全选、内置库/自建库，并应用元数据配置）。
 */
fun buildDatabaseWetWeightExportBytes(
    rows: List<WetWeightExportRow>,
    sheetTitle: String = "平均湿重库",
    formatted: Boolean = true,
    metadata: ExcelMetadataConfig? = null,
): ByteArray {
    val wb = XSSFWorkbook()
    try {
        val headerStyle = if (formatted) {
            val font = wb.createFont().apply {
                fontName = "宋体"
                fontHeightInPoints = 11
                bold = true
            }
            wb.createCellStyle().apply {
                setFont(font)
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
                fillForegroundColor = IndexedColors.LIGHT_CORNFLOWER_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
                borderTop = BorderStyle.THIN
                borderBottom = BorderStyle.THIN
                borderLeft = BorderStyle.THIN
                borderRight = BorderStyle.THIN
            }
        } else null

        val textStyle = if (formatted) {
            val font = wb.createFont().apply {
                fontName = "宋体"
                fontHeightInPoints = 11
            }
            wb.createCellStyle().apply {
                setFont(font)
                alignment = HorizontalAlignment.LEFT
                verticalAlignment = VerticalAlignment.CENTER
                borderTop = BorderStyle.THIN
                borderBottom = BorderStyle.THIN
                borderLeft = BorderStyle.THIN
                borderRight = BorderStyle.THIN
            }
        } else null

        val numStyle = if (formatted) {
            val font = wb.createFont().apply {
                fontName = "Times New Roman"
                fontHeightInPoints = 11
            }
            wb.createCellStyle().apply {
                setFont(font)
                alignment = HorizontalAlignment.RIGHT
                verticalAlignment = VerticalAlignment.CENTER
                borderTop = BorderStyle.THIN
                borderBottom = BorderStyle.THIN
                borderLeft = BorderStyle.THIN
                borderRight = BorderStyle.THIN
            }
        } else null

        fun applyStyle(cell: Cell, style: org.apache.poi.ss.usermodel.CellStyle?) {
            if (style != null) cell.cellStyle = style
        }

        val safeSheetName = sheetTitle.replace(Regex("""[\\/*?:\[\]]"""), "_").take(30).ifBlank { "平均湿重库" }
        val ws = wb.createSheet(safeSheetName)
        val headers = listOf("序号", "大类", "亚类/科", "物种中文名", "拉丁名", "平均湿重(mg/个)", "来源")
        val headerRow = ws.createRow(0)
        headers.forEachIndexed { idx, title ->
            headerRow.createCell(idx).apply {
                setCellValue(title)
                applyStyle(this, headerStyle)
            }
        }

        val orderIndex = LVL1_ORDER.withIndex().associate { it.value to it.index }
        val sorted = rows.sortedWith(
            compareBy<WetWeightExportRow> {
                val key = normalizeLvl1Name(it.group.orEmpty()).ifBlank { "未分类" }
                orderIndex[key] ?: Int.MAX_VALUE
            }.thenBy { it.nameCn },
        )
        sorted.forEachIndexed { idx, item ->
            val row = ws.createRow(idx + 1)
            row.createCell(0).apply { setCellValue((idx + 1).toDouble()); applyStyle(this, numStyle) }
            row.createCell(1).apply { setCellValue(normalizeLvl1Name(item.group.orEmpty())); applyStyle(this, textStyle) }
            row.createCell(2).apply { setCellValue(item.sub.orEmpty().trim()); applyStyle(this, textStyle) }
            row.createCell(3).apply { setCellValue(item.nameCn.trim()); applyStyle(this, textStyle) }
            row.createCell(4).apply { setCellValue(item.nameLatin.orEmpty().trim()); applyStyle(this, textStyle) }
            row.createCell(5).apply { setCellValue(item.wetWeightMg); applyStyle(this, numStyle) }
            row.createCell(6).apply { setCellValue(item.sourceLabel); applyStyle(this, textStyle) }
        }

        if (formatted) {
            val widths = listOf(8, 12, 16, 22, 24, 18, 16)
            widths.forEachIndexed { idx, w -> ws.setColumnWidth(idx, w * 256) }
        }

        applyWorkbookMetadata(wb, metadata, libraryMeta = null)
        val out = java.io.ByteArrayOutputStream()
        wb.write(out)
        return out.toByteArray()
    } finally {
        wb.close()
    }
}

/**
 * 纯数据（无格式、无合并单元格、无样式）模式：适合直接导入 R / Python / SPSS 或 Excel 透视表。
 */
fun fillUnformattedTable1Workbook(
    wb: Workbook,
    dataset: Dataset,
    calcOverride: DatasetCalc? = null,
) {
    val calc = calcOverride ?: calcDataset(dataset)
    val points = dataset.points
    val orderIndex = LVL1_ORDER.withIndex().associate { it.value to it.index }
    val species = dataset.species.sortedWith(
        compareBy<Species> {
            val key = normalizeLvl1Name(it.taxonomy.lvl1).ifBlank { "未分类" }
            orderIndex[key] ?: Int.MAX_VALUE
        }.thenBy { it.nameCn },
    )

    fun writeSheet(
        sheetName: String,
        valueFor: (Species, String) -> Any?,
    ) {
        val ws = wb.createSheet(sheetName)
        val header = ws.createRow(0)
        listOf("大类", "纲", "目", "科", "属", "物种中文名", "拉丁名", "平均湿重(mg/个)").forEachIndexed { i, h ->
            header.createCell(i).setCellValue(h)
        }
        points.forEachIndexed { pi, p ->
            header.createCell(8 + pi).setCellValue(p.label.ifBlank { (pi + 1).toString() })
        }
        val vcRow = ws.createRow(1)
        vcRow.createCell(0).setCellValue("浓缩体积(mL)")
        points.forEachIndexed { pi, p ->
            p.vConcMl?.takeIf { it.isFinite() && it > 0 }?.let { vcRow.createCell(8 + pi).setCellValue(it) }
        }
        val voRow = ws.createRow(2)
        voRow.createCell(0).setCellValue("原水体积(L)")
        points.forEachIndexed { pi, p ->
            if (p.vOrigL.isFinite() && p.vOrigL > 0) voRow.createCell(8 + pi).setCellValue(p.vOrigL)
        }

        species.forEachIndexed { idx, sp ->
            val row = ws.createRow(3 + idx)
            row.createCell(0).setCellValue(normalizeLvl1Name(sp.taxonomy.lvl1))
            row.createCell(1).setCellValue(sp.taxonomy.lvl2.trim())
            row.createCell(2).setCellValue(sp.taxonomy.lvl3.trim())
            row.createCell(3).setCellValue(sp.taxonomy.lvl4.trim())
            row.createCell(4).setCellValue(sp.taxonomy.lvl5.trim())
            row.createCell(5).setCellValue(sp.nameCn.trim())
            row.createCell(6).setCellValue(sp.nameLatin.trim())
            sp.avgWetWeightMg?.takeIf { it.isFinite() && it > 0 }?.let { row.createCell(7).setCellValue(it) }
            points.forEachIndexed { pi, p ->
                when (val v = valueFor(sp, p.id)) {
                    is Number -> row.createCell(8 + pi).setCellValue(v.toDouble())
                    is String -> row.createCell(8 + pi).setCellValue(v)
                }
            }
        }
    }

    writeSheet("浮游动物计数") { sp, pid -> sp.countsByPointId[pid] ?: 0 }
    writeSheet("浮游动物密度") { sp, pid -> calc.perSpeciesByPoint[sp.id]?.get(pid)?.density }
    writeSheet("浮游动物生物量") { sp, pid ->
        when (val b = calc.perSpeciesByPoint[sp.id]?.get(pid)?.biomass) {
            is BiomassCell.Value -> b.mgPerL
            BiomassCell.MissingWetWeight -> "未查到湿重"
            else -> null
        }
    }
    writeSheet("浮游动物多样性指数H") { sp, pid -> calc.perSpeciesByPoint[sp.id]?.get(pid)?.pLnP }
}

fun fillUnformattedTable2Workbook(
    wb: Workbook,
    dataset: Dataset,
    calcOverride: DatasetCalc? = null,
) {
    val calc = calcOverride ?: calcDataset(dataset)
    val points = dataset.points
    val orderIndex = LVL1_ORDER.withIndex().associate { it.value to it.index }
    val species = dataset.species.sortedWith(
        compareBy<Species> {
            val key = normalizeLvl1Name(it.taxonomy.lvl1).ifBlank { "未分类" }
            orderIndex[key] ?: Int.MAX_VALUE
        }.thenBy { it.nameCn },
    )

    fun writeMatrix(sheetName: String, valueFor: (Species, String) -> Any?) {
        val ws = wb.createSheet(sheetName)
        val header = ws.createRow(0)
        header.createCell(0).setCellValue("大类")
        header.createCell(1).setCellValue("物种中文名")
        points.forEachIndexed { pi, p -> header.createCell(2 + pi).setCellValue(p.label.ifBlank { (pi + 1).toString() }) }
        species.forEachIndexed { idx, sp ->
            val row = ws.createRow(1 + idx)
            row.createCell(0).setCellValue(normalizeLvl1Name(sp.taxonomy.lvl1))
            row.createCell(1).setCellValue(sp.nameCn.trim())
            points.forEachIndexed { pi, p ->
                when (val v = valueFor(sp, p.id)) {
                    is Number -> row.createCell(2 + pi).setCellValue(v.toDouble())
                    is String -> row.createCell(2 + pi).setCellValue(v)
                }
            }
        }
    }

    writeMatrix("浮游动物分布") { sp, pid -> if ((sp.countsByPointId[pid] ?: 0) > 0) "+" else "" }
    writeMatrix("浮游动物密度") { sp, pid -> calc.perSpeciesByPoint[sp.id]?.get(pid)?.density }
    writeMatrix("浮游动物生物量") { sp, pid ->
        when (val b = calc.perSpeciesByPoint[sp.id]?.get(pid)?.biomass) {
            is BiomassCell.Value -> b.mgPerL
            BiomassCell.MissingWetWeight -> "未查到湿重"
            else -> null
        }
    }
    writeMatrix("浮游动物优势度") { sp, pid -> calc.perSpeciesByPoint[sp.id]?.get(pid)?.Y }

    val wsDiv = wb.createSheet("浮游动物多样性")
    val hRow = wsDiv.createRow(0)
    hRow.createCell(0).setCellValue("指标")
    points.forEachIndexed { pi, p -> hRow.createCell(1 + pi).setCellValue(p.label.ifBlank { (pi + 1).toString() }) }
    listOf(
        "总数(N)" to { pid: String -> calc.pointIndexById[pid]?.totalCount?.toDouble() },
        "物种数(S)" to { pid: String -> calc.pointIndexById[pid]?.speciesCountS?.toDouble() },
        "H'" to { pid: String -> calc.pointIndexById[pid]?.H },
        "D" to { pid: String -> calc.pointIndexById[pid]?.D },
        "J" to { pid: String -> calc.pointIndexById[pid]?.J },
    ).forEachIndexed { idx, (label, fn) ->
        val row = wsDiv.createRow(1 + idx)
        row.createCell(0).setCellValue(label)
        points.forEachIndexed { pi, p -> fn(p.id)?.takeIf { it.isFinite() }?.let { row.createCell(1 + pi).setCellValue(it) } }
    }
}
