package com.plankton.one102.importer

import com.plankton.one102.export.ImportTemplateExporter
import com.plankton.one102.export.WetWeightExportRow
import com.plankton.one102.export.buildDatabaseWetWeightExportBytes
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class SmartDatasetImporterTest {

    @Test
    fun parsesRealDiaozhongTable1WithBlankLeftHeaderAndUnlabeledConcRow() {
        // 完整复刻真实文件《吊钟 26 年下半年表1(1).xlsx》结构：
        // R3 左侧 A3..F3 全空、G3..L3 为 SS1..SS6；R4 左侧 A4..F4 全空、G4..L4 为无标签浓缩体积；F 列带行内拉丁名
        val grid = listOf(
            listOf("吊钟 26 年下半年浮游动物计数"),
            listOf("", "", "", "", "", "", "", "", "", "", "", ""),
            listOf("", "", "", "", "", "", "SS1", "SS2", "SS3", "SS4", "SS5", "SS6"),
            listOf("", "", "", "", "", "", "45.0", "45.0", "44.0", "58.0", "57.0", "45.0"),
            listOf("原生动物", "肉足亚门-根足纲", "表壳目", "砂壳科", "砂壳虫属", "瘤棘砂壳虫（Difflugia tuberspinifera）", "0.0", "0.0", "1.0", "2.0", "0.0", "0.0"),
            listOf("轮虫类", "轮虫纲", "单巢目", "臂尾轮科", "臂尾轮属", "镰状臂尾轮虫（Brachiouns falcatus）", "1.0", "1.0", "1.0", "0.0", "2.0", "0.0"),
            listOf("桡足类", "桡足纲", "剑水蚤目", "剑水蚤科", "剑水蚤属", "近邻剑水蚤（Cyclops vicinus）", "0.0", "0.0", "0.0", "0.0", "1.0", "0.0"),
            listOf("总计", "", "", "", "", "", "1.0", "1.0", "2.0", "2.0", "3.0", "0.0"),
        )

        val result = parseDatasetFromGrid(grid, titleHint = "吊钟 26 年下半年表1(1).xlsx")
        assertEquals(listOf("SS1", "SS2", "SS3", "SS4", "SS5", "SS6"), result.dataset.points.map { it.label })
        assertEquals(45.0, result.dataset.points[0].vConcMl)
        assertEquals(58.0, result.dataset.points[3].vConcMl)
        assertEquals(listOf("瘤棘砂壳虫", "镰状臂尾轮虫", "近邻剑水蚤"), result.dataset.species.map { it.nameCn })
        assertEquals("Difflugia tuberspinifera", result.dataset.species[0].nameLatin)
        assertEquals("原生动物", result.dataset.species[0].taxonomy.lvl1)
        val ss4 = result.dataset.points[3].id
        assertEquals(2, result.dataset.species[0].countsByPointId[ss4])
    }

    @Test
    fun parsesRealDiaozhongTable2PresenceMatrixWithPlusMarks() {
        val grid = listOf(
            listOf("", "", "", "", "", "", "", "", "", ""),
            listOf("", "", "", "", "SS1", "SS2", "SS3", "SS4", "SS5", "SS6"),
            listOf("原生动物", "肉足亚门-根足纲", "砂壳虫属", "瘤棘砂壳虫（Difflugia tuberspinifera）", "", "", "+", "+", "", ""),
            listOf("轮虫类", "轮虫纲", "臂尾轮属", "镰状臂尾轮虫（Brachiouns falcatus）", "+", "+", "+", "", "+", ""),
        )

        val result = parseDatasetFromGrid(grid, titleHint = "吊钟表2.xlsx")
        assertEquals(listOf("SS1", "SS2", "SS3", "SS4", "SS5", "SS6"), result.dataset.points.map { it.label })
        assertEquals(listOf("瘤棘砂壳虫", "镰状臂尾轮虫"), result.dataset.species.map { it.nameCn })
        val ss3 = result.dataset.points[2].id
        assertEquals(1, result.dataset.species[0].countsByPointId[ss3])
        assertTrue(result.warnings.any { it.contains("+") })
    }

    @Test
    fun parsesHeaderless3ColumnLongTableSpeciesCountPointWithoutVolumes() {
        // 用户提出的典型最简格式：第1列=物种，第2列=数量，第3列=所在点位，无表头、无浓缩体积与原水体积
        val grid = listOf(
            listOf("萼花臂尾轮虫", "12", "SS1"),
            listOf("萼花臂尾轮虫", "5", "SS2"),
            listOf("长额象鼻溞", "3", "SS1"),
            listOf("近邻剑水蚤", "7", "SS3"),
        )

        val result = parseDatasetFromGrid(grid, titleHint = "流水表.xlsx", defaultVOrigL = 20.0)
        assertEquals(listOf("SS1", "SS2", "SS3"), result.dataset.points.map { it.label })
        assertEquals(listOf("萼花臂尾轮虫", "长额象鼻溞", "近邻剑水蚤"), result.dataset.species.map { it.nameCn })
        val ss1 = result.dataset.points[0].id
        val ss2 = result.dataset.points[1].id
        assertEquals(12, result.dataset.species[0].countsByPointId[ss1])
        assertEquals(5, result.dataset.species[0].countsByPointId[ss2])
        assertEquals(null, result.dataset.points[0].vConcMl)
        assertEquals(20.0, result.dataset.points[0].vOrigL, 1e-6)
    }

    @Test
    fun parsesFlexibleWideTableWithoutConcRowAndIgnoresTotals() {
        val grid = listOf(
            listOf("2026年夏季太湖浮游动物调查"),
            listOf("序号", "大类", "中文名", "S1", "S2", "总计"),
            listOf("1", "轮虫", "萼花臂尾轮虫", "12", "8", "20"),
            listOf("2", "", "针簇多肢轮虫", "5", "10", "15"),
            listOf("3", "枝角类", "长额象鼻溞", "3", "2", "5"),
            listOf("合计", "", "", "20", "20", "40"),
        )

        val result = parseDatasetFromGrid(grid, titleHint = "夏季表.xlsx", defaultVOrigL = 20.0)
        assertEquals(2, result.dataset.points.size)
        assertEquals(listOf("S1", "S2"), result.dataset.points.map { it.label })
        assertEquals(3, result.dataset.species.size)
        assertEquals("轮虫类", result.dataset.species[1].taxonomy.lvl1)
        val p1 = result.dataset.points[0].id
        val p2 = result.dataset.points[1].id
        assertEquals(12, result.dataset.species[0].countsByPointId[p1])
        assertEquals(8, result.dataset.species[0].countsByPointId[p2])
        assertTrue(result.warnings.any { it.contains("浓缩体积") })
    }

    @Test
    fun extractsRealSpeciesNotJustFourBroadGroupsWhenHeaderMergedOverTaxonomyColumns() {
        val grid = listOf(
            listOf("种类", "", "", "点位1", "点位2"),
            listOf("原生动物", "砂壳虫科", "梨形砂壳虫", "4", "6"),
            listOf("轮虫", "臂尾轮科", "萼花臂尾轮虫", "12", "8"),
            listOf("轮虫", "臂尾轮科", "角突臂尾轮虫", "5", "3"),
            listOf("枝角类", "象鼻溞科", "长额象鼻溞", "2", "7"),
            listOf("桡足类", "剑水蚤科", "广布中剑水蚤", "9", "4"),
        )

        val result = parseDatasetFromGrid(grid, titleHint = "合并表头.xlsx")
        assertEquals(listOf("点位1", "点位2"), result.dataset.points.map { it.label })
        val speciesNames = result.dataset.species.map { it.nameCn }
        assertEquals(
            listOf("梨形砂壳虫", "萼花臂尾轮虫", "角突臂尾轮虫", "长额象鼻溞", "广布中剑水蚤"),
            speciesNames,
        )
        assertFalse(speciesNames.contains("轮虫"))
        assertFalse(speciesNames.contains("原生动物"))
    }

    @Test
    fun extractsSpeciesFromTwoRowCompoundHeaderAndSkipsPureGroupDividerRows() {
        val grid = listOf(
            listOf("浮游动物名称", "", "采样点计数", ""),
            listOf("大类", "种名", "S1", "S2"),
            listOf("轮虫类", "", "", ""),
            listOf("", "萼花臂尾轮虫", "10", "5"),
            listOf("枝角类", "", "", ""),
            listOf("", "长额象鼻溞", "3", "6"),
        )

        val result = parseDatasetFromGrid(grid, titleHint = "双行表头.xlsx")
        assertEquals(listOf("S1", "S2"), result.dataset.points.map { it.label })
        assertEquals(listOf("萼花臂尾轮虫", "长额象鼻溞"), result.dataset.species.map { it.nameCn })
    }

    @Test
    fun parsesFreeformTxtBlocksAndInlinePoints() {
        val txt = """
            # 现场手记
            点位：S1（浓缩体积 35mL，原水体积 20L）
            萼花臂尾轮虫 12
            针簇多肢轮虫：5
            [S2] 浓缩体积=25mL
            萼花臂尾轮虫 = 8
            广布中剑水蚤 4
        """.trimIndent()

        val result = parseDatasetFromText(txt, titleHint = "现场记录.txt")
        assertEquals("TXT 文本点位块", result.formatLabel)
        assertEquals(listOf("S1", "S2"), result.dataset.points.map { it.label })
        assertEquals(35.0, result.dataset.points[0].vConcMl)
        assertEquals(25.0, result.dataset.points[1].vConcMl)
    }

    @Test
    fun parsesAiCleanedJsonIncludingFlatArrayAndTruncatedOutput() {
        val flatArray = """
            ```json
            [
              {"species": "萼花臂尾轮虫", "point": "SS1", "count": 12, "lvl1": "轮虫"},
              {"species": "萼花臂尾轮虫", "point": "SS2", "count": 5, "lvl1": "轮虫"},
              {"species": "长额象鼻溞", "point": "SS1", "count": 3, "lvl1": "枝角类"}
            ]
            ```
        """.trimIndent()
        val flatRes = parseAiCleanedDatasetJson(flatArray, titleHint = "流水表.txt")
        assertEquals(listOf("SS1", "SS2"), flatRes.dataset.points.map { it.label })
        assertEquals(2, flatRes.dataset.species.size)

        val truncated = """
            {"title":"截断测试","points":[{"label":"P1"}],"species":[{"nameCn":"萼花臂尾轮虫","counts":{"P1":9}},{"nameCn":"未完
        """.trimIndent()
        val salvaged = parseAiCleanedDatasetJson(truncated, titleHint = "test.txt")
        assertEquals(1, salvaged.dataset.species.size)
        assertEquals("萼花臂尾轮虫", salvaged.dataset.species[0].nameCn)
        assertTrue(salvaged.warnings.any { it.contains("抢救") })
    }

    @Test
    fun exportedTemplatesAndDatabaseWetWeightExportWorkCleanly() {
        val csvBytes = ImportTemplateExporter.buildCsvTemplateBytes()
        val csvParsed = parseDatasetFromText(decodeTextBytes(csvBytes), titleHint = "模板.csv")
        assertEquals(3, csvParsed.dataset.points.size)
        assertEquals(4, csvParsed.dataset.species.size)

        val txtBytes = ImportTemplateExporter.buildTxtTemplateBytes()
        val txtParsed = parseDatasetFromText(decodeTextBytes(txtBytes), titleHint = "模板.txt")
        assertEquals(3, txtParsed.dataset.points.size)
        assertEquals(3, txtParsed.dataset.species.size)

        val xlsxBytes = ImportTemplateExporter.buildExcelTemplateBytes()
        assertNotNull(xlsxBytes)
        assertTrue(xlsxBytes.size > 1000)

        val dbWetBytes = buildDatabaseWetWeightExportBytes(
            rows = listOf(
                WetWeightExportRow("萼花臂尾轮虫", "Brachionus calyciflorus", 0.0005, "轮虫类", "臂尾轮科", "内置湿重库"),
                WetWeightExportRow("自建种A", null, 0.012, "枝角类", null, "自建(默认)"),
            ),
            sheetTitle = "平均湿重-全部",
            formatted = true,
        )
        XSSFWorkbook(ByteArrayInputStream(dbWetBytes)).use { wb ->
            assertEquals(1, wb.numberOfSheets)
            assertEquals(2, wb.getSheetAt(0).lastRowNum)
        }
    }
}
