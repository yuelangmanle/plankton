package com.plankton.one102.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V8FeaturesTest {

    @Test
    fun wetWeightCalculatorComputesGeometricAndPowerModels() {
        // 直径 100 μm 球体：V = pi/6 * 1e6 μm^3 ≈ 523598.77 μm^3 -> 0.0005236 mg
        val sphere = calculateWetWeightMg(WetWeightModel.Sphere, length = 100.0)
        assertNotNull(sphere)
        assertEquals(0.0005236, sphere!!, 1e-6)

        // 椭球体 L=200, W=100 μm：V = pi/6 * 200 * 10000 = 1.0472e6 μm^3 -> 0.0010472 mg
        val ellipsoid = calculateWetWeightMg(WetWeightModel.Ellipsoid, length = 200.0, width = 100.0)
        assertNotNull(ellipsoid)
        assertEquals(0.0010472, ellipsoid!!, 1e-6)

        // 枝角类 1.0 mm -> 0.052 mg
        val cladocera = calculateWetWeightMg(WetWeightModel.CladoceraPower, length = 1.0)
        assertEquals(0.052, cladocera!!, 1e-6)
    }

    @Test
    fun customCountFrameVolumeScalesDensityAccurately() {
        val p1 = Point(id = "p1", label = "SS1", vConcMl = 40.0, vOrigL = 20.0)
        val sp = Species(id = "s1", nameCn = "萼花臂尾轮虫", taxonomy = Taxonomy(lvl1 = "轮虫类"), countsByPointId = mapOf("p1" to 10))
        val dsDefault = Dataset(id = "d1", createdAt = "", updatedAt = "", points = listOf(p1), species = listOf(sp), countFrameVolumeMl = 1.3)
        val dsOneMl = dsDefault.copy(countFrameVolumeMl = 1.0)

        val dDefault = calcDataset(dsDefault).perSpeciesByPoint["s1"]!!["p1"]!!.density!!
        val dOneMl = calcDataset(dsOneMl).perSpeciesByPoint["s1"]!!["p1"]!!.density!!
        assertEquals((10.0 / 1.3) * 2.0, dDefault, 1e-6)
        assertEquals(20.0, dOneMl, 1e-6)
    }

    @Test
    fun dataQualityFlagsSmallSampleAndOutlierSpike() {
        val p1 = Point(id = "p1", label = "SS1", vConcMl = 40.0, vOrigL = 20.0)
        val p2 = Point(id = "p2", label = "SS2", vConcMl = 40.0, vOrigL = 20.0)
        val p3 = Point(id = "p3", label = "SS3", vConcMl = 40.0, vOrigL = 20.0)
        val sp = Species(
            id = "s1",
            nameCn = "萼花臂尾轮虫",
            taxonomy = Taxonomy(lvl1 = "轮虫类"),
            avgWetWeightMg = 0.002,
            countsByPointId = mapOf("p1" to 2, "p2" to 2, "p3" to 50),
        )
        val ds = Dataset(id = "d1", createdAt = "", updatedAt = "", points = listOf(p1, p2, p3), species = listOf(sp))
        val issues = validateDataset(ds)
        assertTrue("应检测出单点计数异常高值", issues.any { it.title.contains("单点计数异常高值") })
        assertTrue("应检测出点位样本量偏小", issues.any { it.title.contains("样本量偏小") })
    }
}
