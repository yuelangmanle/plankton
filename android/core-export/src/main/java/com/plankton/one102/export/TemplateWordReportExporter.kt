package com.plankton.one102.export

import com.plankton.one102.domain.BiomassCell
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.DatasetCalc
import com.plankton.one102.domain.Point
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.calcDataset
import com.plankton.one102.domain.normalizeLvl1Name
import org.apache.poi.util.Units
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.TableRowAlign
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.poi.xwpf.usermodel.XWPFTableCell
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFonts
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STLineSpacingRule
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblWidth
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STVerticalJc
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.util.Locale

data class TemplateWordReportConfig(
    val sectionCode: String = "3.1.4",
    val sectionTitle: String = "水生生物资源现状调查",
    val subItemPrefix: String = "（1）",
    val subItemTitle: String = "浮游动物调查",
    val tablePrefix: String = "3.1.",
    val startTableIndex: Int = 11,
    val figurePrefix: String = "3.1.",
    val startFigureIndex: Int = 1,
    val maxPointsPerTable: Int = 6,
    val includeCharts: Boolean = false,
) {
    fun tableNo(offset: Int): String = "表 ${tablePrefix.trim()}${startTableIndex + offset}"
    fun figureNo(offset: Int): String = "图 ${figurePrefix.trim()}${startFigureIndex + offset}"
}

data class TemplateReportNarrative(
    val speciesText: String,
    val densityBiomassText: String,
    val diversityEvalText: String,
)

data class ReportBackgroundExtra(
    val samplingSite: String = "",
    val geoInfo: String = "",
    val climateSeason: String = "",
    val projectBackground: String = "",
    val customInstruction: String = "",
)

/**
 * 严格对齐《浮游动物模板.docx》的 Word 报告导出器：
 * - A4 竖版，标准科研报告边距
 * - 标题黑体小四加粗，正文宋体小四、英文数字 Times New Roman、首行缩进 2 字符、1.5 倍行距
 * - 5 张标准全框线表格（定性、密度、生物量、优势度 Y>0.02、多样性指数 H'/D/J），跨页自动重复表头
 * - 点位超过 maxPointsPerTable（默认 6）时自动拆分为主表 + 续表（“表 X.X.XX（续）”）
 * - 小节编号与图表编号全模块化动态同步
 */
object TemplateWordReportExporter {
    private val GROUP_ORDER = listOf("原生动物", "轮虫类", "枝角类", "桡足类", "其他")

    private fun displayGroupName(raw: String): String = when (normalizeLvl1Name(raw)) {
        "原生动物" -> "原生动物"
        "轮虫类" -> "轮虫"
        "枝角类" -> "枝角类"
        "桡足类" -> "桡足类"
        else -> raw.trim().ifBlank { "其他" }
    }

    private fun groupRank(raw: String): Int {
        val norm = normalizeLvl1Name(raw)
        val idx = GROUP_ORDER.indexOf(norm)
        return if (idx >= 0) idx else GROUP_ORDER.lastIndex
    }

    fun export(
        dataset: Dataset,
        config: TemplateWordReportConfig = TemplateWordReportConfig(),
        narrative: TemplateReportNarrative? = null,
        extra: ReportBackgroundExtra = ReportBackgroundExtra(),
        chartImages: List<Pair<String, ByteArray>> = emptyList(),
    ): ByteArray {
        val calc = calcDataset(dataset)
        val body = narrative ?: buildDefaultNarrative(dataset, calc, config, extra)
        val orderedSpecies = dataset.species
            .filter { sp -> sp.nameCn.isNotBlank() && sp.countsByPointId.values.any { it > 0 } }
            .ifEmpty { dataset.species.filter { it.nameCn.isNotBlank() } }
            .sortedWith(compareBy<Species>({ groupRank(it.taxonomy.lvl1) }, { it.nameCn }))
        val points = dataset.points
        val chunkLimit = config.maxPointsPerTable.coerceIn(2, 12)
        val pointChunks = if (points.isEmpty()) emptyList() else points.chunked(chunkLimit)

        val doc = XWPFDocument()
        configureA4PortraitPage(doc)

        // 一级小节标题：3.1.4 水生生物资源现状调查
        addHeadingParagraph(doc, "${config.sectionCode.trim()} ${config.sectionTitle.trim()}".trim())
        // 二级条目：（1）浮游动物调查
        addSubHeadingParagraph(doc, "${config.subItemPrefix.trim()}${config.subItemTitle.trim()}")

        // 1) 浮游动物种类
        addSubHeadingParagraph(doc, "1）浮游动物种类")
        addBodyParagraphs(doc, body.speciesText)
        renderQualitativeTables(doc, orderedSpecies, pointChunks, config)

        // 2) 浮游动物密度及生物量
        addSubHeadingParagraph(doc, "2）浮游动物密度及生物量")
        addBodyParagraphs(doc, body.densityBiomassText)
        renderDensityTables(doc, orderedSpecies, calc, pointChunks, config)
        renderBiomassTables(doc, orderedSpecies, calc, pointChunks, config)

        // 3) 浮游动物生物多样性及评价
        addSubHeadingParagraph(doc, "3）浮游动物生物多样性及评价")
        addBodyParagraphs(doc, body.diversityEvalText)
        renderDominanceTables(doc, orderedSpecies, calc, pointChunks, config)
        renderDiversityTables(doc, calc, pointChunks, config)

        // 可选：附带科研图表高清 PNG
        if (config.includeCharts && chartImages.isNotEmpty()) {
            addSubHeadingParagraph(doc, "4）科研图表附图")
            chartImages.forEachIndexed { idx, (label, pngBytes) ->
                val pImg = doc.createParagraph().apply {
                    alignment = ParagraphAlignment.CENTER
                    spacingBefore = 120
                    spacingAfter = 60
                }
                val r = pImg.createRun()
                runCatching {
                    ByteArrayInputStream(pngBytes).use { bis ->
                        r.addPicture(
                            bis,
                            XWPFDocument.PICTURE_TYPE_PNG,
                            "chart_${idx + 1}.png",
                            Units.toEMU(420.0),
                            Units.toEMU(245.0),
                        )
                    }
                }
                addTableCaption(doc, "${config.figureNo(idx)} $label")
            }
        }

        // 附：方法学与数据溯源说明（审稿人/质控核查可复现元数据）
        val missingWet = orderedSpecies.count { it.avgWetWeightMg == null }
        val missingVc = points.count { (it.vConcMl ?: 0.0) <= 0.0 }
        addSubHeadingParagraph(doc, "附：方法学与数据溯源说明")
        addBodyParagraphs(
            doc,
            "计算口径：密度 D = (n / ${dataset.countFrameVolumeMl}) × (Vc / Vo)（单位 ind/L）；生物量 B = D × 平均湿重（单位 mg/L）；" +
                "Shannon-Wiener 指数 H' = -Σ(pi·ln pi)，Margalef 丰富度 D = (S-1)/ln N，Pielou 均匀度 J = H'/ln S；" +
                "综合优势度 Y = (ni/N)·fi，Y > 0.02 判定为优势种。数据完整度核查：有效检出物种 ${orderedSpecies.size} 种（其中 ${orderedSpecies.size - missingWet} 种已匹配平均湿重，缺失 $missingWet 种）；采样点 ${points.size} 个（缺浓缩体积 $missingVc 个）。",
        )

        val out = ByteArrayOutputStream()
        doc.use { it.write(out) }
        return out.toByteArray()
    }

    /**
     * 纯本地离线标准学术评价生成器（严格贴合《浮游动物模板.docx》的段落逻辑与术语，无需 API 即可生成完整报告）。
     */
    fun buildDefaultNarrative(
        dataset: Dataset,
        calc: DatasetCalc = calcDataset(dataset),
        config: TemplateWordReportConfig = TemplateWordReportConfig(),
        extra: ReportBackgroundExtra = ReportBackgroundExtra(),
    ): TemplateReportNarrative {
        val points = dataset.points
        val activeSpecies = dataset.species.filter { sp -> sp.countsByPointId.values.any { it > 0 } }
        val totalSpecies = activeSpecies.size
        val groupCounts = linkedMapOf(
            "原生动物" to 0,
            "轮虫" to 0,
            "枝角类" to 0,
            "桡足类" to 0,
        )
        for (sp in activeSpecies) {
            val g = displayGroupName(sp.taxonomy.lvl1)
            groupCounts[g] = (groupCounts[g] ?: 0) + 1
        }
        val activeGroups = groupCounts.filter { it.value > 0 }
        val siteName = extra.samplingSite.trim().ifBlank { dataset.titlePrefix.trim().ifBlank { "本次调查水域" } }
        val pointRange = when {
            points.isEmpty() -> "0 个采样点"
            points.size == 1 -> "${points.first().label} 共 1 个采样点"
            else -> "${points.first().label}—${points.last().label} 共 ${points.size} 个采样点"
        }
        val geoPart = extra.geoInfo.trim().takeIf { it.isNotBlank() }?.let { "，$it" }.orEmpty()
        val timePart = extra.climateSeason.trim().takeIf { it.isNotBlank() }?.let { "，采样于${it}完成" }.orEmpty()

        val groupDesc = activeGroups.entries.joinToString("、") { "${it.key}${it.value}种" }
        val topGroup = activeGroups.maxByOrNull { it.value }
        val topGroupPct = if (totalSpecies > 0 && topGroup != null) {
            String.format(Locale.US, "%.1f%%", topGroup.value * 100.0 / totalSpecies)
        } else "0.0%"

        val wideSpecies = activeSpecies
            .filter { sp -> points.isNotEmpty() && points.all { p -> (sp.countsByPointId[p.id] ?: 0) > 0 } }
            .map { it.nameCn }
            .take(5)
        val pointSCounts = points.map { p -> p.label to (calc.pointIndexById[p.id]?.speciesCountS ?: 0) }
        val maxS = pointSCounts.maxByOrNull { it.second }
        val minS = pointSCounts.minByOrNull { it.second }

        val speciesText = buildString {
            append("本次调查以${siteName}为对象，布设${pointRange}${geoPart}${timePart}。共鉴定出浮游动物 ${totalSpecies} 个分类单元，隶属于 ${activeGroups.size} 门（类）群，其中${groupDesc}，各点位物种分布情况见${config.tableNo(0)}。\n")
            if (topGroup != null) {
                append("从分类组成看，${topGroup.key}是本次调查中物种数最丰富的类群，共 ${topGroup.value} 种，占总分类单元的 ${topGroupPct}。")
                if (wideSpecies.isNotEmpty()) {
                    append("在检出频次上，${wideSpecies.joinToString("、")}在全部 ${points.size} 个点位中均有出现，表现出较强的广布性。")
                }
                append("\n")
            }
            if (maxS != null && minS != null) {
                append("各点位物种数在 ${minS.second} 种至 ${maxS.second} 种之间。${maxS.first} 点位物种数最多（${maxS.second} 种），${minS.first} 点位物种数最少（${minS.second} 种）。")
            }
        }.trim()

        // 2) 密度与生物量
        val pointDensities = points.map { p ->
            val sumD = activeSpecies.sumOf { sp -> calc.perSpeciesByPoint[sp.id]?.get(p.id)?.density ?: 0.0 }
            p.label to sumD
        }
        val pointBiomasses = points.map { p ->
            val sumB = activeSpecies.sumOf { sp -> (calc.perSpeciesByPoint[sp.id]?.get(p.id)?.biomass as? BiomassCell.Value)?.mgPerL ?: 0.0 }
            p.label to sumB
        }
        val maxD = pointDensities.maxByOrNull { it.second }
        val minD = pointDensities.minByOrNull { it.second }
        val avgD = pointDensities.map { it.second }.takeIf { it.isNotEmpty() }?.average() ?: 0.0
        val maxB = pointBiomasses.maxByOrNull { it.second }
        val minB = pointBiomasses.minByOrNull { it.second }
        val avgB = pointBiomasses.map { it.second }.takeIf { it.isNotEmpty() }?.average() ?: 0.0
        val voDesc = points.firstOrNull()?.vOrigL?.let { String.format(Locale.US, "%.0fL", it) } ?: "10L"

        val densityBiomassText = buildString {
            append("将现场采集定量样品（每点采水 ${voDesc}，经 25 号浮游生物网浓缩）进行室内鉴定，各采样点浮游动物密度及生物量统计分别见${config.tableNo(1)}和${config.tableNo(2)}。")
            if (maxD != null && minD != null) {
                append(
                    "各采样点浮游动物总密度在 ${fmt3(minD.second)} ind/L（${minD.first}）至 ${fmt3(maxD.second)} ind/L（${maxD.first}）之间，平均 ${fmt3(avgD)} ind/L。",
                )
            }
            append("\n")
            if (maxB != null && minB != null) {
                append(
                    "浮游动物总生物量在 ${fmt3(minB.second)} mg/L（${minB.first}）至 ${fmt3(maxB.second)} mg/L（${maxB.first}）之间，平均 ${fmt3(avgB)} mg/L。总体来看，各点位密度差异主要源于原生动物和小型轮虫个体数量的波动，而生物量的高低更多取决于枝角类和桡足类的现存量。",
                )
            }
        }.trim()

        // 3) 优势种与多样性评价
        val dominantCountsByPoint = points.map { p ->
            val cnt = activeSpecies.count { sp -> (calc.perSpeciesByPoint[sp.id]?.get(p.id)?.Y ?: 0.0) > 0.02 }
            p.label to cnt
        }
        val minDom = dominantCountsByPoint.minOfOrNull { it.second } ?: 0
        val maxDom = dominantCountsByPoint.maxOfOrNull { it.second } ?: 0
        val topDomSpecies = activeSpecies
            .mapNotNull { sp ->
                val maxY = calc.perSpeciesByPoint[sp.id].orEmpty().values.mapNotNull { it.Y?.takeIf { y -> y > 0.02 } }.maxOrNull()
                    ?: return@mapNotNull null
                sp.nameCn to maxY
            }
            .sortedByDescending { it.second }
            .take(5)

        val hPairs = points.mapNotNull { p -> calc.pointIndexById[p.id]?.H?.takeIf { it.isFinite() }?.let { p.label to it } }
        val dPairs = points.mapNotNull { p -> calc.pointIndexById[p.id]?.D?.takeIf { it.isFinite() }?.let { p.label to it } }
        val jPairs = points.mapNotNull { p -> calc.pointIndexById[p.id]?.J?.takeIf { it.isFinite() }?.let { p.label to it } }

        val diversityEvalText = buildString {
            append("浮游动物优势种结构分析见${config.tableNo(3)}。根据优势度阈值 Y>0.02 进行筛选，各点位优势种数在 ${minDom}～${maxDom} 种之间，优势种组成存在一定差异。")
            if (topDomSpecies.isNotEmpty()) {
                val domList = topDomSpecies.joinToString("、") { "${it.first}（最大 Y=${fmt3(it.second)}）" }
                append("从整体分布看，${domList}为本次调查的主要优势种。")
            }
            append("\n")
            append("多样性指数见${config.tableNo(4)}。")
            if (hPairs.isNotEmpty()) {
                val minH = hPairs.minBy { it.second }
                val maxH = hPairs.maxBy { it.second }
                append("Shannon-Wiener（H'）指数范围为 ${fmt3(minH.second)}（${minH.first}）至 ${fmt3(maxH.second)}（${maxH.first}）；")
            }
            if (dPairs.isNotEmpty()) {
                val minDIdx = dPairs.minBy { it.second }
                val maxDIdx = dPairs.maxBy { it.second }
                append("Margalef 丰富度指数（D）范围为 ${fmt2(minDIdx.second)} 至 ${fmt2(maxDIdx.second)}；")
            }
            if (jPairs.isNotEmpty()) {
                val minJ = jPairs.minBy { it.second }
                val maxJ = jPairs.maxBy { it.second }
                append("Pielou 均匀度指数（J）范围为 ${fmt3(minJ.second)}（${minJ.first}）至 ${fmt3(maxJ.second)}（${maxJ.first}）。")
            }
            if (extra.projectBackground.isNotBlank()) {
                append("结合现场背景（${extra.projectBackground.trim()}），需持续关注优势种演替与水体营养状态变化。")
            } else {
                append("总体上，各点位浮游动物群落结构相对稳定，未出现单一物种极端爆发失衡现象。")
            }
        }.trim()

        return TemplateReportNarrative(
            speciesText = speciesText,
            densityBiomassText = densityBiomassText,
            diversityEvalText = diversityEvalText,
        )
    }

    private fun renderQualitativeTables(
        doc: XWPFDocument,
        species: List<Species>,
        pointChunks: List<List<Point>>,
        config: TemplateWordReportConfig,
    ) {
        val baseTitle = "浮游动物定性分析结果"
        pointChunks.forEachIndexed { chunkIdx, chunk ->
            addTableCaption(doc, chunkCaption(config.tableNo(0), baseTitle, chunkIdx, pointChunks.size))
            val headers = listOf("门", "类别") + chunk.map { it.label.ifBlank { it.id } }
            val rows = species.map { sp ->
                listOf(displayGroupName(sp.taxonomy.lvl1), sp.nameCn) + chunk.map { p ->
                    if ((sp.countsByPointId[p.id] ?: 0) > 0) "+" else ""
                }
            }
            val totalRow = listOf("物种总数", "") + chunk.map { p ->
                species.count { (it.countsByPointId[p.id] ?: 0) > 0 }.toString()
            }
            createStyledTable(doc, headers, rows, totalRow, mergeFirstTwoInTotal = true)
        }
    }

    private fun renderDensityTables(
        doc: XWPFDocument,
        species: List<Species>,
        calc: DatasetCalc,
        pointChunks: List<List<Point>>,
        config: TemplateWordReportConfig,
    ) {
        val baseTitle = "浮游动物密度统计  单位：ind/L"
        pointChunks.forEachIndexed { chunkIdx, chunk ->
            addTableCaption(doc, chunkCaption(config.tableNo(1), baseTitle, chunkIdx, pointChunks.size))
            val headers = listOf("门", "类别") + chunk.map { it.label.ifBlank { it.id } }
            val rows = species.map { sp ->
                listOf(displayGroupName(sp.taxonomy.lvl1), sp.nameCn) + chunk.map { p ->
                    val d = calc.perSpeciesByPoint[sp.id]?.get(p.id)?.density ?: 0.0
                    fmt3(d)
                }
            }
            val totalRow = listOf("总计", "") + chunk.map { p ->
                val sum = species.sumOf { sp -> calc.perSpeciesByPoint[sp.id]?.get(p.id)?.density ?: 0.0 }
                fmt3(sum)
            }
            createStyledTable(doc, headers, rows, totalRow, mergeFirstTwoInTotal = true)
        }
    }

    private fun renderBiomassTables(
        doc: XWPFDocument,
        species: List<Species>,
        calc: DatasetCalc,
        pointChunks: List<List<Point>>,
        config: TemplateWordReportConfig,
    ) {
        val baseTitle = "浮游动物生物量统计  单位：mg/L"
        pointChunks.forEachIndexed { chunkIdx, chunk ->
            addTableCaption(doc, chunkCaption(config.tableNo(2), baseTitle, chunkIdx, pointChunks.size))
            val headers = listOf("门", "类别") + chunk.map { it.label.ifBlank { it.id } }
            val rows = species.map { sp ->
                listOf(displayGroupName(sp.taxonomy.lvl1), sp.nameCn) + chunk.map { p ->
                    val b = (calc.perSpeciesByPoint[sp.id]?.get(p.id)?.biomass as? BiomassCell.Value)?.mgPerL ?: 0.0
                    fmt3(b)
                }
            }
            val totalRow = listOf("总计", "") + chunk.map { p ->
                val sum = species.sumOf { sp -> (calc.perSpeciesByPoint[sp.id]?.get(p.id)?.biomass as? BiomassCell.Value)?.mgPerL ?: 0.0 }
                fmt3(sum)
            }
            createStyledTable(doc, headers, rows, totalRow, mergeFirstTwoInTotal = true)
        }
    }

    private fun renderDominanceTables(
        doc: XWPFDocument,
        species: List<Species>,
        calc: DatasetCalc,
        pointChunks: List<List<Point>>,
        config: TemplateWordReportConfig,
    ) {
        val baseTitle = "浮游动物优势度(Y>0.02)"
        pointChunks.forEachIndexed { chunkIdx, chunk ->
            addTableCaption(doc, chunkCaption(config.tableNo(3), baseTitle, chunkIdx, pointChunks.size))
            val headers = listOf("门", "类别") + chunk.map { it.label.ifBlank { it.id } }
            val rows = species.map { sp ->
                listOf(displayGroupName(sp.taxonomy.lvl1), sp.nameCn) + chunk.map { p ->
                    val y = calc.perSpeciesByPoint[sp.id]?.get(p.id)?.Y
                    if (y != null && y.isFinite() && y > 0.02) fmt3(y) else ""
                }
            }
            createStyledTable(doc, headers, rows, totalRow = null, mergeFirstTwoInTotal = false)
        }
    }

    private fun renderDiversityTables(
        doc: XWPFDocument,
        calc: DatasetCalc,
        pointChunks: List<List<Point>>,
        config: TemplateWordReportConfig,
    ) {
        val baseTitle = "浮游动物多样性指数"
        pointChunks.forEachIndexed { chunkIdx, chunk ->
            addTableCaption(doc, chunkCaption(config.tableNo(4), baseTitle, chunkIdx, pointChunks.size))
            val headers = listOf("指数") + chunk.map { it.label.ifBlank { it.id } }
            val rowH = listOf("H'") + chunk.map { p -> calc.pointIndexById[p.id]?.H?.takeIf { it.isFinite() }?.let(::fmt3) ?: "—" }
            val rowD = listOf("D") + chunk.map { p -> calc.pointIndexById[p.id]?.D?.takeIf { it.isFinite() }?.let(::fmt2) ?: "—" }
            val rowJ = listOf("J") + chunk.map { p -> calc.pointIndexById[p.id]?.J?.takeIf { it.isFinite() }?.let(::fmt3) ?: "—" }
            createStyledTable(doc, headers, listOf(rowH, rowD, rowJ), totalRow = null, mergeFirstTwoInTotal = false)
        }
    }

    private fun chunkCaption(tableNo: String, title: String, chunkIdx: Int, totalChunks: Int): String {
        if (chunkIdx == 0) return "$tableNo $title"
        val suffix = if (totalChunks == 2) "（续）" else "（续${chunkIdx}）"
        return "$tableNo$suffix $title"
    }

    private fun configureA4PortraitPage(doc: XWPFDocument) {
        val sectPr = doc.document.body.addNewSectPr()
        val pgSz = sectPr.addNewPgSz()
        pgSz.w = BigInteger.valueOf(11906) // A4 width 210mm
        pgSz.h = BigInteger.valueOf(16838) // A4 height 297mm
        val pgMar = sectPr.addNewPgMar()
        pgMar.top = BigInteger.valueOf(1440) // 2.54 cm
        pgMar.bottom = BigInteger.valueOf(1440)
        pgMar.left = BigInteger.valueOf(1800) // 3.17 cm
        pgMar.right = BigInteger.valueOf(1800)
    }

    private fun addHeadingParagraph(doc: XWPFDocument, text: String) {
        val p = doc.createParagraph().apply {
            alignment = ParagraphAlignment.LEFT
            spacingBefore = 120
            spacingAfter = 80
            setLineSpacing15()
        }
        val r = p.createRun()
        r.isBold = true
        r.fontSize = 12
        applyChineseFont(r, eastAsia = "黑体", ascii = "Times New Roman")
        r.setText(text)
    }

    private fun addSubHeadingParagraph(doc: XWPFDocument, text: String) {
        val p = doc.createParagraph().apply {
            alignment = ParagraphAlignment.LEFT
            indentationFirstLine = 480 // 首行缩进 2 字符
            spacingBefore = 60
            spacingAfter = 40
            setLineSpacing15()
        }
        val r = p.createRun()
        r.isBold = false
        r.fontSize = 12
        applyChineseFont(r, eastAsia = "宋体", ascii = "Times New Roman")
        r.setText(text)
    }

    private fun addBodyParagraphs(doc: XWPFDocument, rawText: String) {
        val lines = rawText.replace("\r\n", "\n").replace('\r', '\n')
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        for (line in lines) {
            val p = doc.createParagraph().apply {
                alignment = ParagraphAlignment.BOTH
                indentationFirstLine = 480 // 首行缩进 2 字符
                spacingBefore = 0
                spacingAfter = 0
                setLineSpacing15()
            }
            val r = p.createRun()
            r.fontSize = 12 // 小四
            applyChineseFont(r, eastAsia = "宋体", ascii = "Times New Roman")
            r.setText(line)
        }
    }

    private fun addTableCaption(doc: XWPFDocument, text: String) {
        val p = doc.createParagraph().apply {
            alignment = ParagraphAlignment.CENTER
            spacingBefore = 120
            spacingAfter = 60
            setLineSpacing15()
        }
        val r = p.createRun()
        r.isBold = true
        r.fontSize = 11 // 五号半/小四偏紧，贴合模板表题
        applyChineseFont(r, eastAsia = "宋体", ascii = "Times New Roman")
        r.setText(text)
    }

    private fun createStyledTable(
        doc: XWPFDocument,
        headers: List<String>,
        rows: List<List<String>>,
        totalRow: List<String>?,
        mergeFirstTwoInTotal: Boolean,
    ) {
        val colCount = headers.size.coerceAtLeast(1)
        val totalRows = 1 + rows.size + (if (totalRow != null) 1 else 0)
        val table = doc.createTable(totalRows, colCount)
        table.tableAlignment = TableRowAlign.CENTER
        styleTableBordersAndWidth(table)

        // 表头行：加粗 + 跨页自动重复表头 <w:tblHeader/>
        val hdrRow = table.getRow(0)
        hdrRow.isRepeatHeader = true
        hdrRow.isCantSplitRow = true
        headers.forEachIndexed { c, text ->
            setCellText(hdrRow.getCell(c), text, bold = true)
        }

        // 数据行
        rows.forEachIndexed { rIdx, rowVals ->
            val row = table.getRow(rIdx + 1)
            row.isCantSplitRow = true
            for (c in 0 until colCount) {
                setCellText(row.getCell(c), rowVals.getOrElse(c) { "" }, bold = false)
            }
        }

        // 汇总行（物种总数 / 总计）
        if (totalRow != null) {
            val sumRow = table.getRow(totalRows - 1)
            sumRow.isCantSplitRow = true
            for (c in 0 until colCount) {
                setCellText(sumRow.getCell(c), totalRow.getOrElse(c) { "" }, bold = true)
            }
            if (mergeFirstTwoInTotal && colCount >= 2) {
                mergeHorizontal(sumRow.getCell(0), sumRow.getCell(1))
            }
        }

        // 表后留白
        doc.createParagraph().apply {
            spacingBefore = 0
            spacingAfter = 60
        }
    }

    private fun styleTableBordersAndWidth(table: XWPFTable) {
        val tblPr = table.ctTbl.tblPr ?: table.ctTbl.addNewTblPr()
        val tblW = tblPr.tblW ?: tblPr.addNewTblW()
        tblW.type = STTblWidth.DXA
        tblW.w = BigInteger.valueOf(8306) // A4 净宽 (11906 - 3600)

        val borders = tblPr.tblBorders ?: tblPr.addNewTblBorders()
        listOf(
            borders.top ?: borders.addNewTop(),
            borders.bottom ?: borders.addNewBottom(),
            borders.left ?: borders.addNewLeft(),
            borders.right ?: borders.addNewRight(),
            borders.insideH ?: borders.addNewInsideH(),
            borders.insideV ?: borders.addNewInsideV(),
        ).forEach { b ->
            b.setVal(STBorder.SINGLE)
            b.sz = BigInteger.valueOf(6) // 0.75 pt 清晰实线
            b.space = BigInteger.ZERO
            b.color = "000000"
        }
    }

    private fun setCellText(cell: XWPFTableCell, text: String, bold: Boolean) {
        val tcPr = cell.ctTc.tcPr ?: cell.ctTc.addNewTcPr()
        val vAlign = tcPr.vAlign ?: tcPr.addNewVAlign()
        vAlign.setVal(STVerticalJc.CENTER)
        val p = cell.paragraphs.firstOrNull() ?: cell.addParagraph()
        p.alignment = ParagraphAlignment.CENTER
        p.spacingBefore = 30
        p.spacingAfter = 30
        val r = p.createRun()
        r.isBold = bold
        r.fontSize = 10 // 五号偏紧凑，确保 6 点位竖版不换行
        applyChineseFont(r, eastAsia = "宋体", ascii = "Times New Roman")
        r.setText(text)
    }

    private fun mergeHorizontal(first: XWPFTableCell, second: XWPFTableCell) {
        val tcPr1 = first.ctTc.tcPr ?: first.ctTc.addNewTcPr()
        val hMerge1 = tcPr1.hMerge ?: tcPr1.addNewHMerge()
        hMerge1.setVal(org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge.RESTART)

        val tcPr2 = second.ctTc.tcPr ?: second.ctTc.addNewTcPr()
        val hMerge2 = tcPr2.hMerge ?: tcPr2.addNewHMerge()
        hMerge2.setVal(org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge.CONTINUE)
    }

    private fun applyChineseFont(run: XWPFRun, eastAsia: String, ascii: String) {
        run.fontFamily = eastAsia
        val rPr = run.ctr.rPr ?: run.ctr.addNewRPr()
        val fonts: CTFonts = if (rPr.sizeOfRFontsArray() > 0) rPr.getRFontsArray(0) else rPr.addNewRFonts()
        fonts.eastAsia = eastAsia
        fonts.ascii = ascii
        fonts.hAnsi = ascii
        fonts.cs = ascii
    }

    private fun XWPFParagraph.setLineSpacing15() {
        val pPr = ctp.pPr ?: ctp.addNewPPr()
        val spacing = pPr.spacing ?: pPr.addNewSpacing()
        spacing.line = BigInteger.valueOf(360) // 1.5 倍行距 (240 * 1.5)
        spacing.lineRule = STLineSpacingRule.AUTO
    }

    private fun fmt3(v: Double): String = String.format(Locale.US, "%.3f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
