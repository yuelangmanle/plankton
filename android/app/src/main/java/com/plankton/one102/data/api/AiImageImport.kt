package com.plankton.one102.data.api

import com.plankton.one102.data.AppJson
import com.plankton.one102.domain.parseIntSmart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class AiImageSpeciesRow(
    val name: String,
    val countExpr: String? = null,
    val count: Int? = null,
    val confidence: Double? = null,
    val rawLine: String? = null,
)

@Serializable
data class AiImagePoint(
    val label: String,
    val species: List<AiImageSpeciesRow> = emptyList(),
)

@Serializable
data class AiImageImport(
    val points: List<AiImagePoint> = emptyList(),
    val notes: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

fun buildImageImportPrompt(strictJsonOnly: Boolean = false, detailMode: Boolean = false): String {
    return """
        你是“浮游动物一体化”应用的高精度图片识别助手（支持手写记录纸、实验台计数表、打印表格与屏幕截图）。
        目标：从图片中**完整、无遗漏**地识别所有采样点、物种名称与计数（包括手写“正”字划记或“1+1+2”累加表达）。

        场景规则（务必遵守）：
        1) 兼容三种常见图像场景：
           - **手写分块版式**：一张纸上有多个采样点，每个点位以点位名开头（如 SS1、LS1、J4、1-0.3），下方列出物种与计数；
           - **表格矩阵版式**：行=物种（左侧可能有原生动物/轮虫/枝角/桡足大类列，请忽略纯大类标题行与合计行），列=各个采样点（如 SS1~SS6），单元格为数字或“+”（“+”记为 1，空白或 0 跳过）；
           - **显微镜镜检视野图**：若图片为显微镜下的浮游动物实物形态图而非计数表，请将视野内可见个体按点位 `"镜检视野"` 输出初步形态归类（大类/属名 + 可见个体数），并在 `notes` 中详细描述形态鉴别要点与人工复核提示，绝不编造不存在的表格数据。
        2) 只做**忠实抄写或形态客观描述**，不要凭空编造未出现的物种。
        3) countExpr 保留原始表达（例如 "1+1+2"、"正一"），count 为换算加总后的整数；若确实无法辨认，count 置 null 并在 warnings 说明。
        4) 被明显涂改、划掉、打叉作废的条目不要导入到 points，仅在 warnings 中注明。
        5) 必须识别图片中的**全部采样点与全部物种行**，不要因为篇幅长而中途省略。
        6) 每条物种可附 rawLine（原始抄写），方便人工复核。

        输出格式（最后一行严格以 FINAL_IMAGE_JSON: 开头，不要使用 markdown 代码块）：
        FINAL_IMAGE_JSON: {"points":[{"label":"SS1","species":[{"name":"萼花臂尾轮虫","countExpr":"1+1","count":2,"confidence":0.92,"rawLine":"萼花臂尾轮虫 1+1"}]}],"notes":[],"warnings":[]}

        ${if (detailMode) "补充要求：逐行、逐列完整抄写，不要合并或省略任何一行；看不清的字也请保留原样写入 rawLine 并在 warnings 提示。" else ""}
        ${if (strictJsonOnly) "只输出 FINAL_IMAGE_JSON: {...} 这一行，不要输出其它任何文字。" else ""}
    """.trimIndent()
}

fun extractFinalImageJson(text: String): String? {
    val candidates = extractAllJsonPayloads(text, "FINAL_IMAGE_JSON")
    if (candidates.isEmpty()) return null
    return candidates.firstOrNull { hasPointsPayload(it) } ?: candidates.first()
}

private fun hasPointsPayload(json: String): Boolean {
    val root = runCatching { AppJson.parseToJsonElement(json).jsonObject }.getOrNull() ?: return false
    return root.containsKey("points")
}

fun parseAiImageImport(json: String): AiImageImport? {
    val strict = runCatching { AppJson.decodeFromString(AiImageImport.serializer(), json) }.getOrNull()
    if (strict != null) return strict
    return runCatching { parseAiImageImportLenient(json) }.getOrNull()
}

private fun parseAiImageImportLenient(json: String): AiImageImport {
    val root = AppJson.parseToJsonElement(json).jsonObject
    val points = root["points"].toArray().mapNotNull { parsePoint(it) }
    val notes = root["notes"].toArray().mapNotNull { it.toStringValue() }
    val warnings = root["warnings"].toArray().mapNotNull { it.toStringValue() }
    return AiImageImport(points = points, notes = notes, warnings = warnings)
}

private fun parsePoint(el: JsonElement): AiImagePoint? {
    val obj = el.toObject() ?: return null
    val label = obj["label"].toStringValue()
        ?: obj["point"].toStringValue()
        ?: obj["point_name"].toStringValue()
        ?: obj["pointName"].toStringValue()
        ?: obj["name"].toStringValue()
        ?: return null
    val speciesArray = obj["species"]
        ?: obj["items"]
        ?: obj["rows"]
        ?: obj["list"]
    val species = speciesArray.toArray().mapNotNull { parseSpecies(it) }
    return AiImagePoint(label = label, species = species)
}

private fun parseSpecies(el: JsonElement): AiImageSpeciesRow? {
    val obj = el.toObject()
    if (obj == null) {
        val raw = el.toStringValue() ?: return null
        val (name, expr) = splitNameAndCount(raw)
        val count = parseCountExpr(expr) ?: expr?.toIntOrNull()
        return AiImageSpeciesRow(
            name = name,
            countExpr = expr,
            count = count,
            rawLine = raw,
        )
    }
    val name = obj["name"].toStringValue()
        ?: obj["species"].toStringValue()
        ?: obj["species_name"].toStringValue()
        ?: obj["speciesName"].toStringValue()
        ?: obj["nameCn"].toStringValue()
        ?: obj["item"].toStringValue()
        ?: return null
    val countExpr = obj["countExpr"].toStringValue()
        ?: obj["count_expr"].toStringValue()
        ?: obj["expr"].toStringValue()
        ?: obj["countExpression"].toStringValue()
    var count = obj["count"].toIntValue()
        ?: obj["n"].toIntValue()
        ?: obj["num"].toIntValue()
        ?: obj["value"].toIntValue()
    if (count == null && countExpr != null) {
        count = parseCountExpr(countExpr)
    }
    val confidence = obj["confidence"].toDoubleValue()
    val rawLine = obj["rawLine"].toStringValue() ?: obj["raw"].toStringValue()
    return AiImageSpeciesRow(
        name = name,
        countExpr = countExpr,
        count = count,
        confidence = confidence,
        rawLine = rawLine,
    )
}

private fun parseCountExpr(expr: String?): Int? {
    val text = expr?.trim()
        ?.replace("＋", "+")
        ?.replace("加", "+")
        ?.replace(" ", "")
        .orEmpty()
    if (text.isBlank()) return null
    val parts = text.split("+").filter { it.isNotBlank() }
    if (parts.isEmpty()) return null
    var sum = 0
    for (p in parts) {
        val token = p.trim()
        if (token.isEmpty()) return null
        val hasNumeric = token.any { it.isDigit() || "一二三四五六七八九十百千两零".contains(it) }
        if (!hasNumeric) return null
        val n = token.toIntOrNull() ?: parseIntSmart(token)
        if (n < 0) return null
        sum += n
    }
    return sum
}

private fun splitNameAndCount(raw: String): Pair<String, String?> {
    val text = raw.trim()
    if (text.isBlank()) return "" to null
    val match = Regex("""(.+?)[\\s\\|｜]+([0-9一二三四五六七八九十百千两零＋+加]{1,12})\\s*$""").find(text)
    return if (match != null) {
        match.groupValues[1].trim() to match.groupValues[2].trim()
    } else {
        text to null
    }
}

private fun JsonElement?.toObject(): JsonObject? = this as? JsonObject

private fun JsonElement?.toArray(): List<JsonElement> {
    return (this as? JsonArray)?.toList() ?: emptyList()
}

private fun JsonElement?.toStringValue(): String? {
    val p = this?.jsonPrimitive ?: return null
    val raw = p.content.trim()
    if (raw.isBlank() || raw.equals("null", ignoreCase = true)) return null
    return raw
}

private fun JsonElement?.toIntValue(): Int? {
    val p = this?.jsonPrimitive ?: return null
    val raw = p.content.trim()
    if (raw.isBlank() || raw.equals("null", ignoreCase = true)) return null
    return p.intOrNull ?: raw.toDoubleOrNull()?.toInt()
}

private fun JsonElement?.toDoubleValue(): Double? {
    val p = this?.jsonPrimitive ?: return null
    val raw = p.content.trim()
    if (raw.isBlank() || raw.equals("null", ignoreCase = true)) return null
    return p.doubleOrNull ?: raw.toDoubleOrNull()
}
