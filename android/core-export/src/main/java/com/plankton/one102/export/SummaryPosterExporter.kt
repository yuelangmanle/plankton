package com.plankton.one102.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.plankton.one102.domain.BiomassCell
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.calcDataset
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 课题组微信汇报「一图流长图」生成器（1200×2150 竖版高清 PNG）：
 * 将项目概况 KPI 卡片 + 密度/生物量双轴复合图 + 优势种 Top 排行 + 多样性快评结论
 * 与方法学溯源脚标合成单张可直发微信群的高颜值汇报长图。
 */
object SummaryPosterExporter {
    fun renderPosterBitmap(
        dataset: Dataset,
        palette: ChartColorPalette = ChartColorPalette.Nature,
    ): Bitmap {
        val w = 1200
        val h = 2150
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.parseColor("#F5F7FA"))

        val calc = calcDataset(dataset)
        val activeSpecies = dataset.species.filter { sp -> sp.countsByPointId.values.any { it > 0 } }
        val pointDensities = dataset.points.map { p ->
            activeSpecies.sumOf { sp -> calc.perSpeciesByPoint[sp.id]?.get(p.id)?.density ?: 0.0 }
        }
        val pointBiomasses = dataset.points.map { p ->
            activeSpecies.sumOf { sp -> (calc.perSpeciesByPoint[sp.id]?.get(p.id)?.biomass as? BiomassCell.Value)?.mgPerL ?: 0.0 }
        }
        val hVals = dataset.points.mapNotNull { p -> calc.pointIndexById[p.id]?.H?.takeIf { it.isFinite() } }
        val avgDensity = pointDensities.takeIf { it.isNotEmpty() }?.average() ?: 0.0
        val avgBiomass = pointBiomasses.takeIf { it.isNotEmpty() }?.average() ?: 0.0
        val avgH = hVals.takeIf { it.isNotEmpty() }?.average()
        val missingWetCount = activeSpecies.count { it.avgWetWeightMg == null }

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(palette.primaryBarHex) }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E7EB")
            textSize = 24f
        }
        val h2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val kpiValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(palette.primaryBarHex)
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val kpiLblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B7280")
            textSize = 21f
            textAlign = Paint.Align.CENTER
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#374151")
            textSize = 24f
        }

        // 1. 顶部主题横幅
        canvas.drawRoundRect(RectF(40f, 36f, w - 40f, 226f), 28f, 28f, accentPaint)
        val projectTitle = dataset.titlePrefix.trim().ifBlank { "浮游动物水生态调查" }
        canvas.drawText(projectTitle.take(20), 80f, 118f, titlePaint)
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
        canvas.drawText("浮游动物群落一图流快报 · ${dataset.points.size} 个采样点 · $dateStr", 80f, 174f, subPaint)

        // 2. 四宫格 KPI 指标卡片
        val kpis = listOf(
            "检出物种数" to "${activeSpecies.size} 种",
            "平均密度" to "${String.format(Locale.US, "%.2f", avgDensity)} ind/L",
            "平均生物量" to "${String.format(Locale.US, "%.3f", avgBiomass)} mg/L",
            "平均 H' 指数" to (avgH?.let { String.format(Locale.US, "%.3f", it) } ?: "—"),
        )
        val kpiW = (w - 80f - 36f) / 4f
        kpis.forEachIndexed { idx, (label, value) ->
            val left = 40f + idx * (kpiW + 12f)
            val rect = RectF(left, 250f, left + kpiW, 380f)
            canvas.drawRoundRect(rect, 20f, 20f, cardPaint)
            canvas.drawText(value, rect.centerX(), 312f, kpiValPaint)
            canvas.drawText(label, rect.centerX(), 352f, kpiLblPaint)
        }

        // 3. 嵌入密度 + 生物量双轴复合图
        val chart1Card = RectF(40f, 404f, w - 40f, 1080f)
        canvas.drawRoundRect(chart1Card, 24f, 24f, cardPaint)
        val dualBmp = ScientificChartExporter.renderPreviewBitmap(dataset, ScientificChartType.DualAxisDensityBiomass, 1080, 620, palette)
        try {
            canvas.drawBitmap(dualBmp, null, Rect(60, 424, w - 60, 1060), null)
        } finally {
            dualBmp.recycle()
        }

        // 4. 嵌入优势种 Top10 横向条形图
        val chart2Card = RectF(40f, 1104f, w - 40f, 1760f)
        canvas.drawRoundRect(chart2Card, 24f, 24f, cardPaint)
        val domBmp = ScientificChartExporter.renderPreviewBitmap(dataset, ScientificChartType.DominantSpeciesBar, 1080, 610, palette)
        try {
            canvas.drawBitmap(domBmp, null, Rect(60, 1124, w - 60, 1740), null)
        } finally {
            domBmp.recycle()
        }

        // 5. 生态快评与方法学可溯源脚标卡
        val footerCard = RectF(40f, 1784f, w - 40f, 2106f)
        canvas.drawRoundRect(footerCard, 24f, 24f, cardPaint)
        canvas.drawText("群落快评与方法学溯源", 76f, 1842f, h2Paint)
        val topDomNames = dataset.species.mapNotNull { sp ->
            val y = calc.perSpeciesByPoint[sp.id].orEmpty().values.mapNotNull { it.Y?.takeIf { v -> v > 0.02 } }.maxOrNull()
                ?: return@mapNotNull null
            sp.nameCn to y
        }.sortedByDescending { it.second }.take(4).joinToString("、") { it.first }.ifBlank { "无明显单一优势种" }

        val lines = listOf(
            "• 主要优势种（Y>0.02）：$topDomNames",
            "• 采样点密度极差：${String.format(Locale.US, "%.2f", pointDensities.minOrNull() ?: 0.0)} ~ ${String.format(Locale.US, "%.2f", pointDensities.maxOrNull() ?: 0.0)} ind/L",
            "• 公式口径：密度 = (n / ${dataset.countFrameVolumeMl}) × (Vc / Vo)，优势种阈值 Y > 0.02",
            "• 湿重完整度：${activeSpecies.size - missingWetCount}/${activeSpecies.size} 种已匹配湿重 · 由「浮游动物一体化」离线计算生成",
        )
        lines.forEachIndexed { i, text ->
            canvas.drawText(text, 76f, 1898f + i * 48f, bodyPaint)
        }

        return bmp
    }

    fun exportPosterPngBytes(
        dataset: Dataset,
        palette: ChartColorPalette = ChartColorPalette.Nature,
    ): ByteArray {
        val bmp = renderPosterBitmap(dataset, palette)
        return try {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }
}
