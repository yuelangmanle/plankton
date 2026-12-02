package com.plankton.one102.export

import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.ExcelMetadataConfig
import com.plankton.one102.domain.LibraryMeta
import com.plankton.one102.domain.Point
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.Taxonomy
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExcelMetadataAndWetWeightTest {
    private fun sampleDataset(): Dataset {
        val p1 = Point(id = "p1", label = "S1", vConcMl = 20.0, vOrigL = 20.0)
        val sp1 = Species(
            id = "s1",
            nameCn = "萼花臂尾轮虫",
            nameLatin = "Brachionus calyciflorus",
            taxonomy = Taxonomy(lvl1 = "轮虫类", lvl2 = "单巢纲", lvl3 = "游泳目", lvl4 = "臂尾轮科", lvl5 = "臂尾轮属"),
            avgWetWeightMg = 0.002,
            countsByPointId = mapOf("p1" to 10),
        )
        val sp2 = Species(
            id = "s2",
            nameCn = "未知物种",
            taxonomy = Taxonomy(lvl1 = "原生动物"),
            avgWetWeightMg = null,
            countsByPointId = mapOf("p1" to 4),
        )
        return Dataset(
            id = "ds1",
            titlePrefix = "测试水库",
            createdAt = "2026-12-01T00:00:00Z",
            updatedAt = "2026-12-01T00:00:00Z",
            points = listOf(p1),
            species = listOf(sp1, sp2),
        )
    }

    @Test
    fun `parses flexible metadata date formats`() {
        assertNotNull(parseExcelMetadataDate("2026-12-01"))
        assertNotNull(parseExcelMetadataDate("2026-12-01 18:30"))
        assertNotNull(parseExcelMetadataDate("2026/12/01 18:30:45"))
        assertNotNull(parseExcelMetadataDate("2026-12-01T10:00:00Z"))
        assertNull(parseExcelMetadataDate("not-a-date"))
    }

    @Test
    fun `cleans template metadata and writes custom author dates and company`() {
        val wb = XSSFWorkbook()
        try {
            wb.properties.coreProperties.creator = "Old Template Author"
            wb.properties.extendedProperties.underlyingProperties.application = "Apache POI"
            wb.properties.customProperties.addProperty("old_prop", "legacy")

            val metaCfg = ExcelMetadataConfig(
                cleanMetadata = true,
                author = "张三",
                lastModifiedBy = "李四",
                createdAt = "2026-05-01 09:00",
                modifiedAt = "2026-05-02 15:30",
                title = "浮游动物监测数据",
                subject = "生态调查",
                keywords = "浮游动物,湿重",
                description = "已清理元数据",
                company = "水生态实验室",
            )
            applyWorkbookMetadata(
                wb,
                metaCfg,
                LibraryMeta(
                    taxonomyVersion = 1,
                    taxonomyCustomCount = 0,
                    taxonomyUpdatedAt = null,
                    wetWeightVersion = 1,
                    wetWeightCustomCount = 0,
                    wetWeightUpdatedAt = null,
                    aliasCount = 0,
                    aliasUpdatedAt = null,
                ),
            )

            val core = wb.properties.coreProperties
            val ext = wb.properties.extendedProperties.underlyingProperties
            assertEquals("张三", core.creator)
            assertEquals("李四", core.lastModifiedByUser)
            assertEquals("浮游动物监测数据", core.title)
            assertEquals("生态调查", core.subject)
            assertEquals("浮游动物,湿重", core.keywords)
            assertEquals("已清理元数据", core.description)
            assertNotNull(core.created)
            assertNotNull(core.modified)
            assertEquals("", ext.application)
            assertEquals("水生态实验室", ext.company)
            assertEquals(0, wb.properties.customProperties.underlyingProperties.sizeOfPropertyArray())
        } finally {
            wb.close()
        }
    }

    @Test
    fun `exports wet weight workbook with dataset and library sheets`() {
        val wb = XSSFWorkbook()
        try {
            val libRows = listOf(
                WetWeightExportRow("萼花臂尾轮虫", "Brachionus calyciflorus", 0.002, "轮虫类", "臂尾轮科", "内置库"),
            )
            fillWetWeightWorkbook(wb, sampleDataset(), libRows, formatted = true)
            assertEquals(2, wb.numberOfSheets)
            assertEquals("数据集平均湿重", wb.getSheetName(0))
            assertEquals("湿重库参考清单", wb.getSheetName(1))

            val sheet1 = wb.getSheetAt(0)
            assertEquals("平均湿重(mg/个)", sheet1.getRow(0).getCell(8).stringCellValue)
            assertEquals(2, sheet1.lastRowNum)
        } finally {
            wb.close()
        }
    }

    @Test
    fun `unformatted table1 has zero merged regions and flat data rows`() {
        val wb = XSSFWorkbook()
        try {
            fillUnformattedTable1Workbook(wb, sampleDataset())
            assertEquals(4, wb.numberOfSheets)
            val countSheet = wb.getSheet("浮游动物计数")
            assertNotNull(countSheet)
            assertEquals(0, countSheet.numMergedRegions)
            assertEquals("物种中文名", countSheet.getRow(0).getCell(5).stringCellValue)
            assertTrue(countSheet.lastRowNum >= 4)
        } finally {
            wb.close()
        }
    }
}
