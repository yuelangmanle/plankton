package com.plankton.one102.domain

import com.plankton.one102.data.api.buildDatasetComparePrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiCenterUpgradeTest {

    @Test
    fun insecurePlainHttpDetectionDistinguishesLocalhostAndPublic() {
        assertTrue(isInsecurePlainHttpUrl("http://api.example.com/v1"))
        assertFalse(isInsecurePlainHttpUrl("https://api.example.com/v1"))
        assertFalse(isInsecurePlainHttpUrl("http://localhost:11434/v1"))
    }

    @Test
    fun apiConnectionPreservesCustomAdvancedParamsInConfig() {
        val conn = ApiConnection(
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            selectedModel = "deepseek-reasoner",
            maxTokensOverride = 32768,
            temperature = 0.2,
            timeoutSec = 360,
        )
        val cfg = conn.toConfig()
        assertEquals(32768, cfg.maxTokensOverride)
        assertEquals(0.2, cfg.temperature, 1e-6)
        assertEquals(360, cfg.timeoutSec)
    }

    @Test
    fun datasetComparePromptIncludesBothBatchesAndSpeciesTurnover() {
        val p1 = Point(id = "p1", label = "SS1", vConcMl = 45.0, vOrigL = 20.0)
        val a = Dataset(
            id = "a",
            titlePrefix = "2026上半年",
            createdAt = "2026-06-01T00:00:00Z",
            updatedAt = "2026-06-01T00:00:00Z",
            points = listOf(p1),
            species = listOf(
                Species(id = "s1", nameCn = "萼花臂尾轮虫", taxonomy = Taxonomy(lvl1 = "轮虫类"), avgWetWeightMg = 0.002, countsByPointId = mapOf("p1" to 10)),
            ),
        )
        val b = Dataset(
            id = "b",
            titlePrefix = "2026下半年",
            createdAt = "2026-12-01T00:00:00Z",
            updatedAt = "2026-12-01T00:00:00Z",
            points = listOf(p1),
            species = listOf(
                Species(id = "s2", nameCn = "长额象鼻溞", taxonomy = Taxonomy(lvl1 = "枝角类"), avgWetWeightMg = 0.02, countsByPointId = mapOf("p1" to 8)),
            ),
        )
        val prompt = buildDatasetComparePrompt(a, b)
        assertTrue(prompt.contains("2026上半年"))
        assertTrue(prompt.contains("2026下半年"))
        assertTrue(prompt.contains("萼花臂尾轮虫"))
        assertTrue(prompt.contains("长额象鼻溞"))
    }
}
