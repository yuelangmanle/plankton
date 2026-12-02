package com.plankton.one102.importer

import android.content.ContentResolver
import android.net.Uri
import com.plankton.one102.data.AppJson
import com.plankton.one102.data.api.ApiTaskExecutor
import com.plankton.one102.domain.ApiInvocationRecord
import com.plankton.one102.domain.ApiRouteMode
import com.plankton.one102.domain.ApiTaskType
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.Point
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.StratificationConfig
import com.plankton.one102.domain.Taxonomy
import com.plankton.one102.domain.newId
import com.plankton.one102.domain.normalizeLvl1Name
import com.plankton.one102.domain.nowIso
import com.plankton.one102.domain.resolveSiteAndDepthForPoint
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.roundToInt

/**
 * 构建发送给 2026 年末大上下文云端大模型的清洗提示词，支持任意不规范宽表、长表、表1/表2、无体积文件。
 */
internal fun buildAiCleaningPrompt(preview: ExtractedFilePreview, defaultVOrigL: Double): String {
    return buildString {
        appendLine("你是浮游动物生态调查数据清洗专家。请将下面的表格或文本内容完整清洗并转换为标准 JSON 数据集。")
        appendLine("重要规则：")
        appendLine("1) 只输出合法 JSON，不要输出多余说明。")
        appendLine("2) 注意输入中每行采用“R行号: 列字母=值 | 列字母=值”格式，请严格按列字母对齐！例如 R3 里的 G=SS1, H=SS2 就是采样点列，R4 里的 G=45, H=45（如果左侧无物种名）是浓缩体积(mL)，R5 起 F 列是物种名、G/H 列是计数。")
        appendLine("3) 必须提取到具体的“种”（物种中文名）及各采样点计数；大类（原生动物/轮虫类/枝角类/桡足类）写入 lvl1，绝不能把大类当作物种名。若物种名括号内带拉丁学名，拆分为 nameCn 和 nameLatin。")
        appendLine("4) 如果文件包含多个工作表（如计数、密度、生物量、多样性），只提取“计数”工作表（原始个体计数），忽略密度/生物量/多样性计算结果。")
        appendLine("5) 如果文件是流水长表（如：物种 | 数量 | 点位，同一物种多行出现不同点位），请按物种与点位聚合成 points 和 species。")
        appendLine("6) 忽略合计/总计/均值/序号/备注等非物种行与非采样点列。")
        appendLine("7) 如果文件中没有浓缩体积，vConcMl 填 null；没有原水体积，vOrigL 填 $defaultVOrigL。缺失体积绝不影响提取！")
        appendLine("8) 严禁编造原文中不存在的物种或点位；完整输出所有物种，不要省略。")
        appendLine()
        appendLine("输出 JSON 结构示例：")
        appendLine(
            """{"title":"吊钟水库26年下半年","points":[{"label":"SS1","vConcMl":45,"vOrigL":20}],"species":[{"nameCn":"瘤棘砂壳虫","nameLatin":"Difflugia tuberspinifera","lvl1":"原生动物","lvl2":"肉足亚门-根足纲","lvl3":"表壳目","lvl4":"砂壳科","lvl5":"砂壳虫属","avgWetWeightMg":null,"counts":{"SS1":1}}],"warnings":[]}""",
        )
        appendLine()
        appendLine("文件名：${preview.displayName}")
        appendLine("文件内容：")
        appendLine(preview.textContent)
    }
}

private fun JsonElement?.asCleanString(): String {
    if (this == null || this is JsonNull) return ""
    return when (this) {
        is JsonPrimitive -> this.contentOrNull?.trim().orEmpty().takeIf { !it.equals("null", true) }.orEmpty()
        else -> ""
    }
}

private fun JsonElement?.asCleanDouble(): Double? {
    val s = asCleanString().replace(",", "").replace("，", "")
    if (s.isBlank()) return null
    s.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { return it }
    val match = Regex("""[-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?""").find(s) ?: return null
    return match.value.toDoubleOrNull()?.takeIf { it.isFinite() }
}

private fun JsonElement?.asCleanCount(): Int {
    val s = asCleanString()
    if (s == "+" || s == "＋") return 1
    val d = asCleanDouble() ?: return 0
    return d.roundToInt().coerceAtLeast(0)
}

private fun JsonObject.firstOf(vararg keys: String): JsonElement? {
    for (k in keys) {
        this[k]?.let { return it }
    }
    val lowerMap = entries.associate { it.key.lowercase() to it.value }
    for (k in keys) {
        lowerMap[k.lowercase()]?.let { return it }
    }
    return null
}

/**
 * 强容错解析大模型返回的 JSON：
 * 1) 兼容对象 `{points, species}` 以及扁平记录数组 `[{"species":"...","point":"SS1","count":3}]`；
 * 2) 兼容 `null` 字符串、字符串数字、浮点计数、中英文字段别名；
 * 3) 支持截断 JSON 自动抢救。
 */
fun parseAiCleanedDatasetJson(
    rawResponse: String,
    titleHint: String = "",
    defaultVOrigL: Double = 20.0,
): SmartImportResult {
    val warnings = mutableListOf<String>()
    val jsonText = extractFirstJsonContainer(rawResponse) ?: run {
        salvageTruncatedJson(rawResponse)?.also {
            warnings += "AI 输出较长被截断，已自动抢救已生成的完整条目，请核对末尾物种是否齐全"
        }
    } ?: throw IllegalArgumentException("AI 返回内容中未找到可解析的 JSON（原文前 120 字：${rawResponse.trim().take(120)}）")

    val rootElem = runCatching { AppJson.parseToJsonElement(jsonText) }.getOrNull()
        ?: throw IllegalArgumentException("AI 返回的 JSON 格式无法解析")

    // 兼容大模型直接返回扁平流水记录数组：[{"species":"...","point":"SS1","count":3}, ...]
    if (rootElem is JsonArray) {
        return parseFlatRecordArray(rootElem, titleHint, defaultVOrigL, warnings)
    }

    val root = rootElem as? JsonObject ?: throw IllegalArgumentException("AI 返回的 JSON 根节点无效")

    // 兼容 {"records": [...]} 扁平结构
    val flatRecords = root.firstOf("records", "rows") as? JsonArray
    if (flatRecords != null && root.firstOf("species", "taxa", "物种") == null) {
        return parseFlatRecordArray(flatRecords, titleHint, defaultVOrigL, warnings)
    }

    val title = root.firstOf("title", "name", "标题").asCleanString()
    val pointMap = LinkedHashMap<String, Point>()

    val pointsElem = root.firstOf("points", "sites", "stations", "samples", "采样点", "点位")
    if (pointsElem is JsonArray) {
        for (item in pointsElem) {
            when (item) {
                is JsonPrimitive -> {
                    val label = item.asCleanString()
                    if (label.isNotBlank() && !pointMap.containsKey(label)) {
                        val (site, depthM) = resolveSiteAndDepthForPoint(label = label, site = null, depthM = null)
                        pointMap[label] = Point(id = newId(), label = label, vConcMl = null, vOrigL = defaultVOrigL, site = site, depthM = depthM)
                    }
                }
                is JsonObject -> {
                    val label = item.firstOf("label", "name", "point", "site", "station", "id", "点位", "采样点", "名称").asCleanString()
                    if (label.isBlank() || pointMap.containsKey(label)) continue
                    val vc = item.firstOf("vConcMl", "vc", "concMl", "concentratedVolume", "浓缩体积").asCleanDouble()?.takeIf { it > 0 }
                    val vo = item.firstOf("vOrigL", "vo", "origL", "originalVolume", "原水体积").asCleanDouble()?.takeIf { it > 0 } ?: defaultVOrigL
                    val (site, depthM) = resolveSiteAndDepthForPoint(label = label, site = null, depthM = null)
                    pointMap[label] = Point(id = newId(), label = label, vConcMl = vc, vOrigL = vo, site = site, depthM = depthM)
                }
                else -> Unit
            }
        }
    }

    val speciesElem = root.firstOf("species", "taxa", "items", "data", "物种")
    val speciesArray = speciesElem as? JsonArray ?: JsonArray(emptyList())

    // 如果 points 漏写了，从 species.counts 的键自动补齐所有点位
    if (pointMap.isEmpty()) {
        for (spEl in speciesArray) {
            val obj = spEl as? JsonObject ?: continue
            val countsObj = obj.firstOf("counts", "countsByPoint", "values", "计数") as? JsonObject ?: continue
            for (k in countsObj.keys) {
                val label = k.trim()
                if (label.isNotBlank() && !pointMap.containsKey(label)) {
                    val (site, depthM) = resolveSiteAndDepthForPoint(label = label, site = null, depthM = null)
                    pointMap[label] = Point(id = newId(), label = label, vConcMl = null, vOrigL = defaultVOrigL, site = site, depthM = depthM)
                }
            }
        }
    }

    val points = pointMap.values.toList()
    if (points.isEmpty()) {
        throw IllegalArgumentException("AI 清洗结果中未包含任何有效采样点（请确认文件内容包含采样点数据）")
    }

    val speciesMap = LinkedHashMap<String, Species>()
    for (spEl in speciesArray) {
        val obj = spEl as? JsonObject ?: continue
        val rawName = obj.firstOf("nameCn", "name", "species", "物种", "中文名", "种名").asCleanString()
        if (rawName.isBlank()) continue
        val (name, inlineLatin) = splitInlineSpeciesAndLatin(rawName)
        if (name.isBlank()) continue
        val latin = obj.firstOf("nameLatin", "latin", "拉丁名", "学名").asCleanString().ifBlank { inlineLatin }
        val lvl1 = normalizeLvl1Name(obj.firstOf("lvl1", "group", "大类", "类群").asCleanString())
        val lvl2 = obj.firstOf("lvl2", "class", "纲").asCleanString()
        val lvl3 = obj.firstOf("lvl3", "order", "目").asCleanString()
        val lvl4 = obj.firstOf("lvl4", "family", "科").asCleanString()
        val lvl5 = obj.firstOf("lvl5", "genus", "属").asCleanString()
        val wet = obj.firstOf("avgWetWeightMg", "wetWeightMg", "wetWeight", "平均湿重", "湿重").asCleanDouble()?.takeIf { it > 0 }
        val countsObj = obj.firstOf("counts", "countsByPoint", "values", "计数") as? JsonObject

        val normalizedCounts = points.associate { pt ->
            val rawVal = countsObj?.get(pt.label)
                ?: countsObj?.entries?.firstOrNull { it.key.trim().equals(pt.label, ignoreCase = true) }?.value
            pt.id to rawVal.asCleanCount()
        }

        val existing = speciesMap[name]
        if (existing == null) {
            speciesMap[name] = Species(
                id = newId(),
                nameCn = name,
                nameLatin = latin,
                taxonomy = Taxonomy(lvl1 = lvl1, lvl2 = lvl2, lvl3 = lvl3, lvl4 = lvl4, lvl5 = lvl5),
                avgWetWeightMg = wet,
                countsByPointId = normalizedCounts,
            )
        } else {
            val merged = points.associate { pt ->
                pt.id to ((existing.countsByPointId[pt.id] ?: 0) + (normalizedCounts[pt.id] ?: 0))
            }
            speciesMap[name] = existing.copy(
                nameLatin = existing.nameLatin.ifBlank { latin },
                avgWetWeightMg = existing.avgWetWeightMg ?: wet,
                countsByPointId = merged,
            )
        }
    }

    if (speciesMap.isEmpty()) {
        throw IllegalArgumentException("AI 清洗结果中未包含任何有效物种")
    }

    val warningsElem = root.firstOf("warnings", "notes", "提示")
    if (warningsElem is JsonArray) {
        for (w in warningsElem) {
            w.asCleanString().takeIf { it.isNotBlank() }?.let { warnings += it }
        }
    }

    val enableStrat = points
        .filter { it.depthM != null && !it.site.isNullOrBlank() }
        .groupBy { it.site!!.trim() }
        .any { (_, list) -> list.size >= 2 }

    val now = nowIso()
    val finalTitle = title.ifBlank { titleHint.substringBeforeLast('.').trim() }
    return SmartImportResult(
        dataset = Dataset(
            id = newId(),
            titlePrefix = finalTitle,
            createdAt = now,
            updatedAt = now,
            points = points,
            species = speciesMap.values.toList(),
            stratification = StratificationConfig(enabled = enableStrat),
        ),
        formatLabel = "云端 AI 智能清洗",
        sheetName = null,
        warnings = warnings.distinct(),
    )
}

private fun parseFlatRecordArray(
    array: JsonArray,
    titleHint: String,
    defaultVOrigL: Double,
    warnings: MutableList<String>,
): SmartImportResult {
    val pointMap = LinkedHashMap<String, Point>()
    val speciesMap = LinkedHashMap<String, Species>()
    val countsBySpecies = LinkedHashMap<String, MutableMap<String, Int>>()

    for (el in array) {
        val obj = el as? JsonObject ?: continue
        val pLabel = obj.firstOf("point", "site", "station", "label", "点位", "采样点").asCleanString()
        val rawName = obj.firstOf("nameCn", "species", "name", "物种", "中文名").asCleanString()
        if (pLabel.isBlank() || rawName.isBlank()) continue
        val (name, inlineLatin) = splitInlineSpeciesAndLatin(rawName)
        val vc = obj.firstOf("vConcMl", "vc", "浓缩体积").asCleanDouble()?.takeIf { it > 0 }
        val vo = obj.firstOf("vOrigL", "vo", "原水体积").asCleanDouble()?.takeIf { it > 0 } ?: defaultVOrigL
        val pt = pointMap.getOrPut(pLabel) {
            val (site, depthM) = resolveSiteAndDepthForPoint(label = pLabel, site = null, depthM = null)
            Point(id = newId(), label = pLabel, vConcMl = vc, vOrigL = vo, site = site, depthM = depthM)
        }
        val cnt = obj.firstOf("count", "value", "数量", "计数").asCleanCount()
        val map = countsBySpecies.getOrPut(name) { LinkedHashMap() }
        map[pt.id] = (map[pt.id] ?: 0) + cnt
        if (!speciesMap.containsKey(name)) {
            speciesMap[name] = Species(
                id = newId(),
                nameCn = name,
                nameLatin = obj.firstOf("nameLatin", "latin", "拉丁名").asCleanString().ifBlank { inlineLatin },
                taxonomy = Taxonomy(lvl1 = normalizeLvl1Name(obj.firstOf("lvl1", "group", "大类").asCleanString())),
            )
        }
    }

    val points = pointMap.values.toList()
    if (points.isEmpty() || speciesMap.isEmpty()) {
        throw IllegalArgumentException("AI 返回的记录数组中缺少有效的点位或物种信息")
    }
    val species = speciesMap.values.map { sp ->
        sp.copy(countsByPointId = points.associate { p -> p.id to (countsBySpecies[sp.nameCn]?.get(p.id) ?: 0) })
    }
    val now = nowIso()
    return SmartImportResult(
        dataset = Dataset(
            id = newId(),
            titlePrefix = titleHint.substringBeforeLast('.').trim(),
            createdAt = now,
            updatedAt = now,
            points = points,
            species = species,
        ),
        formatLabel = "云端 AI 智能清洗",
        sheetName = null,
        warnings = warnings.distinct(),
    )
}

internal fun extractFirstJsonContainer(raw: String): String? {
    val trimmed = raw.trim()
    val objStart = trimmed.indexOf('{')
    val arrStart = trimmed.indexOf('[')
    val start = when {
        objStart < 0 -> arrStart
        arrStart < 0 -> objStart
        else -> minOf(objStart, arrStart)
    }
    if (start < 0) return null
    val openCh = trimmed[start]
    val closeCh = if (openCh == '{') '}' else ']'
    var depth = 0
    var inStr = false
    var escaped = false
    for (i in start until trimmed.length) {
        val ch = trimmed[i]
        if (inStr) {
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                inStr = false
            }
        } else {
            when (ch) {
                '"' -> inStr = true
                openCh -> depth += 1
                closeCh -> {
                    depth -= 1
                    if (depth == 0) {
                        return trimmed.substring(start, i + 1)
                    }
                }
            }
        }
    }
    return null
}

internal fun salvageTruncatedJson(raw: String): String? {
    val start = raw.indexOf('{')
    if (start < 0) return null
    val sub = raw.substring(start)
    val lastCompleteBrace = sub.lastIndexOf('}')
    if (lastCompleteBrace <= 0) return null
    val prefix = sub.substring(0, lastCompleteBrace + 1).trimEnd(',', ' ', '\n', '\r', '\t')
    val stack = ArrayDeque<Char>()
    var inStr = false
    var esc = false
    for (ch in prefix) {
        if (inStr) {
            if (esc) esc = false
            else if (ch == '\\') esc = true
            else if (ch == '"') inStr = false
        } else {
            when (ch) {
                '"' -> inStr = true
                '{' -> stack.addLast('}')
                '[' -> stack.addLast(']')
                '}', ']' -> if (stack.isNotEmpty() && stack.last() == ch) stack.removeLast()
            }
        }
    }
    val closed = buildString {
        append(prefix)
        while (stack.isNotEmpty()) append(stack.removeLast())
    }
    return if (runCatching { AppJson.parseToJsonElement(closed) is JsonObject }.getOrDefault(false)) closed else null
}

/**
 * 调用用户在 API 中心配置的云端大模型对不规范文件进行清洗并导入（2026 年末 1M 上下文规格：200K 输入 + 65536 输出）。
 */
suspend fun cleanAndImportDatasetWithAi(
    contentResolver: ContentResolver,
    uri: Uri,
    settings: Settings,
    onRecord: (ApiInvocationRecord) -> Unit = {},
): SmartImportResult {
    val preview = extractRawContentForAiCleaning(contentResolver, uri, maxChars = 200_000)
    val prompt = buildAiCleaningPrompt(preview, defaultVOrigL = settings.defaultVOrigL)
    val executor = ApiTaskExecutor()
    val result = executor.callText(
        settings = settings,
        task = ApiTaskType.Chat,
        prompt = prompt,
        maxTokens = 65536,
        modeOverride = ApiRouteMode.Automatic,
        onRecord = onRecord,
    )
    val text = result.primaryText
        ?: throw IllegalStateException(
            result.error ?: "云端 AI 未返回结果，请先在「设置 → API 中心」配置可用的接口地址、Key 和模型",
        )
    val parsed = parseAiCleanedDatasetJson(
        rawResponse = text,
        titleHint = preview.displayName,
        defaultVOrigL = settings.defaultVOrigL,
    )
    val extraWarnings = buildList {
        addAll(parsed.warnings)
        if (preview.truncated) add("原文件内容超过 200000 字符已截断，请核对末尾行是否完整")
        if (!result.error.isNullOrBlank()) add(result.error)
    }
    return parsed.copy(warnings = extraWarnings)
}
