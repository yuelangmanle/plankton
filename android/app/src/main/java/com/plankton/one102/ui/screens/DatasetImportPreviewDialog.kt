package com.plankton.one102.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.plankton.one102.PlanktonApplication
import com.plankton.one102.domain.TaxonomyRecord
import com.plankton.one102.domain.normalizeLvl1Name
import com.plankton.one102.importer.SmartImportResult

/**
 * 导入新数据集前，自动使用本机内置 + 自定义的湿重库与分类库进行一键补齐。
 */
suspend fun enrichImportedDatasetWithLocalLibraries(
    app: PlanktonApplication,
    raw: SmartImportResult,
): SmartImportResult {
    val wetByName = runCatching {
        val map = LinkedHashMap<String, Double>()
        for (e in app.wetWeightRepository.getBuiltinEntries()) {
            if (e.wetWeightMg > 0) map[e.nameCn.trim()] = e.wetWeightMg
        }
        for (e in app.wetWeightRepository.getCustomEntries()) {
            if (e.wetWeightMg > 0) map[e.nameCn.trim()] = e.wetWeightMg
        }
        map
    }.getOrElse { emptyMap() }

    val taxByName = runCatching {
        val map = LinkedHashMap<String, TaxonomyRecord>()
        for ((nameCn, tax) in app.taxonomyRepository.getBuiltinEntries()) {
            map[nameCn.trim()] = TaxonomyRecord(nameCn = nameCn, nameLatin = null, taxonomy = tax)
        }
        for (e in app.taxonomyOverrideRepository.getCustomEntries()) {
            map[e.nameCn.trim()] = TaxonomyRecord(
                nameCn = e.nameCn,
                nameLatin = e.nameLatin,
                taxonomy = e.taxonomy,
            )
        }
        map
    }.getOrElse { emptyMap() }

    var filledWet = 0
    var filledTax = 0
    val enrichedSpecies = raw.dataset.species.map { sp ->
        val key = sp.nameCn.trim()
        val wet = sp.avgWetWeightMg ?: wetByName[key]?.also { filledWet += 1 }
        val rec = taxByName[key]
        val nextTax = if (rec != null && (sp.taxonomy.lvl1.isBlank() || sp.taxonomy.lvl4.isBlank())) {
            filledTax += 1
            sp.taxonomy.copy(
                lvl1 = sp.taxonomy.lvl1.ifBlank { normalizeLvl1Name(rec.taxonomy.lvl1) },
                lvl2 = sp.taxonomy.lvl2.ifBlank { rec.taxonomy.lvl2 },
                lvl3 = sp.taxonomy.lvl3.ifBlank { rec.taxonomy.lvl3 },
                lvl4 = sp.taxonomy.lvl4.ifBlank { rec.taxonomy.lvl4 },
                lvl5 = sp.taxonomy.lvl5.ifBlank { rec.taxonomy.lvl5 },
            )
        } else {
            sp.taxonomy
        }
        val nextLatin = sp.nameLatin.ifBlank { rec?.nameLatin.orEmpty() }
        sp.copy(avgWetWeightMg = wet, taxonomy = nextTax, nameLatin = nextLatin)
    }

    val missingWetCount = enrichedSpecies.count { it.avgWetWeightMg == null && it.countsByPointId.values.any { c -> c > 0 } }
    val extraWarnings = buildList {
        addAll(raw.warnings)
        if (filledWet > 0 || filledTax > 0) {
            add("已自动匹配本机库补齐：湿重 $filledWet 条、分类 $filledTax 条")
        }
        if (missingWetCount > 0) {
            add("仍有 $missingWetCount 条有计数物种缺平均湿重，导入后可在「导出 → 概览体检」一键查补")
        }
    }
    return raw.copy(
        dataset = raw.dataset.copy(species = enrichedSpecies),
        warnings = extraWarnings.distinct(),
    )
}

/**
 * 导入前 3 秒确认预览弹窗：
 * 直观展示识别到的采样点清单、物种样本与诊断提示，避免盲盒导入错乱表格；支持一键转交云端 AI 清洗。
 */
@Composable
fun DatasetImportPreviewDialog(
    preview: SmartImportResult,
    titleDraft: String,
    onTitleChange: (String) -> Unit,
    canFallbackToAi: Boolean,
    onRetryWithAi: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ds = preview.dataset
    val pointSummary = ds.points.joinToString("、") { p ->
        val vc = p.vConcMl?.let { "(${it}mL)" }.orEmpty()
        "${p.label}$vc"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入前确认预览") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "识别模式：${preview.formatLabel}${preview.sheetName?.let { " · 工作表：$it" }.orEmpty()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                OutlinedTextField(
                    value = titleDraft,
                    onValueChange = onTitleChange,
                    label = { Text("数据集名称（可修改）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "采样点（${ds.points.size} 个）：$pointSummary",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "物种样本（共 ${ds.species.size} 种，预览前 10 条）：",
                    style = MaterialTheme.typography.titleSmall,
                )
                ds.species.take(10).forEachIndexed { idx, sp ->
                    val total = sp.countsByPointId.values.sum()
                    val grp = sp.taxonomy.lvl1.ifBlank { "未分类" }
                    val wet = sp.avgWetWeightMg?.let { " · 湿重$it" } ?: " · 缺湿重"
                    Text(
                        "${idx + 1}. ${sp.nameCn}（$grp）· 总计数 $total$wet",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (preview.warnings.isNotEmpty()) {
                    Text(
                        "提示：${preview.warnings.joinToString("；")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (canFallbackToAi) {
                    OutlinedButton(
                        onClick = onRetryWithAi,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("识别不准？改用云端 AI 清洗此文件") }
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text("确认导入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
    )
}
