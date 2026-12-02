package com.plankton.one102.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchCountCommandsUpgradeTest {

    @Test
    fun parseShorthandAndPointContextInheritance() {
        val text = """
            SS1: 萼花臂尾轮虫 12, 针簇多肢轮虫：5个
            长额象鼻溞=8
            [SS2]
            萼花臂尾轮虫 3
            SS3 广布中剑水蚤 7
            汤匙华哲水蚤 4 SS3
        """.trimIndent()

        val result = parseBatchCountCommands(text)
        assertTrue("不应有解析错误: ${result.errors}", result.errors.isEmpty())
        assertEquals(6, result.commands.size)

        val c0 = result.commands[0] as BatchCountCommand.SetCount
        assertEquals("SS1", c0.pointToken)
        assertEquals("萼花臂尾轮虫", c0.speciesToken)
        assertEquals(12, c0.value)

        val c1 = result.commands[1] as BatchCountCommand.SetCount
        assertEquals("SS1", c1.pointToken)
        assertEquals("针簇多肢轮虫", c1.speciesToken)
        assertEquals(5, c1.value)

        val c2 = result.commands[2] as BatchCountCommand.SetCount
        assertEquals("SS1", c2.pointToken)
        assertEquals("长额象鼻溞", c2.speciesToken)
        assertEquals(8, c2.value)

        val c3 = result.commands[3] as BatchCountCommand.SetCount
        assertEquals("SS2", c3.pointToken)
        assertEquals("萼花臂尾轮虫", c3.speciesToken)
        assertEquals(3, c3.value)

        val c4 = result.commands[4] as BatchCountCommand.SetCount
        assertEquals("SS3", c4.pointToken)
        assertEquals("广布中剑水蚤", c4.speciesToken)
        assertEquals(7, c4.value)

        val c5 = result.commands[5] as BatchCountCommand.SetCount
        assertEquals("SS3", c5.pointToken)
        assertEquals("汤匙华哲水蚤", c5.speciesToken)
        assertEquals(4, c5.value)
    }

    @Test
    fun parseDeltaClearAddPointAndVolumes() {
        val text = """
            新增点位 S4 浓缩体积 45 原水体积 20
            S1 浓缩体积改为 50ml 原水体积改为 15L
            萼花臂尾轮虫 +3
            针簇多肢轮虫 -2
            长额象鼻溞 清零
            把S1的萼花臂尾轮虫调成俩个
        """.trimIndent()

        val result = parseBatchCountCommands(text)
        assertTrue("不应有解析错误: ${result.errors}", result.errors.isEmpty())
        assertEquals(6, result.commands.size)

        val addPt = result.commands[0] as BatchCountCommand.AddPoint
        assertEquals("S4", addPt.pointToken)
        assertEquals(45.0, addPt.vc!!, 0.001)
        assertEquals(20.0, addPt.vo!!, 0.001)

        val updVol = result.commands[1] as BatchCountCommand.UpdatePointVolume
        assertEquals("S1", updVol.pointToken)
        assertEquals(50.0, updVol.vc!!, 0.001)
        assertEquals(15.0, updVol.vo!!, 0.001)

        val plus = result.commands[2] as BatchCountCommand.DeltaCount
        assertEquals("S1", plus.pointToken)
        assertEquals("萼花臂尾轮虫", plus.speciesToken)
        assertEquals(3, plus.delta)

        val minus = result.commands[3] as BatchCountCommand.DeltaCount
        assertEquals("针簇多肢轮虫", minus.speciesToken)
        assertEquals(-2, minus.delta)

        val zero = result.commands[4] as BatchCountCommand.SetCount
        assertEquals("长额象鼻溞", zero.speciesToken)
        assertEquals(0, zero.value)

        val cnTwo = result.commands[5] as BatchCountCommand.SetCount
        assertEquals("S1", cnTwo.pointToken)
        assertEquals("萼花臂尾轮虫", cnTwo.speciesToken)
        assertEquals(2, cnTwo.value)
    }
}
