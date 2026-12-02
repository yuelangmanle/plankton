package com.plankton.one102.export

import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.Point
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.Taxonomy
import org.junit.Assert.assertTrue
import org.junit.Test

class ScientificChartSvgTest {

    @Test
    fun allSixChartTypesRenderValidVectorSvg() {
        val p1 = Point(id = "p1", label = "SS1", vConcMl = 45.0, vOrigL = 20.0)
        val p2 = Point(id = "p2", label = "SS2", vConcMl = 50.0, vOrigL = 20.0)
        val ds = Dataset(
            id = "d1",
            titlePrefix = "测试水库",
            createdAt = "",
            updatedAt = "",
            points = listOf(p1, p2),
            species = listOf(
                Species(id = "s1", nameCn = "萼花臂尾轮虫", taxonomy = Taxonomy(lvl1 = "轮虫类"), avgWetWeightMg = 0.002, countsByPointId = mapOf("p1" to 20, "p2" to 12)),
                Species(id = "s2", nameCn = "长额象鼻溞", taxonomy = Taxonomy(lvl1 = "枝角类"), avgWetWeightMg = 0.02, countsByPointId = mapOf("p1" to 5, "p2" to 15)),
            ),
        )

        for (type in ScientificChartType.entries) {
            val svg = ScientificChartExporter.renderSvg(ds, type)
            assertTrue("${type.name} 应以 <svg 开头", svg.contains("<svg "))
            assertTrue("${type.name} 应包含标题", svg.contains(type.title))
            assertTrue("${type.name} 应正常闭合 </svg>", svg.trimEnd().endsWith("</svg>"))
        }
    }
}
