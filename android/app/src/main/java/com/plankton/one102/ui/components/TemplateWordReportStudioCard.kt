package com.plankton.one102.ui.components

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.plankton.one102.data.api.DualApiReportResult
import com.plankton.one102.data.api.ReportAiOrchestrator
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.apiConnectionsCompat
import com.plankton.one102.domain.migratedApiCenter
import com.plankton.one102.export.ChartColorPalette
import com.plankton.one102.export.ChartExportFormat
import com.plankton.one102.export.ReportBackgroundExtra
import com.plankton.one102.export.ScientificChartExporter
import com.plankton.one102.export.ScientificChartType
import com.plankton.one102.export.TemplateReportNarrative
import com.plankton.one102.export.TemplateWordReportConfig
import com.plankton.one102.export.TemplateWordReportExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

@Composable
fun TemplateWordReportStudioCard(
    dataset: Dataset,
    settings: Settings,
    onUpdateSettings: (Settings) -> Unit,
    onNarrativeReady: (TemplateReportNarrative, TemplateWordReportConfig, ReportBackgroundExtra) -> Unit = { _, _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val canonical = remember(settings) { settings.migratedApiCenter() }
    val connections = remember(canonical) { canonical.apiConnectionsCompat() }

    // 模块化小节与图表编号配置（同步持久化到 Settings）
    var sectionCode by rememberSaveable(dataset.id) { mutableStateOf(settings.reportTemplateSectionCode) }
    var sectionTitle by rememberSaveable(dataset.id) { mutableStateOf(settings.reportTemplateSectionTitle) }
    var subItemPrefix by rememberSaveable(dataset.id) { mutableStateOf(settings.reportTemplateSubItemPrefix) }
    var tablePrefix by rememberSaveable(dataset.id) { mutableStateOf(settings.reportTemplateTablePrefix) }
    var startTableIndexText by rememberSaveable(dataset.id) { mutableStateOf(settings.reportTemplateStartTableIndex.toString()) }
    var maxPointsText by rememberSaveable(dataset.id) { mutableStateOf(settings.reportTemplateMaxPointsPerTable.toString()) }
    var includeCharts by rememberSaveable(dataset.id) { mutableStateOf(false) }
    var numberingExpanded by rememberSaveable { mutableStateOf(false) }

    // 完善的 API 补充背景信息
    var samplingSite by rememberSaveable(dataset.id) { mutableStateOf(dataset.titlePrefix) }
    var geoInfo by rememberSaveable(dataset.id) { mutableStateOf("") }
    var climateSeason by rememberSaveable(dataset.id) { mutableStateOf("") }
    var projectBackground by rememberSaveable(dataset.id) { mutableStateOf("") }
    var customInstruction by rememberSaveable(dataset.id) { mutableStateOf("") }

    // 双 API 协同选择（主撰写 API + 独立审查 API）
    var writerConnId by rememberSaveable { mutableStateOf<String?>(connections.firstOrNull()?.id) }
    var enableReviewApi by rememberSaveable { mutableStateOf(connections.size >= 2) }
    var reviewerConnId by rememberSaveable { mutableStateOf<String?>(connections.getOrNull(1)?.id ?: connections.firstOrNull()?.id) }

    var busy by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var aiResult by remember { mutableStateOf<DualApiReportResult?>(null) }
    var previewExpanded by remember { mutableStateOf(false) }

    fun currentConfig(): TemplateWordReportConfig {
        val startIdx = startTableIndexText.trim().toIntOrNull()?.coerceIn(1, 999) ?: 11
        val maxPts = maxPointsText.trim().toIntOrNull()?.coerceIn(2, 12) ?: 6
        return TemplateWordReportConfig(
            sectionCode = sectionCode.trim().ifBlank { "3.1.4" },
            sectionTitle = sectionTitle.trim().ifBlank { "水生生物资源现状调查" },
            subItemPrefix = subItemPrefix.trim().ifBlank { "（1）" },
            tablePrefix = tablePrefix.trim().ifBlank { "3.1." },
            startTableIndex = startIdx,
            figurePrefix = tablePrefix.trim().ifBlank { "3.1." },
            startFigureIndex = 1,
            maxPointsPerTable = maxPts,
            includeCharts = includeCharts,
        )
    }

    fun currentExtra(): ReportBackgroundExtra = ReportBackgroundExtra(
        samplingSite = samplingSite.trim(),
        geoInfo = geoInfo.trim(),
        climateSeason = climateSeason.trim(),
        projectBackground = projectBackground.trim(),
        customInstruction = customInstruction.trim(),
    )

    fun persistTemplateConfig() {
        val cfg = currentConfig()
        onUpdateSettings(
            settings.copy(
                reportTemplateSectionCode = cfg.sectionCode,
                reportTemplateSectionTitle = cfg.sectionTitle,
                reportTemplateSubItemPrefix = cfg.subItemPrefix,
                reportTemplateTablePrefix = cfg.tablePrefix,
                reportTemplateStartTableIndex = cfg.startTableIndex,
                reportTemplateMaxPointsPerTable = cfg.maxPointsPerTable,
            ),
        )
    }

    suspend fun buildWordBytes(useAiNarrative: Boolean): ByteArray = withContext(Dispatchers.Default) {
        val cfg = currentConfig()
        val extra = currentExtra()
        val charts = if (cfg.includeCharts) {
            listOf(
                ScientificChartType.DensityStacked,
                ScientificChartType.DualAxisDensityBiomass,
                ScientificChartType.DiversityMultiLine,
            ).map { t ->
                t.title to ScientificChartExporter.exportBytes(dataset, t, ChartExportFormat.Png, ChartColorPalette.Nature)
            }
        } else {
            emptyList()
        }
        TemplateWordReportExporter.export(
            dataset = dataset,
            config = cfg,
            narrative = if (useAiNarrative) aiResult?.narrative else null,
            extra = extra,
            chartImages = charts,
        )
    }

    val saveDocxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(MIME_DOCX),
    ) { uri ->
        if (uri == null || busy) return@rememberLauncherForActivityResult
        busy = true
        progressText = "正在排版并写入 Word 报告…"
        scope.launch {
            val res = runCatching {
                persistTemplateConfig()
                val bytes = buildWordBytes(useAiNarrative = aiResult != null)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("无法写入目标 Word 文档")
                }
            }
            val msg = res.fold(
                onSuccess = { "已导出严格对齐模板的 Word 报告（.docx）" },
                onFailure = { "导出 Word 失败：${it.message}" },
            )
            progressText = msg
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            busy = false
        }
    }

    fun shareWordDocx() {
        if (busy) return
        busy = true
        progressText = "正在排版并准备分享 Word 报告…"
        scope.launch {
            val res = runCatching {
                persistTemplateConfig()
                val bytes = buildWordBytes(useAiNarrative = aiResult != null)
                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                val stem = dataset.titlePrefix.trim().ifBlank { "浮游动物" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                val file = File(dir, "${stem}-浮游动物调查报告.docx")
                withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = MIME_DOCX
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "分享 Word 调查报告"))
            }
            res.onFailure {
                val msg = "分享 Word 失败：${it.message}"
                errorText = msg
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
            progressText = null
            busy = false
        }
    }

    fun runAiWriteAndReview() {
        if (busy) return
        busy = true
        errorText = null
        progressText = "准备精确统计数据…"
        persistTemplateConfig()
        scope.launch {
            val cfg = currentConfig()
            val extra = currentExtra()
            val res = ReportAiOrchestrator().generateAndOptionallyReview(
                dataset = dataset,
                settings = settings,
                config = cfg,
                extra = extra,
                writerConnectionId = writerConnId,
                reviewerConnectionId = if (enableReviewApi) reviewerConnId else null,
                enableReview = enableReviewApi,
                onProgress = { progressText = it },
            )
            res.fold(
                onSuccess = { r ->
                    aiResult = r
                    onNarrativeReady(r.narrative, cfg, extra)
                    progressText = if (r.reviewerLabel != null) {
                        "已完成：${r.writerLabel} 撰写 + ${r.reviewerLabel} 审查定稿"
                    } else {
                        "已完成：${r.writerLabel} 撰写"
                    }
                },
                onFailure = { err ->
                    errorText = "AI 报告生成失败：${err.message}"
                    progressText = null
                },
            )
            busy = false
        }
    }

    val cfgPreview = currentConfig()
    val willSplitTables = dataset.points.size > cfgPreview.maxPointsPerTable

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("正式 Word 调查报告（严格对齐模板）", style = MaterialTheme.typography.titleMedium)
            Text(
                "严格对齐 A4 竖版、黑体标题、宋体/Times New Roman 小四正文、1.5 倍行距、5 张全框线跨页重复表头表格；当前 ${dataset.points.size} 个点位" +
                    if (willSplitTables) "（超出每表 ${cfgPreview.maxPointsPerTable} 列，将自动拆分为续表）" else "（单表完整排布）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // 隐私脱敏网关快捷开关（可开可关）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("隐私脱敏网关（发往云端 AI 时生效）", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (settings.privacyMaskingEnabled) "已开启：自动脱敏水体/点位/地名，返回后无损还原"
                        else "已关闭：原样发送真实水体与点位名",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.privacyMaskingEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(privacyMaskingEnabled = it)) },
                )
            }

            // 模块化编号与续表配置
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "编号预览：${cfgPreview.sectionCode} · ${cfgPreview.tableNo(0)}～${cfgPreview.tableNo(4)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                TextButton(onClick = { numberingExpanded = !numberingExpanded }) {
                    Text(if (numberingExpanded) "收起编号设置" else "自定义编号/续表")
                }
            }

            GlassContent(visible = numberingExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = sectionCode,
                            onValueChange = { sectionCode = it },
                            label = { Text("小节编号") },
                            singleLine = true,
                            modifier = Modifier.weight(0.4f),
                        )
                        OutlinedTextField(
                            value = sectionTitle,
                            onValueChange = { sectionTitle = it },
                            label = { Text("小节标题") },
                            singleLine = true,
                            modifier = Modifier.weight(0.6f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = subItemPrefix,
                            onValueChange = { subItemPrefix = it },
                            label = { Text("二级编号") },
                            singleLine = true,
                            modifier = Modifier.weight(0.32f),
                        )
                        OutlinedTextField(
                            value = tablePrefix,
                            onValueChange = { tablePrefix = it },
                            label = { Text("表号前缀") },
                            singleLine = true,
                            modifier = Modifier.weight(0.34f),
                        )
                        OutlinedTextField(
                            value = startTableIndexText,
                            onValueChange = { startTableIndexText = it },
                            label = { Text("起始表号") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.34f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = maxPointsText,
                            onValueChange = { maxPointsText = it },
                            label = { Text("单表最多点位数（超出自动续表）") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("报告末尾附带 3 张高清科研图表", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = includeCharts, onCheckedChange = { includeCharts = it })
                    }
                }
            }

            // 完善的 API 补充背景信息
            Text("给 AI 补充背景信息（可选，写报告与审查均会参考）", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = samplingSite,
                onValueChange = { samplingSite = it },
                enabled = !busy,
                label = { Text("调查水体 / 项目名称（如：萍乡市东源水库库区及坝下河段）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = geoInfo,
                onValueChange = { geoInfo = it },
                enabled = !busy,
                label = { Text("点位地理分布（如：SST1库尾羊子村、SST3坝址施工段…）") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = climateSeason,
                onValueChange = { climateSeason = it },
                enabled = !busy,
                label = { Text("采样时间与水文气候（如：2026年10—11月，平水期）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = projectBackground,
                onValueChange = { projectBackground = it },
                enabled = !busy,
                label = { Text("工程/排污/环评对比背景（如：施工期与环评阶段对比、生活污水影响等）") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = customInstruction,
                onValueChange = { customInstruction = it },
                enabled = !busy,
                label = { Text("给撰写/审查 API 的额外调优要求（可选）") },
                modifier = Modifier.fillMaxWidth(),
            )

            // 双 API 协同选择（主撰写 API + 独立审查 API）
            if (!settings.aiUiHidden && connections.isNotEmpty()) {
                IosHairlineDivider()
                Text("主撰写 API（生成学术评价正文）：", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    connections.forEach { c ->
                        val selected = writerConnId == c.id
                        if (selected) {
                            Button(onClick = {}, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                Text("✓ ${c.name.ifBlank { "未命名" }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { writerConnId = c.id },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(c.name.ifBlank { "未命名" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启用第二个独立 API 审查核校", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "对照本地精确计算结果逐项核对数值、点位、优势种与表号并自动修订。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = enableReviewApi, onCheckedChange = { enableReviewApi = it })
                }

                if (enableReviewApi) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        connections.forEach { c ->
                            val selected = reviewerConnId == c.id
                            if (selected) {
                                Button(onClick = {}, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                    Text("✓ 审查：${c.name.ifBlank { "未命名" }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { reviewerConnId = c.id },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("审查：${c.name.ifBlank { "未命名" }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }

                Button(
                    enabled = !busy,
                    onClick = ::runAiWriteAndReview,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (busy) "处理中…"
                        else if (enableReviewApi) "AI 撰写 + 独立 API 审查核校"
                        else "AI 撰写模板评价正文",
                    )
                }
            }

            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            progressText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            errorText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            // 审查意见与正文预览
            aiResult?.let { r ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "已生成正文（${r.writerLabel}${r.reviewerLabel?.let { " → $it 审查" }.orEmpty()}）",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { previewExpanded = !previewExpanded }) {
                                Text(if (previewExpanded) "收起" else "展开预览")
                            }
                        }
                        if (r.privacyMaskedCount > 0) {
                            Text(
                                "本次已通过隐私脱敏网关保护 ${r.privacyMaskedCount} 项实体名称并无损还原。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        r.reviewNotes?.let { notes ->
                            Text("独立审查意见：$notes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                        if (previewExpanded) {
                            SelectionContainer {
                                Text(
                                    "1）浮游动物种类\n${r.narrative.speciesText}\n\n2）浮游动物密度及生物量\n${r.narrative.densityBiomassText}\n\n3）浮游动物生物多样性及评价\n${r.narrative.diversityEvalText}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }

            // 导出与分享 Word（无论是否跑 AI，均可直接一键生成完整 Word！）
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    enabled = !busy,
                    onClick = {
                        val stem = dataset.titlePrefix.trim().ifBlank { "浮游动物" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        saveDocxLauncher.launch("${stem}-浮游动物调查报告.docx")
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(if (aiResult != null) "导出 AI 定稿 Word" else "离线导出模板 Word") }
                OutlinedButton(
                    enabled = !busy,
                    onClick = ::shareWordDocx,
                    modifier = Modifier.weight(1f),
                ) { Text("直接分享 Word") }
            }
        }
    }
}
