package com.plankton.one102.export

import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.ByteArrayOutputStream

/**
 * 可兼容性数据集导入模板导出器：
 * 生成 100% 兼容「智能导入」的标准 Excel / CSV / TXT 模板，方便用户在电脑或手机上填报后直接导入。
 */
object ImportTemplateExporter {

    /**
     * 导出兼容 Excel 模板（.xlsx）：
     * - Sheet 1：宽表模板（推荐，含大类/物种/拉丁名/平均湿重 + 浓缩体积/原水体积行 + 示例点位与计数）
     * - Sheet 2：长表模板（点位/物种/计数，适合数据库或程序直接导出的流水表）
     * - Sheet 3：填写与兼容说明
     */
    fun buildExcelTemplateBytes(): ByteArray {
        val wb = XSSFWorkbook()
        try {
            val headerFont = wb.createFont().apply {
                bold = true
                fontHeightInPoints = 11
            }
            val headerStyle = wb.createCellStyle().apply {
                setFont(headerFont)
                alignment = HorizontalAlignment.CENTER
                fillForegroundColor = IndexedColors.PALE_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
            }

            // Sheet 1: 宽表模板（推荐）
            val wide = wb.createSheet("浮游动物计数(宽表模板)")
            val wideHeaders = listOf("大类", "物种", "拉丁名(可选)", "平均湿重mg(可选)", "S1", "S2", "S3")
            val r0 = wide.createRow(0)
            wideHeaders.forEachIndexed { idx, title ->
                r0.createCell(idx).apply {
                    setCellValue(title)
                    cellStyle = headerStyle
                }
            }
            val rConc = wide.createRow(1)
            rConc.createCell(1).setCellValue("浓缩体积(mL)")
            rConc.createCell(4).setCellValue(30.0)
            rConc.createCell(5).setCellValue(25.0)
            rConc.createCell(6).setCellValue(40.0)

            val rOrig = wide.createRow(2)
            rOrig.createCell(1).setCellValue("原水体积(L)")
            rOrig.createCell(4).setCellValue(20.0)
            rOrig.createCell(5).setCellValue(20.0)
            rOrig.createCell(6).setCellValue(20.0)

            val wideSamples = listOf(
                listOf("轮虫", "萼花臂尾轮虫", "Brachionus calyciflorus", 0.0005, 12, 8, 15),
                listOf("轮虫", "针簇多肢轮虫", "Polyarthra trigla", 0.0003, 5, 14, 6),
                listOf("枝角类", "长额象鼻溞", "Bosmina longirostris", 0.004, 3, 2, 7),
                listOf("桡足类", "广布中剑水蚤", "Mesocyclops leuckarti", 0.025, 4, 6, 3),
            )
            wideSamples.forEachIndexed { idx, rowData ->
                val row = wide.createRow(idx + 3)
                rowData.forEachIndexed { c, v ->
                    val cell = row.createCell(c)
                    when (v) {
                        is Number -> cell.setCellValue(v.toDouble())
                        else -> cell.setCellValue(v.toString())
                    }
                }
            }
            wideHeaders.indices.forEach { wide.setColumnWidth(it, if (it in 1..2) 22 * 256 else 14 * 256) }

            // Sheet 2: 长表模板
            val longSheet = wb.createSheet("长表模板(点位-物种-计数)")
            val longHeaders = listOf("点位", "浓缩体积(mL)", "原水体积(L)", "大类", "物种", "计数")
            val lr0 = longSheet.createRow(0)
            longHeaders.forEachIndexed { idx, title ->
                lr0.createCell(idx).apply {
                    setCellValue(title)
                    cellStyle = headerStyle
                }
            }
            val longSamples = listOf(
                listOf("S1", 30.0, 20.0, "轮虫", "萼花臂尾轮虫", 12),
                listOf("S1", 30.0, 20.0, "枝角类", "长额象鼻溞", 3),
                listOf("S2", 25.0, 20.0, "轮虫", "萼花臂尾轮虫", 8),
                listOf("S2", 25.0, 20.0, "桡足类", "广布中剑水蚤", 6),
            )
            longSamples.forEachIndexed { idx, rowData ->
                val row = longSheet.createRow(idx + 1)
                rowData.forEachIndexed { c, v ->
                    val cell = row.createCell(c)
                    when (v) {
                        is Number -> cell.setCellValue(v.toDouble())
                        else -> cell.setCellValue(v.toString())
                    }
                }
            }
            longHeaders.indices.forEach { longSheet.setColumnWidth(it, 16 * 256) }

            // Sheet 3: 填写说明
            val guide = wb.createSheet("填写说明")
            val notes = listOf(
                "浮游动物一体化 · 通用兼容导入模板说明",
                "1. 宽表模板（推荐）：保留「物种」列和各采样点列即可，大类/拉丁名/平均湿重列可留空或删除。",
                "2. 浓缩体积行和原水体积行均为可选：缺失时软件也能正常导入，之后可在「采样点」页补填。",
                "3. 支持自由增减采样点列，顺序不限；合计/总计/平均/序号列会自动忽略。",
                "4. 也支持「转置表」（行=点位，列=物种）、「长表」（点位/物种/计数）以及多个单点位工作表自动合并。",
                "5. 如果原始文件极其不规范（例如合并错乱、混杂说明文字），可在历史数据集页使用「AI 云端清洗导入」。",
            )
            notes.forEachIndexed { idx, text ->
                guide.createRow(idx).createCell(0).setCellValue(text)
            }
            guide.setColumnWidth(0, 80 * 256)

            val out = ByteArrayOutputStream()
            wb.write(out)
            return out.toByteArray()
        } finally {
            wb.close()
        }
    }

    /**
     * 导出兼容 CSV 模板（UTF-8 BOM，确保 Excel/WPS 直接打开中文不乱码）。
     */
    fun buildCsvTemplateBytes(): ByteArray {
        val content = buildString {
            appendLine("大类,物种,拉丁名,平均湿重(mg),S1,S2,S3")
            appendLine(",浓缩体积(mL),,,30,25,40")
            appendLine(",原水体积(L),,,20,20,20")
            appendLine("轮虫,萼花臂尾轮虫,Brachionus calyciflorus,0.0005,12,8,15")
            appendLine("轮虫,针簇多肢轮虫,Polyarthra trigla,0.0003,5,14,6")
            appendLine("枝角类,长额象鼻溞,Bosmina longirostris,0.004,3,2,7")
            appendLine("桡足类,广布中剑水蚤,Mesocyclops leuckarti,0.025,4,6,3")
        }
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        return bom + content.toByteArray(Charsets.UTF_8)
    }

    /**
     * 导出兼容 TXT 模板（既支持制表符/空格表格，也支持点位分段文本）。
     */
    fun buildTxtTemplateBytes(): ByteArray {
        val content = buildString {
            appendLine("# 浮游动物一体化 TXT 导入模板（以 # 开头的注释行会自动忽略）")
            appendLine("# 写法一（推荐，制表符或空格分隔宽表）：")
            appendLine("大类\t物种\tS1\tS2\tS3")
            appendLine("\t浓缩体积(mL)\t30\t25\t40")
            appendLine("\t原水体积(L)\t20\t20\t20")
            appendLine("轮虫\t萼花臂尾轮虫\t12\t8\t15")
            appendLine("枝角类\t长额象鼻溞\t3\t2\t7")
            appendLine("桡足类\t广布中剑水蚤\t4\t6\t3")
            appendLine()
            appendLine("# 写法二（也可单独新建 TXT 按点位分段记录，软件同样自动识别）：")
            appendLine("# 点位：S1（浓缩体积 30mL，原水体积 20L）")
            appendLine("# 萼花臂尾轮虫 12")
            appendLine("# 长额象鼻溞：3")
        }
        return content.toByteArray(Charsets.UTF_8)
    }
}
