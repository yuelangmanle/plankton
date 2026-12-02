package com.plankton.one102.data.api

import com.plankton.one102.domain.Dataset

/**
 * 可开关的隐私脱敏网关：
 * - 开启时：将项目/水体标题、采样点名称、补充背景中的地名/单位词替换为可逆占位符后再发给云端 AI；
 *   收到回复后再无损还原为原始名称。
 * - 关闭时：原样透传，不做任何替换。
 */
class PrivacyMaskingSession(
    val enabled: Boolean,
    private val forwardPairs: List<Pair<String, String>>,
    private val reversePairs: List<Pair<String, String>>,
) {
    val maskedItemCount: Int get() = if (enabled) forwardPairs.size else 0

    fun mask(input: String): String {
        if (!enabled || input.isEmpty() || forwardPairs.isEmpty()) return input
        var out = input
        for ((raw, token) in forwardPairs) {
            if (raw.isNotBlank()) out = out.replace(raw, token)
        }
        return out
    }

    fun unmask(input: String): String {
        if (!enabled || input.isEmpty() || reversePairs.isEmpty()) return input
        var out = input
        for ((token, raw) in reversePairs) {
            if (token.isNotBlank()) out = out.replace(token, raw)
        }
        return out
    }

    companion object {
        fun build(
            enabled: Boolean,
            dataset: Dataset,
            extraSensitiveTerms: List<String> = emptyList(),
        ): PrivacyMaskingSession {
            if (!enabled) return PrivacyMaskingSession(false, emptyList(), emptyList())

            val rawToToken = LinkedHashMap<String, String>()
            val title = dataset.titlePrefix.trim()
            if (title.length >= 2) {
                rawToToken[title] = "水体A"
            }

            dataset.points.forEachIndexed { idx, p ->
                val lbl = p.label.trim()
                if (lbl.isNotBlank() && !rawToToken.containsKey(lbl)) {
                    rawToToken[lbl] = "PT${idx + 1}"
                }
                val site = p.site?.trim().orEmpty()
                if (site.length >= 2 && !rawToToken.containsKey(site)) {
                    rawToToken[site] = "SITE${idx + 1}"
                }
            }

            var extraIdx = 1
            for (term in extraSensitiveTerms) {
                val clean = term.trim()
                if (clean.length >= 2 && !rawToToken.containsKey(clean)) {
                    rawToToken[clean] = "区域$extraIdx"
                    extraIdx += 1
                }
            }

            // 按原文长度降序替换，防止短词（如 SST1）误替换长词（如 SST10）
            val forward = rawToToken.entries
                .sortedByDescending { it.key.length }
                .map { it.key to it.value }
            val reverse = rawToToken.entries
                .sortedByDescending { it.value.length }
                .map { it.value to it.key }

            return PrivacyMaskingSession(
                enabled = true,
                forwardPairs = forward,
                reversePairs = reverse,
            )
        }
    }
}
