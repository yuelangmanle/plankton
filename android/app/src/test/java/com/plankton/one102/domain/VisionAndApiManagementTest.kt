package com.plankton.one102.domain

import com.plankton.one102.ui.screens.isVisionModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionAndApiManagementTest {
    @Test
    fun `modern multimodal models are suggested vision and never locked out`() {
        val modernModels = listOf(
            "gpt-5",
            "gpt-4.1",
            "claude-4-sonnet",
            "qwen3-235b",
            "glm-4.5",
            "kimi-k2",
            "doubao-1.5-pro",
            "custom-my-model-2026",
        )
        for (model in modernModels) {
            assertTrue("Model $model should not be blocked for image import", isVisionModel(model))
        }
        assertTrue(ApiCapability.Vision in suggestedCapabilities("gpt-5"))
        assertTrue(ApiCapability.Vision in suggestedCapabilities("qwen3-max"))
        assertTrue(ApiCapability.Vision in suggestedCapabilities("claude-4-sonnet"))
        assertFalse(isVisionModel("text-embedding-3-large"))
        assertFalse(isVisionModel("whisper-1"))
    }

    @Test
    fun `deleting all connections clears ghost legacy api slots`() {
        val settings = Settings(
            api1 = ApiConfig(name = "旧服务", baseUrl = "https://old.example/v1", model = "old-model"),
            apiConnections = emptyList(),
            apiRoutes = listOf(ApiRoute(task = ApiTaskType.Chat)),
        )
        val synced = settings.syncedLegacyApiSlots()
        assertEquals("", synced.api1.baseUrl)
        assertEquals("", synced.api2.baseUrl)
        assertEquals("", synced.imageApi.baseUrl)
    }
}
