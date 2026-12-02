package com.plankton.one102.data.api

import com.plankton.one102.domain.ApiTaskType
import com.plankton.one102.domain.BiomassCell
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.calcDataset
import com.plankton.one102.domain.normalizeLvl1Name
import com.plankton.one102.domain.toConfig

/**
 * 跨批次 / 季节浮游动物群落对比 AI 生态解读 Prompt 构建与调用。
 */
fun buildDatasetComparePrompt(a: Dataset, b: Dataset): String {
    fun summaryBlock(tag: String, ds: Dataset): String {
        val calc = calcDataset(ds)
        val title = ds.titlePrefix.trim().ifBlank { "未命名($tag)" }
        val activeSpecies = ds.species.filter { sp -> sp.countsByPointId.values.any { it > 0 } }
        val groupCounts = activeSpecies.groupBy { normalizeLvl1Name(it.taxonomy.lvl1).ifBlank { "未分类" } }
            .mapValues { it.value.size }

        val densities = mutableListOf<Double>()
        val biomasses = mutableListOf<Double>()
        val hList = mutableListOf<Double>()
        val dList = mutableListOf<Double>()
        val jList = mutableListOf<Double>()

        for (p in ds.points) {
            val idx = calc.pointIndexById[p.id]
            idx?.H?.takeIf { it.isFinite() }?.let { hList += it }
            idx?.D?.takeIf { it.isFinite() }?.let { dList += it }
            idx?.J?.takeIf { it.isFinite() }?.let { jList += it }
            if (p.vConcMl != null && p.vOrigL > 0) {
                val ptD = ds.species.mapNotNull { sp -> calc.perSpeciesByPoint[sp.id]?.get(p.id)?.density }.sum()
                densities += ptD
                val ptB = ds.species.mapNotNull { sp ->
                    (calc.perSpeciesByPoint[sp.id]?.get(p.id)?.biomass as? BiomassCell.Value)?.mgPerL
                }.sum()
                biomasses += ptB
            }
        }

        val dominant = ds.species.mapNotNull { sp ->
            val domPts = calc.perSpeciesByPoint[sp.id].orEmpty().values.count { it.isDominant == true }
            if (domPts > 0) "${sp.nameCn}(${domPts}点)" else null
        }.take(10)

        fun avg(list: List<Double>, digits: Int = 3): String {
            if (list.isEmpty()) return "无"
            return "%.${digits}f".format(list.average())
        }

        return buildString {
            appendLine("【$tag：$title】")
            appendLine("- 采样点数：${ds.points.size}；检出物种数：${activeSpecies.size}")
            appendLine("- 四大类物种构成：${groupCounts.entries.joinToString("，") { "${it.key} ${it.value} 种" }.ifBlank { "无" }}")
            appendLine("- 点位平均密度：${avg(densities, 2)} ind/L；平均生物量：${avg(biomasses, 4)} mg/L")
            appendLine("- 多样性均值：H'=${avg(hList, 3)}，D=${avg(dList, 3)}，J=${avg(jList, 3)}")
            appendLine("- 主要优势种：${dominant.joinToString("、").ifBlank { "无" }}")
        }.trimEnd()
    }

    val spA = a.species.filter { it.countsByPointId.values.any { c -> c > 0 } }.map { it.nameCn.trim() }.filter { it.isNotBlank() }.toSet()
    val spB = b.species.filter { it.countsByPointId.values.any { c -> c > 0 } }.map { it.nameCn.trim() }.filter { it.isNotBlank() }.toSet()
    val onlyA = (spA - spB).sorted().take(20)
    val onlyB = (spB - spA).sorted().take(20)
    val common = spA.intersect(spB).size

    return """
        你是淡水生态学与浮游动物监测专家。请对比以下两个批次（如不同季节或不同监测期）的浮游动物群落数据，撰写一段可直接用于环评或科研报告的中文群落对比解读。

        ${summaryBlock("批次A", a)}

        ${summaryBlock("批次B", b)}

        【物种更替统计】
        - 共有物种数：$common 种
        - 仅批次A检出（前20）：${onlyA.joinToString("、").ifBlank { "无" }}
        - 仅批次B检出（前20）：${onlyB.joinToString("、").ifBlank { "无" }}

        输出要求：
        1) 分 4 个简明段落：一、种类组成与更替特征；二、密度与生物量变化；三、优势种演替与多样性(H'/D/J)评价；四、水质与生态趋势初步研判及后续监测建议。
        2) 只依据以上真实数据，不编造未给出的监测指标；若密度/生物量因缺少体积或湿重为“无”，请如实说明。
        3) 输出干净纯文本，不要使用 Markdown 标题符号或代码块。
    """.trimIndent()
}

suspend fun runDatasetCompareInterpretation(
    a: Dataset,
    b: Dataset,
    settings: Settings,
    client: ChatCompletionClient = ChatCompletionClient(),
): String {
    val route = ApiRouting.resolve(settings, ApiTaskType.Report)
    val primary = route.primary?.toConfig()
        ?: ApiRouting.resolve(settings, ApiTaskType.Chat).primary?.toConfig()
        ?: throw IllegalStateException("请先在设置 → API 中心配置可用服务")
    val prompt = buildDatasetComparePrompt(a, b)
    val raw = client.call(primary, prompt, maxTokens = 8192)
    val cleaned = raw.replace(Regex("""(?is)<think>.*?</think>"""), "").trim()
    return cleaned.ifBlank { raw }
}
