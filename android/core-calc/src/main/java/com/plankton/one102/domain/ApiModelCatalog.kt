package com.plankton.one102.domain

/**
 * Turns a provider-returned model list into a stable, explainable default.  This deliberately
 * has no provider-specific model catalogue: providers retire names independently.
 */
fun stableModelIds(modelIds: List<String>): List<String> = modelIds
    .asSequence()
    .map(String::trim)
    .filter(String::isNotBlank)
    .distinctBy(String::lowercase)
    .sortedWith(compareBy<String> { modelPriority(it) }.thenBy(String::lowercase))
    .toList()

fun recommendedModel(modelIds: List<String>, currentSelection: String): String? {
    val models = stableModelIds(modelIds)
    val current = currentSelection.trim()
    models.firstOrNull { it.equals(current, ignoreCase = true) }?.let { return it }

    val chatCandidates = models.filterNot(::isSpecialPurposeModel)
    return chatCandidates.firstOrNull() ?: models.firstOrNull()
}

/**
 * Offers capability hints from provider-returned model identifiers. Modern frontier and open
 * multimodal models frequently support vision without putting "vl" or "vision" in their IDs, so
 * hints are advisory only and never lock a model out of image recognition.
 */
fun suggestedCapabilities(modelId: String): Set<ApiCapability> {
    val value = modelId.trim().lowercase()
    if (value.isBlank() || isSpecialPurposeModel(value)) return emptySet()

    return buildSet {
        add(ApiCapability.Text)
        add(ApiCapability.StructuredJson)
        val visionHints = listOf(
            "vision", "-vl", "_vl", "vl-", "vl_", "omni", "multimodal", "image",
            "gemini", "gpt-4o", "gpt-4.1", "gpt-4.5", "gpt-5", "o3", "o4",
            "claude-3", "claude-4", "sonnet", "opus", "haiku",
            "qwen2.5", "qwen3", "qvq", "glm-4", "glm-5", "doubao", "kimi", "moonshot",
            "mimo", "llama-4", "llama4", "pixtral", "mistral-small-3", "grok-2", "grok-3", "grok-4",
            "internvl", "minicpm", "llava", "step-1v", "step-2", "yi-vl", "cogvlm",
        )
        if (visionHints.any(value::contains) || Regex("(^|[-_/])vl($|[-_/0-9])").containsMatchIn(value)) {
            add(ApiCapability.Vision)
        }
        if (listOf("long", "context", "128k", "200k", "256k", "1m", "gemini", "claude", "kimi", "qwen").any(value::contains)) {
            add(ApiCapability.LongContext)
        }
    }
}

fun isLikelyNonChatModel(modelId: String): Boolean = isSpecialPurposeModel(modelId)

private fun modelPriority(model: String): Int {
    val value = model.lowercase()
    return when {
        listOf("flash", "mini", "lite", "turbo", "small", "fast").any(value::contains) -> 0
        listOf("latest", "chat", "instruct", "assistant").any(value::contains) -> 1
        listOf("pro", "plus", "max", "large", "thinking", "reasoner").any(value::contains) -> 2
        else -> 3
    }
}

private fun isSpecialPurposeModel(model: String): Boolean {
    val value = model.lowercase()
    return listOf(
        "embedding",
        "rerank",
        "moderation",
        "whisper",
        "transcri",
        "speech",
        "tts",
        "audio",
        "dall-e",
        "image-generation",
    ).any(value::contains)
}
