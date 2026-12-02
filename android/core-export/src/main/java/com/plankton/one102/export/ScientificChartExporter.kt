package com.plankton.one102.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.plankton.one102.domain.BiomassCell
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.calcDataset
import com.plankton.one102.domain.normalizeLvl1Name
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

enum class ScientificChartType(val shortLabel: String, val title: String, val unit: String) {
    DensityStacked("密度堆叠", "各采样点四大类密度分布", "ind/L"),
    BiomassStacked("生物量堆叠", "各采样点四大类生物量分布", "mg/L"),
    RelativeComposition("相对占比100%", "各采样点四大类相对组成（%）", "%"),
    DualAxisDensityBiomass("密度+生物量双轴", "密度（柱）与生物量（折线）双轴复合图", "ind/L · mg/L"),
    DiversityMultiLine("多样性三指数", "多样性指数（H' / D / J）空间变化趋势", "指数值"),
    DominantSpeciesBar("优势种Top10", "优势物种综合优势度（Y）排行", "优势度 Y"),
}

enum class ChartExportFormat(val label: String, val ext: String, val mime: String) {
    Png("高清 PNG", "png", "image/png"),
    Jpeg("轻量 JPEG", "jpg", "image/jpeg"),
    Svg("真矢量 SVG", "svg", "image/svg+xml"),
    Pdf("矢量 PDF", "pdf", "application/pdf"),
}

enum class ChartColorPalette(
    val label: String,
    val groupHex: List<String>, // 原生动物, 轮虫类, 枝角类, 桡足类, 其他
    val primaryBarHex: String,
    val accentLineHex: String,
    val multiLineHex: List<String>, // H', D, J
) {
    Classic(
        label = "经典蓝绿",
        groupHex = listOf("#3B82F6", "#10B981", "#F59E0B", "#EF4444", "#8B5CF6"),
        primaryBarHex = "#3B82F6",
        accentLineHex = "#EF4444",
        multiLineHex = listOf("#2563EB", "#10B981", "#F59E0B"),
    ),
    Nature(
        label = "Nature 学术",
        groupHex = listOf("#4DBBD5", "#00A087", "#3C5488", "#E64B35", "#F39B7F"),
        primaryBarHex = "#3C5488",
        accentLineHex = "#E64B35",
        multiLineHex = listOf("#3C5488", "#00A087", "#E64B35"),
    ),
    Science(
        label = "Science 经典",
        groupHex = listOf("#3B4992", "#008B45", "#EE0000", "#631879", "#008280"),
        primaryBarHex = "#3B4992",
        accentLineHex = "#EE0000",
        multiLineHex = listOf("#3B4992", "#008B45", "#EE0000"),
    ),
    Grayscale(
        label = "论文灰度",
        groupHex = listOf("#1F2937", "#4B5563", "#9CA3AF", "#D1D5DB", "#6B7280"),
        primaryBarHex = "#374151",
        accentLineHex = "#111827",
        multiLineHex = listOf("#111827", "#4B5563", "#9CA3AF"),
    ),
}

internal data class ChartPreparedData(
    val title: String,
    val subtitle: String,
    val pointLabels: List<String>,
    val densityByGroup: List<Map<String, Double>>,
    val biomassByGroup: List<Map<String, Double>>,
    val totalDensity: List<Double>,
    val totalBiomass: List<Double>,
    val hValues: List<Double?>,
    val dValues: List<Double?>,
    val jValues: List<Double?>,
    val topDominant: List<Pair<String, Double>>,
)

object ScientificChartExporter {
    private val GROUP_NAMES = listOf("原生动物", "轮虫类", "枝角类", "桡足类", "其他")

    private fun groupsFor(palette: ChartColorPalette): List<Pair<String, String>> =
        GROUP_NAMES.mapIndexed { idx, name -> name to palette.groupHex.getOrElse(idx) { "#8B5CF6" } }

    internal fun prepareData(dataset: Dataset, type: ScientificChartType): ChartPreparedData {
        val calc = calcDataset(dataset)
        val pointLabels = dataset.points.map { it.label.ifBlank { it.id } }

        val densityByGroup = mutableListOf<Map<String, Double>>()
        val biomassByGroup = mutableListOf<Map<String, Double>>()
        val totalDensity = mutableListOf<Double>()
        val totalBiomass = mutableListOf<Double>()
        val hValues = mutableListOf<Double?>()
        val dValues = mutableListOf<Double?>()
        val jValues = mutableListOf<Double?>()

        for (p in dataset.points) {
            val dMap = linkedMapOf<String, Double>()
            val bMap = linkedMapOf<String, Double>()
            for (g in GROUP_NAMES) {
                dMap[g] = 0.0
                bMap[g] = 0.0
            }
            for (sp in dataset.species) {
                val per = calc.perSpeciesByPoint[sp.id]?.get(p.id) ?: continue
                val grp = normalizeLvl1Name(sp.taxonomy.lvl1).let { g ->
                    if (g in GROUP_NAMES) g else "其他"
                }
                val d = per.density
                if (d != null && d.isFinite() && d > 0.0) {
                    dMap[grp] = (dMap[grp] ?: 0.0) + d
                }
                val b = (per.biomass as? BiomassCell.Value)?.mgPerL
                if (b != null && b.isFinite() && b > 0.0) {
                    bMap[grp] = (bMap[grp] ?: 0.0) + b
                }
            }
            densityByGroup += dMap
            biomassByGroup += bMap
            totalDensity += dMap.values.sum()
            totalBiomass += bMap.values.sum()

            val idx = calc.pointIndexById[p.id]
            hValues += idx?.H?.takeIf { it.isFinite() }
            dValues += idx?.D?.takeIf { it.isFinite() }
            jValues += idx?.J?.takeIf { it.isFinite() }
        }

        val topDominant = dataset.species.mapNotNull { sp ->
            val ys = calc.perSpeciesByPoint[sp.id].orEmpty().values.mapNotNull { it.Y?.takeIf { y -> y.isFinite() && y > 0.0 } }
            val maxY = ys.maxOrNull() ?: return@mapNotNull null
            sp.nameCn.ifBlank { sp.id } to maxY
        }.sortedByDescending { it.second }.take(10)

        val prefix = dataset.titlePrefix.trim().takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
        return ChartPreparedData(
            title = "$prefix${type.title}",
            subtitle = "单位：${type.unit} · 计数框系数 ${dataset.countFrameVolumeMl} mL · 采样点 ${dataset.points.size} 个",
            pointLabels = pointLabels,
            densityByGroup = densityByGroup,
            biomassByGroup = biomassByGroup,
            totalDensity = totalDensity,
            totalBiomass = totalBiomass,
            hValues = hValues,
            dValues = dValues,
            jValues = jValues,
            topDominant = topDominant,
        )
    }

    fun renderPreviewBitmap(
        dataset: Dataset,
        type: ScientificChartType,
        widthPx: Int = 1200,
        heightPx: Int = 700,
        palette: ChartColorPalette = ChartColorPalette.Classic,
    ): Bitmap {
        val data = prepareData(dataset, type)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawToCanvas(canvas, data, type, widthPx.toFloat(), heightPx.toFloat(), palette)
        return bitmap
    }

    fun exportBytes(
        dataset: Dataset,
        type: ScientificChartType,
        format: ChartExportFormat,
        palette: ChartColorPalette = ChartColorPalette.Classic,
    ): ByteArray = when (format) {
        ChartExportFormat.Png -> {
            val bmp = renderPreviewBitmap(dataset, type, 2400, 1400, palette)
            try {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            } finally {
                bmp.recycle()
            }
        }
        ChartExportFormat.Jpeg -> {
            val bmp = renderPreviewBitmap(dataset, type, 2400, 1400, palette)
            try {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                out.toByteArray()
            } finally {
                bmp.recycle()
            }
        }
        ChartExportFormat.Svg -> {
            renderSvg(dataset, type, palette = palette).toByteArray(Charsets.UTF_8)
        }
        ChartExportFormat.Pdf -> {
            val data = prepareData(dataset, type)
            val doc = PdfDocument()
            try {
                val pageW = 1200
                val pageH = 700
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, 1).create()
                val page = doc.startPage(pageInfo)
                drawToCanvas(page.canvas, data, type, pageW.toFloat(), pageH.toFloat(), palette)
                doc.finishPage(page)
                val out = ByteArrayOutputStream()
                doc.writeTo(out)
                out.toByteArray()
            } finally {
                doc.close()
            }
        }
    }

    fun renderSvg(
        dataset: Dataset,
        type: ScientificChartType,
        width: Int = 1200,
        height: Int = 700,
        palette: ChartColorPalette = ChartColorPalette.Classic,
    ): String {
        val data = prepareData(dataset, type)
        val groups = groupsFor(palette)
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $width $height" width="$width" height="$height">""")
        sb.appendLine("""  <rect width="100%" height="100%" fill="#FFFFFF"/>""")
        sb.appendLine("""  <style>text{font-family:-apple-system,BlinkMacSystemFont,'PingFang SC','Noto Sans CJK SC',sans-serif;}</style>""")
        sb.appendLine("""  <text x="${width / 2}" y="46" text-anchor="middle" font-size="24" font-weight="700" fill="#111827">${xmlEsc(data.title)}</text>""")
        sb.appendLine("""  <text x="${width / 2}" y="72" text-anchor="middle" font-size="14" fill="#6B7280">${xmlEsc(data.subtitle)}</text>""")

        val left = 110.0
        val right = width - 90.0
        val top = 125.0
        val bottom = height - 95.0
        val chartW = right - left
        val chartH = bottom - top

        when (type) {
            ScientificChartType.DensityStacked,
            ScientificChartType.BiomassStacked,
            ScientificChartType.RelativeComposition,
            -> {
                val rawSource = if (type == ScientificChartType.BiomassStacked) data.biomassByGroup else data.densityByGroup
                val isPct = type == ScientificChartType.RelativeComposition
                val rows = if (isPct) {
                    rawSource.map { row ->
                        val sum = row.values.sum()
                        if (sum <= 0.0) row else row.mapValues { (_, v) -> v / sum * 100.0 }
                    }
                } else {
                    rawSource
                }
                val activeGroups = groups.filter { (g, _) -> rows.any { (it[g] ?: 0.0) > 0.0 } }.ifEmpty { groups.take(4) }
                val itemW = 115.0
                var lx = (width - activeGroups.size * itemW) / 2.0
                for ((g, hex) in activeGroups) {
                    sb.appendLine("""  <rect x="$lx" y="88" width="16" height="14" rx="3" fill="$hex"/>""")
                    sb.appendLine("""  <text x="${lx + 22}" y="100" font-size="14" fill="#1F2937">${xmlEsc(g)}</text>""")
                    lx += itemW
                }
                val yMax = if (isPct) 100.0 else niceCeiling(rows.maxOfOrNull { it.values.sum() } ?: 1.0)
                appendSvgGrid(sb, left, right, top, bottom, yMax, isPct)

                val n = data.pointLabels.size.coerceAtLeast(1)
                val slotW = chartW / n
                val barW = (slotW * 0.56).coerceIn(14.0, 72.0)
                for (i in data.pointLabels.indices) {
                    val cx = left + slotW * (i + 0.5)
                    var curY = bottom
                    val row = rows[i]
                    for ((g, hex) in activeGroups) {
                        val v = row[g] ?: 0.0
                        if (v <= 0.0) continue
                        val h = (v / yMax) * chartH
                        val ny = (curY - h).coerceAtLeast(top)
                        sb.appendLine("""  <rect x="${fmtCoord(cx - barW / 2)}" y="${fmtCoord(ny)}" width="${fmtCoord(barW)}" height="${fmtCoord(curY - ny)}" fill="$hex"/>""")
                        curY = ny
                    }
                    val total = row.values.sum()
                    if (total > 0.0) {
                        val lbl = if (isPct) "100%" else formatAxisValue(total)
                        sb.appendLine("""  <text x="${fmtCoord(cx)}" y="${fmtCoord((curY - 6).coerceAtLeast(top - 4))}" text-anchor="middle" font-size="12" fill="#111827">$lbl</text>""")
                    }
                    sb.appendLine("""  <text x="${fmtCoord(cx)}" y="${fmtCoord(bottom + 24)}" text-anchor="middle" font-size="13" fill="#1F2937">${xmlEsc(data.pointLabels[i].take(10))}</text>""")
                }
            }

            ScientificChartType.DualAxisDensityBiomass -> {
                val barHex = palette.primaryBarHex
                val lineHex = palette.accentLineHex
                sb.appendLine("""  <rect x="${width / 2 - 150}" y="88" width="16" height="14" rx="3" fill="$barHex"/>""")
                sb.appendLine("""  <text x="${width / 2 - 128}" y="100" font-size="14" fill="#1F2937">总密度 (ind/L)</text>""")
                sb.appendLine("""  <line x1="${width / 2 + 20}" y1="95" x2="${width / 2 + 46}" y2="95" stroke="$lineHex" stroke-width="3"/>""")
                sb.appendLine("""  <circle cx="${width / 2 + 33}" cy="95" r="4" fill="$lineHex"/>""")
                sb.appendLine("""  <text x="${width / 2 + 54}" y="100" font-size="14" fill="#1F2937">总生物量 (mg/L)</text>""")

                val yMaxL = niceCeiling(data.totalDensity.maxOrNull() ?: 1.0)
                val yMaxR = niceCeiling(data.totalBiomass.maxOrNull() ?: 1.0)
                appendSvgGrid(sb, left, right, top, bottom, yMaxL, false)
                sb.appendLine("""  <line x1="$right" y1="$top" x2="$right" y2="$bottom" stroke="$lineHex" stroke-width="1.5"/>""")
                for (i in 0..5) {
                    val frac = i / 5.0
                    val y = bottom - frac * chartH
                    sb.appendLine("""  <text x="${right + 10}" y="${fmtCoord(y + 4)}" text-anchor="start" font-size="12" fill="$lineHex">${formatAxisValue(yMaxR * frac)}</text>""")
                }

                val n = data.pointLabels.size.coerceAtLeast(1)
                val slotW = chartW / n
                val barW = (slotW * 0.48).coerceIn(14.0, 64.0)
                val poly = mutableListOf<String>()
                for (i in data.pointLabels.indices) {
                    val cx = left + slotW * (i + 0.5)
                    val d = data.totalDensity[i]
                    val bh = (d / yMaxL) * chartH
                    sb.appendLine("""  <rect x="${fmtCoord(cx - barW / 2)}" y="${fmtCoord(bottom - bh)}" width="${fmtCoord(barW)}" height="${fmtCoord(bh)}" fill="$barHex" fill-opacity="0.80"/>""")
                    val b = data.totalBiomass[i]
                    val by = bottom - (b / yMaxR) * chartH
                    poly += "${fmtCoord(cx)},${fmtCoord(by)}"
                    sb.appendLine("""  <text x="${fmtCoord(cx)}" y="${fmtCoord(bottom + 24)}" text-anchor="middle" font-size="13" fill="#1F2937">${xmlEsc(data.pointLabels[i].take(10))}</text>""")
                }
                if (poly.isNotEmpty()) {
                    sb.appendLine("""  <polyline fill="none" stroke="$lineHex" stroke-width="3" points="${poly.joinToString(" ")}"/>""")
                    for (pt in poly) {
                        val (px, py) = pt.split(",")
                        sb.appendLine("""  <circle cx="$px" cy="$py" r="4.5" fill="$lineHex" stroke="#FFFFFF" stroke-width="1.5"/>""")
                    }
                }
            }

            ScientificChartType.DiversityMultiLine -> {
                val series = listOf(
                    Triple("Shannon H'", palette.multiLineHex[0], data.hValues),
                    Triple("Margalef D", palette.multiLineHex[1], data.dValues),
                    Triple("Pielou J", palette.multiLineHex[2], data.jValues),
                )
                var lx = width / 2.0 - 180.0
                for ((name, hex, _) in series) {
                    sb.appendLine("""  <line x1="$lx" y1="95" x2="${lx + 24}" y2="95" stroke="$hex" stroke-width="3"/>""")
                    sb.appendLine("""  <circle cx="${lx + 12}" cy="95" r="4" fill="$hex"/>""")
                    sb.appendLine("""  <text x="${lx + 30}" y="100" font-size="14" fill="#1F2937">$name</text>""")
                    lx += 130.0
                }
                val maxVal = series.flatMap { it.third }.filterNotNull().maxOrNull() ?: 1.0
                val yMax = niceCeiling(maxVal.coerceAtLeast(1.0))
                appendSvgGrid(sb, left, right, top, bottom, yMax, false)
                val n = data.pointLabels.size.coerceAtLeast(1)
                val slotW = chartW / n
                for (i in data.pointLabels.indices) {
                    val cx = left + slotW * (i + 0.5)
                    sb.appendLine("""  <text x="${fmtCoord(cx)}" y="${fmtCoord(bottom + 24)}" text-anchor="middle" font-size="13" fill="#1F2937">${xmlEsc(data.pointLabels[i].take(10))}</text>""")
                }
                for ((_, hex, vals) in series) {
                    val pts = mutableListOf<String>()
                    vals.forEachIndexed { i, v ->
                        if (v != null) {
                            val cx = left + slotW * (i + 0.5)
                            val cy = bottom - (v / yMax) * chartH
                            pts += "${fmtCoord(cx)},${fmtCoord(cy)}"
                        }
                    }
                    if (pts.size >= 2) {
                        sb.appendLine("""  <polyline fill="none" stroke="$hex" stroke-width="3" points="${pts.joinToString(" ")}"/>""")
                    }
                    for (pt in pts) {
                        val (px, py) = pt.split(",")
                        sb.appendLine("""  <circle cx="$px" cy="$py" r="4.5" fill="$hex" stroke="#FFFFFF" stroke-width="1.5"/>""")
                    }
                }
            }

            ScientificChartType.DominantSpeciesBar -> {
                val items = data.topDominant
                val hLeft = 230.0
                val hRight = width - 90.0
                val hW = hRight - hLeft
                val maxY = niceCeiling((items.maxOfOrNull { it.second } ?: 0.05).coerceAtLeast(0.03))
                for (i in 0..5) {
                    val frac = i / 5.0
                    val x = hLeft + frac * hW
                    sb.appendLine("""  <line x1="${fmtCoord(x)}" y1="$top" x2="${fmtCoord(x)}" y2="$bottom" stroke="${if (i == 0) "#374151" else "#E5E7EB"}" stroke-width="${if (i == 0) "1.5" else "1"}"/>""")
                    sb.appendLine("""  <text x="${fmtCoord(x)}" y="${fmtCoord(bottom + 22)}" text-anchor="middle" font-size="12" fill="#374151">${formatAxisValue(maxY * frac)}</text>""")
                }
                val threshX = hLeft + (0.02 / maxY) * hW
                if (threshX in hLeft..hRight) {
                    sb.appendLine("""  <line x1="${fmtCoord(threshX)}" y1="$top" x2="${fmtCoord(threshX)}" y2="$bottom" stroke="${palette.accentLineHex}" stroke-width="2" stroke-dasharray="6,4"/>""")
                    sb.appendLine("""  <text x="${fmtCoord(threshX + 4)}" y="${fmtCoord(top - 6)}" font-size="12" fill="${palette.accentLineHex}">优势种阈值 Y=0.02</text>""")
                }
                val rowCount = items.size.coerceAtLeast(1)
                val rowH = chartH / rowCount
                val barH = (rowH * 0.58).coerceIn(14.0, 38.0)
                items.forEachIndexed { idx, (name, yVal) ->
                    val cy = top + rowH * (idx + 0.5)
                    val bw = (yVal / maxY) * hW
                    val fill = if (yVal > 0.02) palette.primaryBarHex else "#9CA3AF"
                    sb.appendLine("""  <text x="${hLeft - 12}" y="${fmtCoord(cy + 4)}" text-anchor="end" font-size="13" fill="#1F2937">${xmlEsc(name.take(12))}</text>""")
                    sb.appendLine("""  <rect x="$hLeft" y="${fmtCoord(cy - barH / 2)}" width="${fmtCoord(bw)}" height="${fmtCoord(barH)}" rx="4" fill="$fill"/>""")
                    sb.appendLine("""  <text x="${fmtCoord(hLeft + bw + 8)}" y="${fmtCoord(cy + 4)}" font-size="12" fill="#111827">${formatAxisValue(yVal)}</text>""")
                }
            }
        }

        sb.appendLine("</svg>")
        return sb.toString()
    }

    private fun appendSvgGrid(sb: StringBuilder, left: Double, right: Double, top: Double, bottom: Double, yMax: Double, isPct: Boolean) {
        val chartH = bottom - top
        for (i in 0..5) {
            val frac = i / 5.0
            val y = bottom - frac * chartH
            sb.appendLine("""  <line x1="$left" y1="${fmtCoord(y)}" x2="$right" y2="${fmtCoord(y)}" stroke="${if (i == 0) "#374151" else "#E5E7EB"}" stroke-width="${if (i == 0) "1.5" else "1"}"/>""")
            val lbl = if (isPct) "${(yMax * frac).toInt()}%" else formatAxisValue(yMax * frac)
            sb.appendLine("""  <text x="${left - 10}" y="${fmtCoord(y + 4)}" text-anchor="end" font-size="12" fill="#374151">$lbl</text>""")
        }
        sb.appendLine("""  <line x1="$left" y1="$top" x2="$left" y2="$bottom" stroke="#374151" stroke-width="1.5"/>""")
    }

    private fun drawToCanvas(
        canvas: Canvas,
        data: ChartPreparedData,
        type: ScientificChartType,
        w: Float,
        h: Float,
        palette: ChartColorPalette,
    ) {
        val s = w / 1200f
        val groups = groupsFor(palette)
        canvas.drawColor(Color.WHITE)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 24f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B7280")
            textSize = 14f * s
            textAlign = Paint.Align.CENTER
        }
        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#374151")
            strokeWidth = 1.6f * s
        }
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E7EB")
            strokeWidth = 1f * s
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#374151")
            textSize = 12f * s
            textAlign = Paint.Align.RIGHT
        }
        val xLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            textSize = 13f * s
            textAlign = Paint.Align.CENTER
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 12f * s
            textAlign = Paint.Align.CENTER
        }
        val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            textSize = 14f * s
            textAlign = Paint.Align.LEFT
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * s
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        canvas.drawText(data.title, w / 2f, 44f * s, titlePaint)
        canvas.drawText(data.subtitle, w / 2f, 68f * s, subtitlePaint)

        val left = 110f * s
        val right = w - 90f * s
        val top = 125f * s
        val bottom = h - 90f * s
        val chartW = right - left
        val chartH = bottom - top

        when (type) {
            ScientificChartType.DensityStacked,
            ScientificChartType.BiomassStacked,
            ScientificChartType.RelativeComposition,
            -> {
                val rawSource = if (type == ScientificChartType.BiomassStacked) data.biomassByGroup else data.densityByGroup
                val isPct = type == ScientificChartType.RelativeComposition
                val rows = if (isPct) {
                    rawSource.map { row ->
                        val sum = row.values.sum()
                        if (sum <= 0.0) row else row.mapValues { (_, v) -> v / sum * 100.0 }
                    }
                } else {
                    rawSource
                }
                val activeGroups = groups.filter { (g, _) -> rows.any { (it[g] ?: 0.0) > 0.0 } }.ifEmpty { groups.take(4) }
                val itemW = 115f * s
                var lx = (w - activeGroups.size * itemW) / 2f
                val ly = 100f * s
                for ((name, hex) in activeGroups) {
                    fillPaint.color = Color.parseColor(hex)
                    canvas.drawRoundRect(lx, ly - 13f * s, lx + 16f * s, ly + 2f * s, 3f * s, 3f * s, fillPaint)
                    canvas.drawText(name, lx + 22f * s, ly, legendPaint)
                    lx += itemW
                }

                val yMax = if (isPct) 100.0 else niceCeiling(rows.maxOfOrNull { it.values.sum() } ?: 1.0)
                for (i in 0..5) {
                    val frac = i / 5f
                    val y = bottom - frac * chartH
                    canvas.drawLine(left, y, right, y, if (i == 0) axisPaint else gridPaint)
                    val lbl = if (isPct) "${(yMax * frac).toInt()}%" else formatAxisValue(yMax * frac)
                    canvas.drawText(lbl, left - 10f * s, y + 4f * s, labelPaint)
                }
                canvas.drawLine(left, top, left, bottom, axisPaint)

                val n = data.pointLabels.size.coerceAtLeast(1)
                val slotW = chartW / n
                val barW = (slotW * 0.56f).coerceIn(14f * s, 72f * s)
                for (i in data.pointLabels.indices) {
                    val cx = left + slotW * (i + 0.5f)
                    var curY = bottom
                    val row = rows[i]
                    for ((name, hex) in activeGroups) {
                        val v = row[name] ?: 0.0
                        if (v <= 0.0) continue
                        val segH = ((v / yMax) * chartH).toFloat()
                        val ny = (curY - segH).coerceAtLeast(top)
                        fillPaint.color = Color.parseColor(hex)
                        canvas.drawRect(cx - barW / 2f, ny, cx + barW / 2f, curY, fillPaint)
                        curY = ny
                    }
                    val total = row.values.sum()
                    if (total > 0.0) {
                        val lbl = if (isPct) "100%" else formatAxisValue(total)
                        canvas.drawText(lbl, cx, (curY - 6f * s).coerceAtLeast(top - 4f * s), valuePaint)
                    }
                    canvas.drawText(data.pointLabels[i].take(10), cx, bottom + 24f * s, xLabelPaint)
                }
            }

            ScientificChartType.DualAxisDensityBiomass -> {
                val barColor = Color.parseColor(palette.primaryBarHex)
                val lineColor = Color.parseColor(palette.accentLineHex)
                val ly = 100f * s
                fillPaint.color = barColor
                canvas.drawRoundRect(w / 2f - 150f * s, ly - 13f * s, w / 2f - 134f * s, ly + 2f * s, 3f * s, 3f * s, fillPaint)
                canvas.drawText("总密度 (ind/L)", w / 2f - 128f * s, ly, legendPaint)
                linePaint.color = lineColor
                canvas.drawLine(w / 2f + 20f * s, ly - 5f * s, w / 2f + 46f * s, ly - 5f * s, linePaint)
                canvas.drawText("总生物量 (mg/L)", w / 2f + 54f * s, ly, legendPaint)

                val yMaxL = niceCeiling(data.totalDensity.maxOrNull() ?: 1.0)
                val yMaxR = niceCeiling(data.totalBiomass.maxOrNull() ?: 1.0)
                val rightLabelPaint = Paint(labelPaint).apply {
                    textAlign = Paint.Align.LEFT
                    color = lineColor
                }
                for (i in 0..5) {
                    val frac = i / 5f
                    val y = bottom - frac * chartH
                    canvas.drawLine(left, y, right, y, if (i == 0) axisPaint else gridPaint)
                    canvas.drawText(formatAxisValue(yMaxL * frac), left - 10f * s, y + 4f * s, labelPaint)
                    canvas.drawText(formatAxisValue(yMaxR * frac), right + 10f * s, y + 4f * s, rightLabelPaint)
                }
                canvas.drawLine(left, top, left, bottom, axisPaint)
                canvas.drawLine(right, top, right, bottom, Paint(axisPaint).apply { color = lineColor })

                val n = data.pointLabels.size.coerceAtLeast(1)
                val slotW = chartW / n
                val barW = (slotW * 0.48f).coerceIn(14f * s, 64f * s)
                val path = Path()
                val dots = mutableListOf<Pair<Float, Float>>()
                for (i in data.pointLabels.indices) {
                    val cx = left + slotW * (i + 0.5f)
                    val bh = ((data.totalDensity[i] / yMaxL) * chartH).toFloat()
                    fillPaint.color = Color.argb(204, Color.red(barColor), Color.green(barColor), Color.blue(barColor))
                    canvas.drawRect(cx - barW / 2f, bottom - bh, cx + barW / 2f, bottom, fillPaint)

                    val by = bottom - ((data.totalBiomass[i] / yMaxR) * chartH).toFloat()
                    if (i == 0) path.moveTo(cx, by) else path.lineTo(cx, by)
                    dots += cx to by
                    canvas.drawText(data.pointLabels[i].take(10), cx, bottom + 24f * s, xLabelPaint)
                }
                linePaint.color = lineColor
                canvas.drawPath(path, linePaint)
                fillPaint.color = lineColor
                for ((dx, dy) in dots) {
                    canvas.drawCircle(dx, dy, 5f * s, fillPaint)
                }
            }

            ScientificChartType.DiversityMultiLine -> {
                val series = listOf(
                    Triple("Shannon H'", palette.multiLineHex[0], data.hValues),
                    Triple("Margalef D", palette.multiLineHex[1], data.dValues),
                    Triple("Pielou J", palette.multiLineHex[2], data.jValues),
                )
                var lx = w / 2f - 180f * s
                val ly = 100f * s
                for ((name, hex, _) in series) {
                    linePaint.color = Color.parseColor(hex)
                    canvas.drawLine(lx, ly - 5f * s, lx + 24f * s, ly - 5f * s, linePaint)
                    canvas.drawText(name, lx + 30f * s, ly, legendPaint)
                    lx += 130f * s
                }
                val maxVal = series.flatMap { it.third }.filterNotNull().maxOrNull() ?: 1.0
                val yMax = niceCeiling(maxVal.coerceAtLeast(1.0))
                for (i in 0..5) {
                    val frac = i / 5f
                    val y = bottom - frac * chartH
                    canvas.drawLine(left, y, right, y, if (i == 0) axisPaint else gridPaint)
                    canvas.drawText(formatAxisValue(yMax * frac), left - 10f * s, y + 4f * s, labelPaint)
                }
                canvas.drawLine(left, top, left, bottom, axisPaint)

                val n = data.pointLabels.size.coerceAtLeast(1)
                val slotW = chartW / n
                for (i in data.pointLabels.indices) {
                    val cx = left + slotW * (i + 0.5f)
                    canvas.drawText(data.pointLabels[i].take(10), cx, bottom + 24f * s, xLabelPaint)
                }
                for ((_, hex, vals) in series) {
                    val c = Color.parseColor(hex)
                    linePaint.color = c
                    fillPaint.color = c
                    val path = Path()
                    var started = false
                    vals.forEachIndexed { i, v ->
                        if (v != null) {
                            val cx = left + slotW * (i + 0.5f)
                            val cy = bottom - ((v / yMax) * chartH).toFloat()
                            if (!started) {
                                path.moveTo(cx, cy)
                                started = true
                            } else {
                                path.lineTo(cx, cy)
                            }
                            canvas.drawCircle(cx, cy, 4.5f * s, fillPaint)
                        }
                    }
                    if (started) canvas.drawPath(path, linePaint)
                }
            }

            ScientificChartType.DominantSpeciesBar -> {
                val items = data.topDominant
                val hLeft = 230f * s
                val hRight = w - 90f * s
                val hW = hRight - hLeft
                val maxY = niceCeiling((items.maxOfOrNull { it.second } ?: 0.05).coerceAtLeast(0.03))
                for (i in 0..5) {
                    val frac = i / 5f
                    val x = hLeft + frac * hW
                    canvas.drawLine(x, top, x, bottom, if (i == 0) axisPaint else gridPaint)
                    canvas.drawText(formatAxisValue(maxY * frac), x, bottom + 22f * s, xLabelPaint)
                }
                val threshX = hLeft + ((0.02 / maxY) * hW).toFloat()
                if (threshX in hLeft..hRight) {
                    val dashColor = Color.parseColor(palette.accentLineHex)
                    val dashPaint = Paint(linePaint).apply {
                        color = dashColor
                        strokeWidth = 2f * s
                        pathEffect = DashPathEffect(floatArrayOf(8f * s, 5f * s), 0f)
                    }
                    canvas.drawLine(threshX, top, threshX, bottom, dashPaint)
                    val tp = Paint(legendPaint).apply {
                        color = dashColor
                        textSize = 12f * s
                    }
                    canvas.drawText("优势种阈值 Y=0.02", threshX + 6f * s, top - 6f * s, tp)
                }
                val rowCount = items.size.coerceAtLeast(1)
                val rowH = chartH / rowCount
                val barH = (rowH * 0.58f).coerceIn(14f * s, 38f * s)
                val leftValPaint = Paint(valuePaint).apply { textAlign = Paint.Align.LEFT }
                val primaryColor = Color.parseColor(palette.primaryBarHex)
                items.forEachIndexed { idx, (name, yVal) ->
                    val cy = top + rowH * (idx + 0.5f)
                    val bw = ((yVal / maxY) * hW).toFloat()
                    fillPaint.color = if (yVal > 0.02) primaryColor else Color.parseColor("#9CA3AF")
                    canvas.drawText(name.take(12), hLeft - 12f * s, cy + 4f * s, labelPaint)
                    canvas.drawRoundRect(hLeft, cy - barH / 2f, hLeft + bw, cy + barH / 2f, 4f * s, 4f * s, fillPaint)
                    canvas.drawText(formatAxisValue(yVal), hLeft + bw + 8f * s, cy + 4f * s, leftValPaint)
                }
            }
        }
    }

    private fun niceCeiling(value: Double): Double {
        if (value <= 0.0) return 1.0
        val exp = floor(log10(value))
        val base = 10.0.pow(exp)
        val normalized = value / base
        val nice = when {
            normalized <= 1.0 -> 1.0
            normalized <= 2.0 -> 2.0
            normalized <= 2.5 -> 2.5
            normalized <= 5.0 -> 5.0
            else -> 10.0
        }
        return nice * base
    }

    private fun formatAxisValue(v: Double): String {
        if (v == 0.0) return "0"
        return when {
            v >= 100.0 -> String.format(Locale.US, "%.0f", v)
            v >= 10.0 -> String.format(Locale.US, "%.1f", v)
            v >= 0.1 -> String.format(Locale.US, "%.2f", v)
            else -> String.format(Locale.US, "%.3g", v)
        }
    }

    private fun fmtCoord(v: Double): String = String.format(Locale.US, "%.1f", v)

    private fun xmlEsc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
