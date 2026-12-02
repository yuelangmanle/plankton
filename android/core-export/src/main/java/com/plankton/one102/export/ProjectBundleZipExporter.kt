package com.plankton.one102.export

import android.content.Context
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.ExcelMetadataConfig
import com.plankton.one102.domain.LibraryMeta
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 一键项目成果打包导出器（ZIP）：
 * - 01_表格/：表1.xlsx、表2.xlsx、平均湿重表.xlsx
 * - 02_科研图表/：6 类图的高清 PNG（2400×1400）+ 真矢量 SVG
 * - 03_报告/：严格对齐模板的浮游动物调查报告.docx
 */
object ProjectBundleZipExporter {
    suspend fun buildZipBytes(
        context: Context,
        dataset: Dataset,
        latinOptions: ExportLatinOptions,
        libraryMeta: LibraryMeta?,
        latinNameMap: Map<String, String?>,
        wetWeightRows: List<WetWeightExportRow>,
        formatted: Boolean,
        metadata: ExcelMetadataConfig,
        reportConfig: TemplateWordReportConfig,
        narrative: TemplateReportNarrative?,
        reportExtra: ReportBackgroundExtra,
        chartPalette: ChartColorPalette = ChartColorPalette.Classic,
    ): ByteArray {
        val exporter = ExcelTemplateExporter(context.applicationContext)
        val stem = dataset.titlePrefix.trim().ifBlank { "浮游动物" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val out = ByteArrayOutputStream()

        ZipOutputStream(out).use { zos ->
            fun addEntry(path: String, bytes: ByteArray) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(bytes)
                zos.closeEntry()
            }

            // 1. Excel 报表
            val t1 = exporter.exportTable1(dataset, latinOptions, null, libraryMeta, latinNameMap, formatted = formatted, metadata = metadata)
            addEntry("01_表格/${stem}-表1.xlsx", t1.bytes)
            val t2 = exporter.exportTable2(dataset, latinOptions, null, libraryMeta, latinNameMap, formatted = formatted, metadata = metadata)
            addEntry("01_表格/${stem}-表2.xlsx", t2.bytes)
            if (wetWeightRows.isNotEmpty()) {
                val ww = exporter.exportWetWeightTable(dataset, wetWeightRows, libraryMeta, formatted = formatted, metadata = metadata)
                addEntry("01_表格/${stem}-平均湿重表.xlsx", ww.bytes)
            }

            // 2. 6 类科研图表（高清 PNG + 真矢量 SVG）
            val embeddedCharts = mutableListOf<Pair<String, ByteArray>>()
            for (type in ScientificChartType.entries) {
                val png = ScientificChartExporter.exportBytes(dataset, type, ChartExportFormat.Png, chartPalette)
                addEntry("02_科研图表/${stem}-${type.shortLabel}.png", png)
                val svg = ScientificChartExporter.exportBytes(dataset, type, ChartExportFormat.Svg, chartPalette)
                addEntry("02_科研图表/${stem}-${type.shortLabel}.svg", svg)
                if (type == ScientificChartType.DensityStacked || type == ScientificChartType.DualAxisDensityBiomass || type == ScientificChartType.DiversityMultiLine) {
                    embeddedCharts += type.title to png
                }
            }

            // 3. 模板化 Word 调查报告
            val docx = TemplateWordReportExporter.export(
                dataset = dataset,
                config = reportConfig,
                narrative = narrative,
                extra = reportExtra,
                chartImages = if (reportConfig.includeCharts) embeddedCharts else emptyList(),
            )
            addEntry("03_报告/${stem}-浮游动物调查报告.docx", docx)
        }

        return out.toByteArray()
    }
}
