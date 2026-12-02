package com.plankton.one102.data.api

import com.plankton.one102.data.AppJson
import com.plankton.one102.domain.ApiInvocationRecord
import com.plankton.one102.domain.ApiRouteMode
import com.plankton.one102.domain.ApiTaskType
import com.plankton.one102.domain.BiomassCell
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.calcDataset
import com.plankton.one102.domain.normalizeLvl1Name
import com.plankton.one102.export.ReportBackgroundExtra
import com.plankton.one102.export.TemplateReportNarrative
import com.plankton.one102.export.TemplateWordReportConfig
import kotlinx.serialization.Serializable
import java.util.Locale

data class DualApiReportResult(
    val narrative: TemplateReportNarrative,
    val writerLabel: String,
    val reviewerLabel: String? = null,
    val reviewNotes: String? = null,
    val privacyMaskedCount: Int = 0,
    val warning: String? = null,
)

@Serializable
private data class AiNarrativeJson(
    val speciesSection: String = "",
    val densityBiomassSection: String = "",
    val diversityEvalSection: String = "",
    val reviewSummary: String = "",
)

/**
 * 双 API 报告撰写 + 独立审查核校编排器：
 * 1. 构建精确的本地统计事实清单 + 用户补充背景信息；
 * 2. 若开启隐私脱敏网关，发送前自动脱敏、返回后无损还原；
 * 3. 主撰写 API 按《浮游动物模板.docx》语风输出 3 小节结构化评价；
 * 4. 可选调用第二个独立审查 API 对照本地精确事实逐项核校数值、点位、表号与逻辑，输出审查意见与修订定稿。
 */
class ReportAiOrchestrator(
    private val executor: ApiTaskExecutor = ApiTaskExecutor(),
) {
    suspend fun generateAndOptionallyReview(
        dataset: Dataset,
        settings: Settings,
        config: TemplateWordReportConfig,
        extra: ReportBackgroundExtra,
        writerConnectionId: String? = null,
        reviewerConnectionId: String? = null,
        enableReview: Boolean = false,
        onProgress: (String) -> Unit = {},
        onRecord: (ApiInvocationRecord) -> Unit = {},
    ): Result<DualApiReportResult> {
        val facts = buildPreciseFactsPrompt(dataset, config)
        val extraSensitive = listOf(extra.samplingSite, extra.geoInfo).filter { it.trim().length >= 2 }
        val privacy = PrivacyMaskingSession.build(
            enabled = settings.privacyMaskingEnabled,
            dataset = dataset,
            extraSensitiveTerms = extraSensitive,
        )

        val rawWriterPrompt = buildWriterPrompt(facts, config, extra)
        val maskedWriterPrompt = privacy.mask(rawWriterPrompt)

        onProgress(
            if (privacy.enabled) "隐私脱敏已启用（脱敏 ${privacy.maskedItemCount} 项），正在调用主撰写 API…"
            else "正在调用主撰写 API 撰写学术评价…",
        )

        val writerRes = executor.callText(
            settings = settings,
            task = ApiTaskType.Report,
            prompt = maskedWriterPrompt,
            maxTokens = 16384,
            modeOverride = ApiRouteMode.Automatic,
            primaryOverride = writerConnectionId,
            onRecord = onRecord,
        )
        val writerRawText = writerRes.primaryText?.let { privacy.unmask(it) }
            ?: return Result.failure(IllegalStateException(writerRes.error ?: "主撰写 API 未返回内容"))

        val draftNarrative = parseNarrative(writerRawText)
        val writerLabel = writerRes.primaryConnection?.let { "${it.name} (${it.selectedModel})" } ?: "主撰写 API"

        if (!enableReview) {
            return Result.success(
                DualApiReportResult(
                    narrative = draftNarrative,
                    writerLabel = writerLabel,
                    privacyMaskedCount = privacy.maskedItemCount,
                    warning = writerRes.error,
                ),
            )
        }

        onProgress("主稿完成，正在调用独立审查 API 核校数据与表号…")
        val rawReviewPrompt = buildReviewerPrompt(facts, config, extra, draftNarrative)
        val maskedReviewPrompt = privacy.mask(rawReviewPrompt)

        val reviewRes = executor.callText(
            settings = settings,
            task = ApiTaskType.Report,
            prompt = maskedReviewPrompt,
            maxTokens = 16384,
            modeOverride = ApiRouteMode.Automatic,
            primaryOverride = reviewerConnectionId,
            onRecord = onRecord,
        )
        val reviewRawText = reviewRes.primaryText?.let { privacy.unmask(it) }
        val reviewerLabel = reviewRes.primaryConnection?.let { "${it.name} (${it.selectedModel})" } ?: "审查 API"

        if (reviewRawText.isNullOrBlank()) {
            return Result.success(
                DualApiReportResult(
                    narrative = draftNarrative,
                    writerLabel = writerLabel,
                    reviewerLabel = reviewerLabel,
                    reviewNotes = "审查 API 调用失败（已保留主稿）：${reviewRes.error ?: "无返回"}",
                    privacyMaskedCount = privacy.maskedItemCount,
                    warning = reviewRes.error,
                ),
            )
        }

        val parsedReview = parseReviewResult(reviewRawText, draftNarrative)
        return Result.success(
            DualApiReportResult(
                narrative = parsedReview.first,
                writerLabel = writerLabel,
                reviewerLabel = reviewerLabel,
                reviewNotes = parsedReview.second,
                privacyMaskedCount = privacy.maskedItemCount,
                warning = listOfNotNull(writerRes.error, reviewRes.error).takeIf { it.isNotEmpty() }?.joinToString("；"),
            ),
        )
    }

    private fun buildPreciseFactsPrompt(dataset: Dataset, config: TemplateWordReportConfig): String {
        val calc = calcDataset(dataset)
        val activeSpecies = dataset.species.filter { sp -> sp.countsByPointId.values.any { it > 0 } }
        val sb = StringBuilder()
        sb.appendLine("【精确本地统计事实（严禁擅自篡改数值）】")
        sb.appendLine("项目/水体：${dataset.titlePrefix.trim().ifBlank { "未命名水体" }}")
        sb.appendLine("采样点顺序：${dataset.points.joinToString("、") { it.label }}（共 ${dataset.points.size} 个）")
        sb.appendLine("总分类单元：${activeSpecies.size} 种")
        val byGroup = activeSpecies.groupBy { normalizeLvl1Name(it.taxonomy.lvl1).ifBlank { "其他" } }
        sb.appendLine("各大类物种数：" + byGroup.entries.joinToString("，") { "${it.key} ${it.value.size} 种" })
        sb.appendLine("表号映射：定性=${config.tableNo(0)}；密度=${config.tableNo(1)}；生物量=${config.tableNo(2)}；优势度=${config.tableNo(3)}；多样性=${config.tableNo(4)}")
        sb.appendLine()
        sb.appendLine("各点位指标明细：")
        for (p in dataset.points) {
            val idx = calc.pointIndexById[p.id]
            val sumD = activeSpecies.sumOf { sp -> calc.perSpeciesByPoint[sp.id]?.get(p.id)?.density ?: 0.0 }
            val sumB = activeSpecies.sumOf { sp -> (calc.perSpeciesByPoint[sp.id]?.get(p.id)?.biomass as? BiomassCell.Value)?.mgPerL ?: 0.0 }
            val doms = activeSpecies.mapNotNull { sp ->
                val y = calc.perSpeciesByPoint[sp.id]?.get(p.id)?.Y ?: return@mapNotNull null
                if (y > 0.02) "${sp.nameCn}(Y=${fmt3(y)})" else null
            }
            sb.appendLine(
                "- ${p.label}: S=${idx?.speciesCountS ?: 0}, N=${idx?.totalCount ?: 0}, 总密度=${fmt3(sumD)} ind/L, 总生物量=${fmt3(sumB)} mg/L, " +
                    "H'=${idx?.H?.let(::fmt3) ?: "—"}, D=${idx?.D?.let(::fmt2) ?: "—"}, J=${idx?.J?.let(::fmt3) ?: "—"}, " +
                    "优势种(${doms.size}种): ${doms.take(8).joinToString("、").ifBlank { "无" }}",
            )
        }
        return sb.toString().trimEnd()
    }

    private fun buildWriterPrompt(
        facts: String,
        config: TemplateWordReportConfig,
        extra: ReportBackgroundExtra,
    ): String = buildString {
        appendLine("你是资深水生态与环境影响评价工程师。请严格依据下方精确统计数据，撰写一份可直接插入 Word 正式环评/水生生物调查报告的《浮游动物调查》正文。")
        appendLine("写作风格必须严格对齐以下 3 节结构，语言客观、精炼、学术化，严禁使用 Markdown 星号/井号/列表符，严禁编造数据：")
        appendLine("1) speciesSection：浮游动物种类组成、四大类占比、广布种/局限种检出频次、各点位物种数对比，引用 ${config.tableNo(0)}。")
        appendLine("2) densityBiomassSection：定量采样说明、各点位总密度极值/均值及主要贡献种、各点位总生物量极值/均值及甲壳类与轮虫/原生动物差异分析，引用 ${config.tableNo(1)} 和 ${config.tableNo(2)}。")
        appendLine("3) diversityEvalSection：基于 Y>0.02 的优势种结构分析（引用 ${config.tableNo(3)}），以及 H'、D、J 多样性指数空间特征与水生态综合评价（引用 ${config.tableNo(4)}）。")
        appendLine()
        appendLine("【用户补充背景信息】")
        appendLine("- 采样地点/水体：${extra.samplingSite.trim().ifBlank { "未补充" }}")
        appendLine("- 点位地理分布：${extra.geoInfo.trim().ifBlank { "未补充" }}")
        appendLine("- 采样时间/气候：${extra.climateSeason.trim().ifBlank { "未补充" }}")
        appendLine("- 工程/环评/污染背景：${extra.projectBackground.trim().ifBlank { "未补充" }}")
        if (extra.customInstruction.isNotBlank()) {
            appendLine("- 额外写作与调优要求：${extra.customInstruction.trim()}")
        }
        appendLine()
        appendLine(facts)
        appendLine()
        appendLine("请仅输出严格合法的 JSON（不要包裹解释文字）：")
        appendLine("""{"speciesSection":"分段正文，段落间用\n分隔","densityBiomassSection":"分段正文","diversityEvalSection":"分段正文"}""")
    }

    private fun buildReviewerPrompt(
        facts: String,
        config: TemplateWordReportConfig,
        extra: ReportBackgroundExtra,
        draft: TemplateReportNarrative,
    ): String = buildString {
        appendLine("你是水生态调查报告独立质控审稿专家。请对照下方的【精确本地统计事实】，逐项审查【主撰写 API 初稿】是否存在：")
        appendLine("1. 任何数值、单位、小数位、极值点位归属错误；")
        appendLine("2. 优势种阈值（Y>0.02）或四大类物种数/占比计算错误；")
        appendLine("3. 表号引用（${config.tableNo(0)} ~ ${config.tableNo(4)}）错误或遗漏；")
        appendLine("4. 脱离事实的臆测、非学术口语或 Markdown 杂乱符号。")
        appendLine("请直接修复发现的问题，并给出简明审查结论。")
        if (extra.customInstruction.isNotBlank()) {
            appendLine("用户额外审查关注点：${extra.customInstruction.trim()}")
        }
        appendLine()
        appendLine(facts)
        appendLine()
        appendLine("【主撰写 API 初稿】")
        appendLine("1) 浮游动物种类：\n${draft.speciesText}")
        appendLine("2) 浮游动物密度及生物量：\n${draft.densityBiomassText}")
        appendLine("3) 浮游动物生物多样性及评价：\n${draft.diversityEvalText}")
        appendLine()
        appendLine("请仅输出严格合法的 JSON：")
        appendLine("""{"reviewSummary":"简明审查意见（列出发现并修复了哪些问题，若全部准确则写明“数值、点位、表号与优势种核校全部通过”）","speciesSection":"修订后第1节正文","densityBiomassSection":"修订后第2节正文","diversityEvalSection":"修订后第3节正文"}""")
    }

    private fun parseNarrative(raw: String): TemplateReportNarrative {
        val visible = com.plankton.one102.domain.splitAiAnswer(raw).answerText.ifBlank { raw }
        val jsonStr = extractJsonObject(visible)
        if (jsonStr != null) {
            val parsed = runCatching { AppJson.decodeFromString(AiNarrativeJson.serializer(), jsonStr) }.getOrNull()
            if (parsed != null && (parsed.speciesSection.isNotBlank() || parsed.densityBiomassSection.isNotBlank())) {
                return TemplateReportNarrative(
                    speciesText = cleanPlainProse(parsed.speciesSection),
                    densityBiomassText = cleanPlainProse(parsed.densityBiomassSection),
                    diversityEvalText = cleanPlainProse(parsed.diversityEvalSection),
                )
            }
        }
        val clean = cleanPlainProse(visible)
        val parts = clean.split(Regex("""\n\s*(?:2[)）]|二、)"""), limit = 2)
        if (parts.size == 2) {
            val sub = parts[1].split(Regex("""\n\s*(?:3[)）]|三、)"""), limit = 2)
            return TemplateReportNarrative(
                speciesText = parts[0].trim(),
                densityBiomassText = sub[0].trim(),
                diversityEvalText = sub.getOrElse(1) { "" }.trim(),
            )
        }
        return TemplateReportNarrative(
            speciesText = clean,
            densityBiomassText = "",
            diversityEvalText = "",
        )
    }

    private fun parseReviewResult(raw: String, fallback: TemplateReportNarrative): Pair<TemplateReportNarrative, String> {
        val visible = com.plankton.one102.domain.splitAiAnswer(raw).answerText.ifBlank { raw }
        val jsonStr = extractJsonObject(visible)
        if (jsonStr != null) {
            val parsed = runCatching { AppJson.decodeFromString(AiNarrativeJson.serializer(), jsonStr) }.getOrNull()
            if (parsed != null) {
                val revised = TemplateReportNarrative(
                    speciesText = cleanPlainProse(parsed.speciesSection).ifBlank { fallback.speciesText },
                    densityBiomassText = cleanPlainProse(parsed.densityBiomassSection).ifBlank { fallback.densityBiomassText },
                    diversityEvalText = cleanPlainProse(parsed.diversityEvalSection).ifBlank { fallback.diversityEvalText },
                )
                val summary = cleanPlainProse(parsed.reviewSummary).ifBlank { "独立审查完成，已自动应用修订定稿。" }
                return revised to summary
            }
        }
        return fallback to "审查返回非标准格式，已保留主稿。审查意见摘要：${cleanPlainProse(visible).take(300)}"
    }

    private fun extractJsonObject(raw: String): String? {
        val cleaned = raw.trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return cleaned.substring(start, end + 1)
    }

    private fun cleanPlainProse(s: String): String = com.plankton.one102.domain.splitAiAnswer(s).answerText
        .replace(Regex("""(?s)<think>.*?</think>"""), "")
        .replace("```json", "")
        .replace("```", "")
        .replace(Regex("""^(?:好的|当然|以下是|根据您提供的数据|下面为您)[，,：:\s]*[^\n]*\n+"""), "")
        .replace(Regex("""^[#*>\-\s]+""", RegexOption.MULTILINE), "")
        .replace("**", "")
        .trim()

    private fun fmt3(v: Double): String = String.format(Locale.US, "%.3f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
