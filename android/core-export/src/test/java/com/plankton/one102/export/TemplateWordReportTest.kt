package com.plankton.one102.export

import com.plankton.one102.domain.Point
import com.plankton.one102.domain.SampleDatasetFactory
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.newId
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class TemplateWordReportTest {

    @Test
    fun generatesFiveStandardTablesAndContinuationTablesWhenOverLimit() {
        val demo5 = SampleDatasetFactory.createDemoReservoirDataset()
        val bytes5 = TemplateWordReportExporter.export(
            dataset = demo5,
            config = TemplateWordReportConfig(
                sectionCode = "3.1.4",
                tablePrefix = "3.1.",
                startTableIndex = 11,
                maxPointsPerTable = 6,
            ),
        )
        XWPFDocument(ByteArrayInputStream(bytes5)).use { doc ->
            assertEquals(5, doc.tables.size)
            val allText = doc.paragraphs.joinToString("\n") { it.text }
            assertTrue(allText.contains("3.1.4 水生生物资源现状调查"))
            assertFalse(allText.contains("（续）"))
        }

        val extraPoints = (6..10).map { i -> Point(id = newId(), label = "SST$i", vConcMl = 30.0, vOrigL = 10.0) }
        val demo10 = demo5.copy(
            points = demo5.points + extraPoints,
            species = demo5.species.map { sp: Species ->
                sp.copy(countsByPointId = sp.countsByPointId + extraPoints.associate { it.id to 4 })
            },
        )
        val bytes10 = TemplateWordReportExporter.export(
            dataset = demo10,
            config = TemplateWordReportConfig(
                sectionCode = "4.2.1",
                tablePrefix = "4.2.",
                startTableIndex = 1,
                maxPointsPerTable = 6,
            ),
        )
        XWPFDocument(ByteArrayInputStream(bytes10)).use { doc ->
            assertEquals(10, doc.tables.size)
            val allText = doc.paragraphs.joinToString("\n") { it.text }
            assertTrue(allText.contains("表 4.2.1（续） 浮游动物定性分析结果"))
            assertTrue(allText.contains("表 4.2.5（续） 浮游动物多样性指数"))
        }
    }
}
