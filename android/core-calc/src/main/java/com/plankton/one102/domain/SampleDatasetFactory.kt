package com.plankton.one102.domain

/**
 * 一键示范水库数据集：5 个采样点 × 12 个典型四大类物种，含完整浓缩/原水体积与湿重，
 * 便于新用户或测试人员 10 秒体验表格导出、科研图表工作室与 Word 报告生成。
 */
object SampleDatasetFactory {
    fun createDemoReservoirDataset(): Dataset {
        val now = nowIso()
        val p1 = Point(id = newId(), label = "SST1", vConcMl = 30.0, vOrigL = 10.0, envNote = "库尾")
        val p2 = Point(id = newId(), label = "SST2", vConcMl = 30.0, vOrigL = 10.0, envNote = "库区中段")
        val p3 = Point(id = newId(), label = "SST3", vConcMl = 30.0, vOrigL = 10.0, envNote = "坝址施工段")
        val p4 = Point(id = newId(), label = "SST4", vConcMl = 30.0, vOrigL = 10.0, envNote = "坝下静水区")
        val p5 = Point(id = newId(), label = "SST5", vConcMl = 30.0, vOrigL = 10.0, envNote = "坝下河段")
        val points = listOf(p1, p2, p3, p4, p5)

        fun sp(name: String, latin: String, lvl1: String, wet: Double, c1: Int, c2: Int, c3: Int, c4: Int, c5: Int): Species =
            Species(
                id = newId(),
                nameCn = name,
                nameLatin = latin,
                taxonomy = Taxonomy(lvl1 = lvl1),
                avgWetWeightMg = wet,
                countsByPointId = linkedMapOf(
                    p1.id to c1,
                    p2.id to c2,
                    p3.id to c3,
                    p4.id to c4,
                    p5.id to c5,
                ),
            )

        val species = listOf(
            sp("湖沼砂壳虫", "Difflugia limnetica", "原生动物", 0.0001, 4, 5, 3, 4, 3),
            sp("淡水麻铃虫", "Tintinnopsis fluviatile", "原生动物", 0.00005, 10, 26, 9, 4, 5),
            sp("似铃壳虫", "Tintinnopsis sp.", "原生动物", 0.00005, 5, 9, 4, 3, 3),
            sp("螺形龟甲轮虫", "Keratella cochlearis", "轮虫类", 0.0006, 13, 26, 6, 8, 10),
            sp("针簇多肢轮虫", "Polyarthra trigla", "轮虫类", 0.001, 11, 20, 5, 7, 9),
            sp("矩形龟甲轮虫", "Keratella quadrata", "轮虫类", 0.0006, 2, 2, 0, 0, 2),
            sp("角突臂尾轮虫", "Brachionus angularis", "轮虫类", 0.0015, 2, 7, 0, 0, 0),
            sp("钩足平直溞", "Pleuroxus hamulatus", "枝角类", 0.006, 0, 2, 0, 3, 4),
            sp("长额象鼻溞", "Bosmina longirostris", "枝角类", 0.005, 2, 0, 0, 3, 4),
            sp("无节幼体", "Nauplii", "桡足类", 0.0025, 0, 5, 4, 6, 7),
            sp("广布中剑水蚤", "Mesocyclops leuckarti", "桡足类", 0.015, 2, 3, 0, 3, 3),
            sp("汤匙华哲水蚤", "Sinocalanus dorrii", "桡足类", 0.018, 1, 0, 0, 2, 2),
        )

        return Dataset(
            id = newId(),
            titlePrefix = "示范水库 2026年秋季",
            createdAt = now,
            updatedAt = now,
            points = points,
            species = species,
            countFrameVolumeMl = 1.3,
        )
    }
}
