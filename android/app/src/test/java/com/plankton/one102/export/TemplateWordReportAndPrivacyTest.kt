package com.plankton.one102.export

import com.plankton.one102.data.api.PrivacyMaskingSession
import com.plankton.one102.domain.Point
import com.plankton.one102.domain.SampleDatasetFactory
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.Taxonomy
import com.plankton.one102.domain.newId
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class TemplateWordReportAndPrivacyTest {

    @Test
    fun privacyMaskingToggleOnAndOffWorksLosslessly() {
        val base = SampleDatasetFactory.createDemoReservoirDataset()
        val p10 = Point(id = newId(), label = "SST10", vConcMl = 30.0, vOrigL = 10.0)
        val ds = base.copy(titlePrefix = "东源水库2026", points = base.points + p10)

        val off = PrivacyMaskingSession.build(enabled = false, dataset = ds, extraSensitiveTerms = listOf("萍乡市上栗县"))
        val raw = "本次调查东源水库2026（萍乡市上栗县），SST1 与 SST10 密度最高。"
        assertEquals(raw, off.mask(raw))
        assertEquals(raw, off.unmask(raw))

        val on = PrivacyMaskingSession.build(enabled = true, dataset = ds, extraSensitiveTerms = listOf("萍乡市上栗县"))
        val masked = on.mask(raw)
        assertFalse(masked.contains("东源水库2026"))
        assertFalse(masked.contains("萍乡市上栗县"))
        assertFalse(masked.contains("SST10"))
        assertFalse(masked.contains("SST1"))
        assertEquals(raw, on.unmask(masked))
    }

    @Test
    fun templateWordReportGenerates5TablesFor5PointsAnd10ContinuationTablesFor10Points() {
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
            assertTrue(allText.contains("表 3.1.11 浮游动物定性分析结果"))
            assertTrue(allText.contains("表 3.1.15 浮游动物多样性指数"))
            assertFalse(allText.contains("（续）"))
        }

        // 10 个点位，单表最多 6 个 -> 5 组表 × 2 段（主表 + 续表）= 10 张表
        val extraPoints = (6..10).map { i -> Point(id = newId(), label = "SST$i", vConcMl = 30.0, vOrigL = 10.0) }
        val allPoints = demo5.points + extraPoints
        val expandedSpecies = demo5.species.map { sp: Species ->
            val extraCounts = extraPoints.associate { it.id to 5 }
            sp.copy(countsByPointId = sp.countsByPointId + extraCounts)
        }
        val demo10 = demo5.copy(points = allPoints, species = expandedSpecies)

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
            assertTrue(allText.contains("4.2.1 水生生物资源现状调查"))
            assertTrue(allText.contains("表 4.2.1 浮游动物定性分析结果"))
            assertTrue(allText.contains("表 4.2.1（续） 浮游动物定性分析结果"))
            assertTrue(allText.contains("表 4.2.5（续） 浮游动物多样性指数"))
        }
    }

    @Test
    fun allPalettesRenderValidSvg() {
        val ds = SampleDatasetFactory.createDemoReservoirDataset()
        for (pal in ChartColorPalette.entries) {
            val svg = ScientificChartExporter.renderSvg(ds, ScientificChartType.DensityStacked, palette = pal)
            assertTrue(svg.contains("<svg"))
            assertTrue(svg.contains(pal.groupHex.first()))
        }
    }
}
