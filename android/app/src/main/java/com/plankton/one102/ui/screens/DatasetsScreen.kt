package com.plankton.one102.ui.screens

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.plankton.one102.PlanktonApplication
import com.plankton.one102.data.repo.BackupExportOptions
import com.plankton.one102.importer.SmartImportResult
import com.plankton.one102.data.repo.BackupImportOptions
import com.plankton.one102.data.repo.BackupSummary
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.DatasetSummary
import com.plankton.one102.domain.Point
import com.plankton.one102.domain.Species
import com.plankton.one102.domain.calcDataset
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.text.selection.SelectionContainer
import com.plankton.one102.data.api.runDatasetCompareInterpretation
import com.plankton.one102.export.ImportTemplateExporter
import com.plankton.one102.importer.cleanAndImportDatasetWithAi
import com.plankton.one102.importer.importDatasetFromTable1Excel
import com.plankton.one102.importer.importDatasetFromSimpleTableExcel
import com.plankton.one102.importer.importDatasetSmart
import com.plankton.one102.ui.MainViewModel
import com.plankton.one102.ui.components.GlassBackground
import com.plankton.one102.ui.components.GlassCard
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.io.File
import kotlin.math.abs

private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
private const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
private enum class CompareTarget { A, B }

@Composable
fun DatasetsScreen(
    viewModel: MainViewModel,
    padding: PaddingValues,
    onOpenSync: () -> Unit = {},
) {
    val context = LocalContext.current
    val contentResolver: ContentResolver = context.contentResolver

    val datasetSummaries by viewModel.datasetSummaries.collectAsStateWithLifecycle()
    val datasetTotal by viewModel.datasetTotalCount.collectAsStateWithLifecycle()
    val current by viewModel.currentDataset.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val scope = rememberCoroutineScope()

    val dialogColor = MaterialTheme.colorScheme.surface
    val dialogShape = RoundedCornerShape(24.dp)

    val app = context.applicationContext as PlanktonApplication
    var pendingImportPreview by remember { mutableStateOf<SmartImportResult?>(null) }
    var pendingImportTitle by remember { mutableStateOf("") }
    var pendingImportSourceUri by remember { mutableStateOf<Uri?>(null) }
    var renameTarget by remember { mutableStateOf<DatasetSummary?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<DatasetSummary?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var lastFailedImportUri by remember { mutableStateOf<Uri?>(null) }
    var shareBusy by remember { mutableStateOf(false) }
    var datasetPackPickerOpen by remember { mutableStateOf(false) }
    var selectedPackDatasetIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var excelImportBusy by remember { mutableStateOf(false) }
    var aiCleanBusy by remember { mutableStateOf(false) }

    var exportDialogOpen by remember { mutableStateOf(false) }
    var exportEncrypt by remember { mutableStateOf(false) }
    var exportPwd1 by remember { mutableStateOf("") }
    var exportPwd2 by remember { mutableStateOf("") }
    var exportOptError by remember { mutableStateOf<String?>(null) }
    var pendingExportOptions by remember { mutableStateOf(BackupExportOptions()) }

    var importDialogOpen by remember { mutableStateOf(false) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var importSummary by remember { mutableStateOf<BackupSummary?>(null) }
    var importLoading by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    var importPwd by remember { mutableStateOf("") }
    var importOptions by remember { mutableStateOf(BackupImportOptions()) }
    var importing by remember { mutableStateOf(false) }

    var compareAId by remember { mutableStateOf<String?>(current?.id) }
    var compareBId by remember { mutableStateOf<String?>(null) }
    var comparePicker by remember { mutableStateOf<CompareTarget?>(null) }
    var compareAiBusy by remember { mutableStateOf(false) }
    var compareAiText by remember { mutableStateOf<String?>(null) }
    var compareAiError by remember { mutableStateOf<String?>(null) }
    var snapshotsExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(datasetSummaries, current?.id) {
        if (compareAId == null || datasetSummaries.none { it.id == compareAId }) {
            compareAId = current?.id ?: datasetSummaries.firstOrNull()?.id
        }
        if (compareBId != null && datasetSummaries.none { it.id == compareBId }) {
            compareBId = null
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        viewModel.exportBackup(contentResolver, uri, options = pendingExportOptions) { res ->
            message = if (res.isSuccess) "已导出备份" else "导出失败：${res.exceptionOrNull()?.message}"
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importUri = uri
        importDialogOpen = true
        importLoading = true
        importError = null
        importSummary = null
        importPwd = ""
        importOptions = BackupImportOptions()

        viewModel.readBackupSummary(contentResolver, uri, password = null) { res ->
            importSummary = res.getOrNull()
            importError = res.exceptionOrNull()?.message
            importLoading = false
        }
    }

    fun runAiCleanImport(uri: Uri) {
        if (aiCleanBusy || excelImportBusy) return
        aiCleanBusy = true
        message = "正在调用云端 AI 清洗并解析文件（48K 上下文 / 16K 输出），请稍候…"
        scope.launch {
            val res = runCatching {
                val imported = cleanAndImportDatasetWithAi(
                    contentResolver = contentResolver,
                    uri = uri,
                    settings = settings,
                )
                enrichImportedDatasetWithLocalLibraries(app, imported)
            }
            res.fold(
                onSuccess = { r ->
                    lastFailedImportUri = null
                    pendingImportSourceUri = uri
                    pendingImportTitle = r.dataset.titlePrefix
                    pendingImportPreview = r
                    message = null
                },
                onFailure = { message = "AI 云端清洗失败：${it.message ?: it.toString()}" },
            )
            aiCleanBusy = false
        }
    }

    val importSmartLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (excelImportBusy || aiCleanBusy) return@rememberLauncherForActivityResult
        excelImportBusy = true
        lastFailedImportUri = null
        message = null
        scope.launch {
            val res = runCatching {
                val imported = importDatasetSmart(contentResolver, uri, defaultVOrigL = settings.defaultVOrigL)
                enrichImportedDatasetWithLocalLibraries(app, imported)
            }
            res.fold(
                onSuccess = { r ->
                    pendingImportSourceUri = uri
                    pendingImportTitle = r.dataset.titlePrefix
                    pendingImportPreview = r
                },
                onFailure = {
                    lastFailedImportUri = uri
                    message = "本地智能导入未能识别该文件：${it.message ?: it.toString()}\n如果文件结构极不规范，可点击下方按钮交给云端 AI 清洗导入。"
                },
            )
            excelImportBusy = false
        }
    }

    val importAiCleanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runAiCleanImport(uri)
    }

    val exportExcelTemplateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(MIME_XLSX),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = runCatching {
                val bytes = ImportTemplateExporter.buildExcelTemplateBytes()
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("无法写入目标文件")
            }
            message = res.fold(
                onSuccess = { "已导出兼容 Excel 导入模板（含宽表、长表与填写说明）" },
                onFailure = { "导出模板失败：${it.message}" },
            )
        }
    }

    val exportCsvTemplateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = runCatching {
                val bytes = ImportTemplateExporter.buildCsvTemplateBytes()
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("无法写入目标文件")
            }
            message = res.fold(
                onSuccess = { "已导出兼容 CSV 导入模板（UTF-8 BOM）" },
                onFailure = { "导出模板失败：${it.message}" },
            )
        }
    }

    val exportTxtTemplateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = runCatching {
                val bytes = ImportTemplateExporter.buildTxtTemplateBytes()
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("无法写入目标文件")
            }
            message = res.fold(
                onSuccess = { "已导出兼容 TXT 导入模板（含表格与点位分段示例）" },
                onFailure = { "导出模板失败：${it.message}" },
            )
        }
    }

    val importTable1Launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (excelImportBusy) return@rememberLauncherForActivityResult
        excelImportBusy = true
        message = null
        scope.launch {
            val res = runCatching {
                val imported = importDatasetFromTable1Excel(contentResolver, uri, defaultVOrigL = settings.defaultVOrigL)
                viewModel.importNewDataset(imported)
                imported
            }
            message = res.fold(
                onSuccess = { "已从表1导入数据集：点位 ${it.points.size} · 物种 ${it.species.size}" },
                onFailure = { "表1导入失败：${it.message ?: it.toString()}" },
            )
            excelImportBusy = false
        }
    }

    val importSimpleTableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (excelImportBusy) return@rememberLauncherForActivityResult
        excelImportBusy = true
        message = null
        scope.launch {
            val res = runCatching {
                val imported = importDatasetFromSimpleTableExcel(contentResolver, uri, defaultVOrigL = settings.defaultVOrigL)
                viewModel.importNewDataset(imported)
                imported
            }
            message = res.fold(
                onSuccess = { "已从简表导入数据集：点位 ${it.points.size} · 物种 ${it.species.size}" },
                onFailure = { "简表导入失败：${it.message ?: it.toString()}" },
            )
            excelImportBusy = false
        }
    }

    fun shareBackup(datasetIds: Set<String>?) {
        if (shareBusy) return
        shareBusy = true
        message = null
        val dir = File(context.cacheDir, "backups").apply { mkdirs() }
        val suffix = if (datasetIds == null) "all" else "${datasetIds.size}-selected"
        val file = File(dir, "plankton-backup-$suffix-${System.currentTimeMillis()}.json")
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)

        viewModel.exportBackup(contentResolver, uri, options = BackupExportOptions(datasetIds = datasetIds)) { res ->
            shareBusy = false
            message = res.fold(
                onSuccess = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "分享数据集备份"))
                    if (datasetIds == null) "已打包全部数据集并打开分享" else "已打包 ${datasetIds.size} 个数据集并打开分享"
                },
                onFailure = { "生成备份失败：${it.message}" },
            )
        }
    }

    var compareA by remember { mutableStateOf<Dataset?>(current) }
    var compareB by remember { mutableStateOf<Dataset?>(null) }

    LaunchedEffect(compareAId, current?.id) {
        compareA = when {
            compareAId == null -> null
            current?.id == compareAId -> current
            else -> viewModel.getDatasetById(compareAId!!)
        }
    }

    LaunchedEffect(compareBId, current?.id) {
        compareB = when {
            compareBId == null -> null
            current?.id == compareBId -> current
            else -> viewModel.getDatasetById(compareBId!!)
        }
    }

    val compareResult = remember(compareA, compareB) {
        if (compareA != null && compareB != null) compareDatasets(compareA!!, compareB!!) else null
    }

    GlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("历史数据集", style = MaterialTheme.typography.titleLarge)

            current?.let { curDs ->
                val activeSp = curDs.species.filter { sp -> sp.countsByPointId.values.any { it > 0 } }
                val missVc = curDs.points.count { p -> (p.vConcMl ?: 0.0) <= 0.0 }
                val missWet = activeSp.count { it.avgWetWeightMg == null }
                val missTax = activeSp.count { it.taxonomy.lvl1.isBlank() }
                val totalChecks = curDs.points.size + activeSp.size * 2
                val score = if (totalChecks <= 0) 100 else (((totalChecks - missVc - missWet - missTax).coerceAtLeast(0)) * 100 / totalChecks)
                com.plankton.one102.ui.components.ExportReadinessStepper(
                    pointCount = curDs.points.size,
                    missingVc = missVc,
                    speciesCount = curDs.species.size,
                    missingWetWeight = missWet,
                    missingTaxonomy = missTax,
                    completenessScore = score,
                )
            }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("数据集操作", style = MaterialTheme.typography.titleMedium)
                Text(
                    "新建/导入/备份集中在此处，列表与结果在下方。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                )

                Text("主操作", style = MaterialTheme.typography.titleSmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { viewModel.createNewDataset() }, modifier = Modifier.weight(1f)) { Text("新建数据集") }
                    OutlinedButton(
                        onClick = {
                            val demo = com.plankton.one102.domain.SampleDatasetFactory.createDemoReservoirDataset()
                            viewModel.importNewDataset(demo)
                            message = "已载入示范水库数据集（5 点位 · 12 物种），可直接体验图表与 Word 报告！"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("载入示范水库") }
                }
                Button(
                    enabled = !excelImportBusy && !aiCleanBusy,
                    onClick = {
                        importSmartLauncher.launch(
                            arrayOf(
                                MIME_XLSX,
                                "application/vnd.ms-excel",
                                "text/csv",
                                "text/tab-separated-values",
                                "text/comma-separated-values",
                                "text/plain",
                                "*/*",
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (excelImportBusy) "智能导入中…" else "智能导入数据集（Excel / CSV / TXT）") }
                if (!settings.aiUiHidden) {
                    OutlinedButton(
                        enabled = !excelImportBusy && !aiCleanBusy,
                        onClick = {
                            importAiCleanLauncher.launch(
                                arrayOf(
                                    MIME_XLSX,
                                    "application/vnd.ms-excel",
                                    "text/csv",
                                    "text/plain",
                                    "*/*",
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (aiCleanBusy) "AI 云端清洗中…" else "AI 云端清洗导入（不规范/错乱文件专用）") }
                }
                var legacyToolsExpanded by remember { mutableStateOf(false) }
                TextButton(
                    onClick = { legacyToolsExpanded = !legacyToolsExpanded },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (legacyToolsExpanded) "收起兼容导入与模板下载" else "展开更多：旧版表1/简表导入与模板下载") }
                if (legacyToolsExpanded) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            enabled = !excelImportBusy && !aiCleanBusy,
                            onClick = { importTable1Launcher.launch(arrayOf(MIME_XLSX, "application/vnd.ms-excel", "*/*")) },
                            modifier = Modifier.weight(1f),
                        ) { Text("从表1导入") }
                        OutlinedButton(
                            enabled = !excelImportBusy && !aiCleanBusy,
                            onClick = { importSimpleTableLauncher.launch(arrayOf(MIME_XLSX, "application/vnd.ms-excel", "*/*")) },
                            modifier = Modifier.weight(1f),
                        ) { Text("从简表导入") }
                    }
                    Text("导出兼容导入模板", style = MaterialTheme.typography.titleSmall)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { exportExcelTemplateLauncher.launch("浮游动物兼容导入模板.xlsx") },
                            modifier = Modifier.weight(1f),
                        ) { Text("Excel 模板") }
                        OutlinedButton(
                            onClick = { exportCsvTemplateLauncher.launch("浮游动物兼容导入模板.csv") },
                            modifier = Modifier.weight(1f),
                        ) { Text("CSV 模板") }
                        OutlinedButton(
                            onClick = { exportTxtTemplateLauncher.launch("浮游动物兼容导入模板.txt") },
                            modifier = Modifier.weight(1f),
                        ) { Text("TXT 模板") }
                    }
                }

                Text("双机同步与备份分享", style = MaterialTheme.typography.titleSmall)
                Button(
                    onClick = onOpenSync,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("打开数据同步中心（局域网 / 热点 / 蓝牙）") }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            exportDialogOpen = true
                            exportEncrypt = false
                            exportPwd1 = ""
                            exportPwd2 = ""
                            exportOptError = null
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("导出备份") }
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) },
                        modifier = Modifier.weight(1f),
                    ) { Text("导入备份") }
                }
                OutlinedButton(
                    enabled = !shareBusy,
                    onClick = { shareBackup(null) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (shareBusy) "生成备份中…" else "一键打包并分享全部（$datasetTotal）") }
                OutlinedButton(
                    enabled = !shareBusy && datasetSummaries.isNotEmpty(),
                    onClick = {
                        selectedPackDatasetIds = emptySet()
                        datasetPackPickerOpen = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("选择数据集打包分享") }
            }
        }

        Text("结果与列表", style = MaterialTheme.typography.titleMedium)

        if (message != null) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        message!!,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val failedUri = lastFailedImportUri
                    if (failedUri != null && !settings.aiUiHidden) {
                        Button(
                            enabled = !aiCleanBusy && !excelImportBusy,
                            onClick = { runAiCleanImport(failedUri) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (aiCleanBusy) "AI 清洗中…" else "尝试用云端 AI 清洗并导入此文件") }
                    }
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("结果对比", style = MaterialTheme.typography.titleMedium)
                Text(
                    "选择两个数据集，查看差异点位、差异物种与指数变化。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { comparePicker = CompareTarget.A },
                        modifier = Modifier.weight(1f),
                    ) { Text(compareA?.let { datasetTitle(it) } ?: "选择数据集A") }
                    OutlinedButton(
                        onClick = { comparePicker = CompareTarget.B },
                        modifier = Modifier.weight(1f),
                    ) { Text(compareB?.let { datasetTitle(it) } ?: "选择数据集B") }
                }

                val compareAValue = compareA
                val compareBValue = compareB
                if (compareAValue == null || compareBValue == null) {
                    Text("请先选择两个数据集。", style = MaterialTheme.typography.bodySmall)
                } else if (compareAValue.id == compareBValue.id) {
                    Text("当前选择为同一数据集。", style = MaterialTheme.typography.bodySmall)
                } else if (compareResult != null) {
                    val diff = compareResult
                    Text("差异点位（A 独有）：${formatListPreview(diff.pointsOnlyInA)}", style = MaterialTheme.typography.bodySmall)
                    Text("差异点位（B 独有）：${formatListPreview(diff.pointsOnlyInB)}", style = MaterialTheme.typography.bodySmall)
                    Text("差异物种（A 独有）：${formatListPreview(diff.speciesOnlyInA)}", style = MaterialTheme.typography.bodySmall)
                    Text("差异物种（B 独有）：${formatListPreview(diff.speciesOnlyInB)}", style = MaterialTheme.typography.bodySmall)

                    Text("指数变化（仅列不一致）", style = MaterialTheme.typography.titleSmall)
                    if (diff.indexDiffs.isEmpty()) {
                        Text("暂无。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
                    } else {
                        val sorted = diff.indexDiffs.sortedByDescending { abs(it.deltaValue ?: 0.0) }
                        val shown = sorted.take(12)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (row in shown) {
                                Text(
                                    "• ${row.pointLabel} / ${row.metric}：${row.aValue} → ${row.bValue}（Δ ${row.delta}）",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        if (sorted.size > shown.size) {
                            Text("… 另有 ${sorted.size - shown.size} 条变化", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (!settings.aiUiHidden) {
                        Button(
                            enabled = !compareAiBusy,
                            onClick = {
                                compareAiBusy = true
                                compareAiError = null
                                scope.launch {
                                    val res = runCatching {
                                        runDatasetCompareInterpretation(compareAValue, compareBValue, settings)
                                    }
                                    res.fold(
                                        onSuccess = { compareAiText = it },
                                        onFailure = { compareAiError = "AI 对比解读失败：${it.message ?: it}" },
                                    )
                                    compareAiBusy = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (compareAiBusy) "AI 正在解读两批次群落变化…" else "AI 群落对比解读（环评/科研段落）")
                        }
                        if (compareAiError != null) {
                            Text(compareAiError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        if (!compareAiText.isNullOrBlank()) {
                            GlassCard(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("AI 群落对比解读", style = MaterialTheme.typography.titleSmall)
                                        TextButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("AI群落对比解读", compareAiText.orEmpty()))
                                                Toast.makeText(context, "已复制解读内容", Toast.LENGTH_SHORT).show()
                                            },
                                        ) { Text("复制") }
                                    }
                                    SelectionContainer {
                                        Text(compareAiText.orEmpty(), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val normalDatasets = datasetSummaries.filter { !it.readOnly }
        val snapshotDatasets = datasetSummaries.filter { it.readOnly }

        if (datasetSummaries.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("暂无数据集", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "请先新建数据集或从表1导入；导入后可在下方列表管理。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (ds in normalDatasets) {
                    DatasetRow(
                        ds = ds,
                        selected = current?.id == ds.id,
                        onSelect = { viewModel.selectDataset(ds.id) },
                        onRename = {
                            renameTarget = ds
                            renameText = ds.titlePrefix
                        },
                        onDuplicate = { viewModel.duplicateDataset(ds.id) },
                        onDelete = { deleteTarget = ds },
                    )
                }

                if (snapshotDatasets.isNotEmpty()) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "只读快照（${snapshotDatasets.size}）",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { snapshotsExpanded = !snapshotsExpanded }) {
                                    Text(if (snapshotsExpanded) "收起" else "展开")
                                }
                            }
                            Text(
                                "统一管理导出前的只读快照。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            )
                            if (snapshotsExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    for (ds in snapshotDatasets) {
                                        DatasetRow(
                                            ds = ds,
                                            selected = current?.id == ds.id,
                                            onSelect = { viewModel.selectDataset(ds.id) },
                                            onRename = {
                                                renameTarget = ds
                                                renameText = ds.titlePrefix
                                            },
                                            onDuplicate = { viewModel.duplicateDataset(ds.id) },
                                            onDelete = { deleteTarget = ds },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (datasetSummaries.size < datasetTotal) {
                    OutlinedButton(
                        onClick = { viewModel.loadMoreDatasets() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("加载更多数据集") }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

    if (datasetPackPickerOpen) {
        AlertDialog(
            onDismissRequest = { datasetPackPickerOpen = false },
            title = { Text("选择数据集打包") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "已加载 ${datasetSummaries.size} / $datasetTotal 个数据集。选择后会只打包这些数据集；备份不包含 API Key。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { selectedPackDatasetIds = datasetSummaries.map { it.id }.toSet() }) { Text("全选已加载") }
                        TextButton(onClick = { selectedPackDatasetIds = emptySet() }) { Text("清空") }
                    }
                    datasetSummaries.forEach { dataset ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedPackDatasetIds = if (dataset.id in selectedPackDatasetIds) {
                                        selectedPackDatasetIds - dataset.id
                                    } else {
                                        selectedPackDatasetIds + dataset.id
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = dataset.id in selectedPackDatasetIds,
                                onCheckedChange = { checked ->
                                    selectedPackDatasetIds = if (checked) selectedPackDatasetIds + dataset.id else selectedPackDatasetIds - dataset.id
                                },
                            )
                            Text(datasetTitle(dataset), modifier = Modifier.padding(start = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = selectedPackDatasetIds.isNotEmpty(),
                    onClick = {
                        shareBackup(selectedPackDatasetIds)
                        datasetPackPickerOpen = false
                    },
                ) { Text("打包并分享（${selectedPackDatasetIds.size}）") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            shareBackup(null)
                            datasetPackPickerOpen = false
                        },
                    ) { Text("全部 $datasetTotal 个") }
                    TextButton(onClick = { datasetPackPickerOpen = false }) { Text("取消") }
                }
            },
        )
    }

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ds = renameTarget ?: return@TextButton
                        viewModel.renameDataset(ds.id, renameText)
                        renameTarget = null
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("取消") } },
            title = { Text("重命名（标题前缀）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        label = { Text("标题前缀（可空）") },
                        singleLine = true,
                    )
                }
            },
            containerColor = dialogColor,
            shape = dialogShape,
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteDataset(target.id)
                        deleteTarget = null
                    },
                ) { Text("确认删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
            title = { Text("删除数据集") },
            text = { Text("确定要永久删除「${datasetTitle(target)}」吗？该操作不可撤销。") },
            containerColor = dialogColor,
            shape = dialogShape,
        )
    }

    pendingImportPreview?.let { preview ->
        val srcUri = pendingImportSourceUri
        DatasetImportPreviewDialog(
            preview = preview,
            titleDraft = pendingImportTitle,
            onTitleChange = { pendingImportTitle = it },
            canFallbackToAi = srcUri != null && !settings.aiUiHidden && !preview.formatLabel.contains("AI"),
            onRetryWithAi = {
                pendingImportPreview = null
                if (srcUri != null) runAiCleanImport(srcUri)
            },
            onConfirm = {
                val finalDs = preview.dataset.copy(titlePrefix = pendingImportTitle.trim())
                viewModel.importNewDataset(finalDs)
                val warnPart = if (preview.warnings.isNotEmpty()) "\n提示：${preview.warnings.joinToString("；")}" else ""
                message = "已导入「${finalDs.titlePrefix.ifBlank { "未命名数据集" }}」：点位 ${finalDs.points.size} · 物种 ${finalDs.species.size}$warnPart"
                pendingImportPreview = null
            },
            onDismiss = { pendingImportPreview = null },
        )
    }

    if (exportDialogOpen) {
        AlertDialog(
            onDismissRequest = { exportDialogOpen = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        exportOptError = null
                        if (exportEncrypt) {
                            if (exportPwd1.trim().isBlank()) {
                                exportOptError = "请输入加密密码"
                                return@TextButton
                            }
                            if (exportPwd1 != exportPwd2) {
                                exportOptError = "两次密码不一致"
                                return@TextButton
                            }
                            pendingExportOptions = BackupExportOptions(encrypt = true, password = exportPwd1)
                            exportLauncher.launch("plankton-backup.enc.json")
                        } else {
                            pendingExportOptions = BackupExportOptions(encrypt = false, password = null)
                            exportLauncher.launch("plankton-backup.json")
                        }
                        exportDialogOpen = false
                    },
                ) { Text("选择位置并导出") }
            },
            dismissButton = { TextButton(onClick = { exportDialogOpen = false }) { Text("取消") } },
            title = { Text("导出备份") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = exportEncrypt, onCheckedChange = { exportEncrypt = it })
                        Text("加密备份（需要密码）")
                    }
                    if (exportEncrypt) {
                        OutlinedTextField(
                            value = exportPwd1,
                            onValueChange = { exportPwd1 = it },
                            label = { Text("密码") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = exportPwd2,
                            onValueChange = { exportPwd2 = it },
                            label = { Text("确认密码") },
                            singleLine = true,
                        )
                    }
                    if (exportOptError != null) {
                        Text(exportOptError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            containerColor = dialogColor,
            shape = dialogShape,
        )
    }

    if (importDialogOpen) {
        AlertDialog(
            onDismissRequest = {
                if (!importing) importDialogOpen = false
            },
            confirmButton = {
                TextButton(
                    enabled = !importing && !importLoading,
                    onClick = {
                        val uri = importUri ?: return@TextButton
                        val sum = importSummary
                        val needPwd = sum?.encrypted == true
                        val pwd = importPwd.trim().takeIf { it.isNotBlank() }
                        if (needPwd && pwd == null) {
                            importError = "备份已加密：请输入密码"
                            return@TextButton
                        }
                        importing = true
                        importError = null
                        val finalOptions = importOptions.copy(password = pwd)
                        viewModel.importBackup(contentResolver, uri, options = finalOptions) { res ->
                            message = res.fold(
                                onSuccess = {
                                    if (finalOptions.importDatasets) "已导入 $it 个数据集" else "已导入（未导入数据集）"
                                },
                                onFailure = { "导入失败：${it.message ?: it.toString()}" },
                            )
                            importing = false
                            importDialogOpen = false
                        }
                    },
                ) { Text(if (importing) "导入中…" else "开始导入") }
            },
            dismissButton = { TextButton(enabled = !importing, onClick = { importDialogOpen = false }) { Text("取消") } },
            title = { Text("导入备份") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (importLoading) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.height(18.dp))
                            Text("解析中…")
                        }
                    } else if (importSummary != null) {
                        val s = importSummary!!
                        Text("加密：${if (s.encrypted) "是" else "否"}")
                        if (s.exportedAt != null) Text("导出时间：${s.exportedAt}")
                        if (s.decrypted) {
                            Text("数据集：${s.datasets ?: "?"} · 点位：${s.points ?: "?"} · 物种：${s.species ?: "?"}")
                            Text("自定义库：湿重 ${s.wetWeights ?: "?"} · 分类 ${s.taxonomies ?: "?"} · 别名 ${s.aliases ?: "?"} · AI缓存 ${s.aiCache ?: "?"}")
                            val localIds = datasetSummaries.map { it.id }.toSet()
                            val localTitles = datasetSummaries.map { it.titlePrefix.trim() }.filter { it.isNotBlank() }.toSet()
                            val idConflicts = s.datasetIds?.count { it in localIds }
                            val titleConflicts = s.datasetTitles?.count { it.trim().isNotBlank() && it.trim() in localTitles }
                            if (idConflicts != null || titleConflicts != null) {
                                Text(
                                    "导入影响：检测到同 ID ${idConflicts ?: "?"} 个、同名 ${titleConflicts ?: "?"} 个。ID 冲突会作为新副本导入，不会覆盖本机数据。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                )
                            }
                        } else {
                            Text("需要密码才能预览详细信息。")
                        }
                    }

                    if (importSummary?.encrypted == true && importSummary?.decrypted != true) {
                        OutlinedTextField(
                            value = importPwd,
                            onValueChange = { importPwd = it },
                            label = { Text("密码") },
                            singleLine = true,
                        )
                        Button(
                            enabled = !importing && importPwd.trim().isNotBlank(),
                            onClick = {
                                val uri = importUri ?: return@Button
                                importLoading = true
                                importError = null
                                viewModel.readBackupSummary(contentResolver, uri, password = importPwd.trim()) { res ->
                                    importSummary = res.getOrNull()
                                    importError = res.exceptionOrNull()?.message
                                    importLoading = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("解锁预览") }
                    }

                    Text("选择导入内容：", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = importOptions.importDatasets, onCheckedChange = { importOptions = importOptions.copy(importDatasets = it) })
                        Text("数据集")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = importOptions.importSettings, onCheckedChange = { importOptions = importOptions.copy(importSettings = it) })
                        Text("设置")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = importOptions.importWetWeights, onCheckedChange = { importOptions = importOptions.copy(importWetWeights = it) })
                        Text("自定义湿重")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = importOptions.importTaxonomies, onCheckedChange = { importOptions = importOptions.copy(importTaxonomies = it) })
                        Text("自定义分类")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = importOptions.importAliases, onCheckedChange = { importOptions = importOptions.copy(importAliases = it) })
                        Text("别名")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(checked = importOptions.importAiCache, onCheckedChange = { importOptions = importOptions.copy(importAiCache = it) })
                        Text("AI缓存")
                    }

                    if (importError != null) {
                        Text(importError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            containerColor = dialogColor,
            shape = dialogShape,
        )
    }

    if (comparePicker != null) {
        val target = comparePicker
        AlertDialog(
            onDismissRequest = { comparePicker = null },
            confirmButton = {
                TextButton(onClick = { comparePicker = null }) { Text("关闭") }
            },
            title = { Text(if (target == CompareTarget.A) "选择数据集A" else "选择数据集B") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(datasetSummaries, key = { it.id }) { ds ->
                        GlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (target == CompareTarget.A) compareAId = ds.id else compareBId = ds.id
                                    comparePicker = null
                                },
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(datasetTitle(ds), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "更新时间：${formatIso(ds.updatedAt)} · 点位 ${ds.pointsCount} · 物种 ${ds.speciesCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                )
                            }
                        }
                    }
                }
            },
            containerColor = dialogColor,
            shape = dialogShape,
        )
    }
}

@Composable
private fun DatasetRow(
    ds: DatasetSummary,
    selected: Boolean,
    onSelect: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    val title = datasetTitle(ds)
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() },
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (selected) "✓ $title" else title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (ds.readOnly) {
                    Text(
                        "只读快照",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                    )
                }
            }

            Text(
                "更新时间：${formatIso(ds.updatedAt)} · 点位 ${ds.pointsCount} · 物种 ${ds.speciesCount}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onRename) { Text("重命名") }
                OutlinedButton(onClick = onDuplicate) { Text("复制") }
                OutlinedButton(onClick = onDelete) { Text("删除") }
            }
        }
    }
}

private fun formatIso(iso: String): String {
    return runCatching {
        val instant = Instant.parse(iso)
        formatter.format(instant)
    }.getOrElse { iso }
}

private fun datasetTitle(ds: DatasetSummary): String {
    return ds.titlePrefix.ifBlank { "未命名（${formatIso(ds.createdAt)}）" }
}

private fun datasetTitle(ds: Dataset): String {
    return ds.titlePrefix.ifBlank { "未命名（${formatIso(ds.createdAt)}）" }
}

private fun formatListPreview(items: List<String>, limit: Int = 8): String {
    if (items.isEmpty()) return "暂无"
    val shown = items.take(limit)
    val base = shown.joinToString("、")
    val rest = items.size - shown.size
    return if (rest > 0) "$base 等 ${items.size} 个" else base
}

private data class CompareResult(
    val pointsOnlyInA: List<String>,
    val pointsOnlyInB: List<String>,
    val speciesOnlyInA: List<String>,
    val speciesOnlyInB: List<String>,
    val indexDiffs: List<IndexDiffRow>,
)

private data class IndexDiffRow(
    val pointLabel: String,
    val metric: String,
    val aValue: String,
    val bValue: String,
    val delta: String,
    val deltaValue: Double?,
)

private fun compareDatasets(a: Dataset, b: Dataset): CompareResult {
    fun pointKey(p: Point): String = p.label.trim().ifBlank { p.id }
    fun speciesKey(s: Species): String = s.nameCn.trim().ifBlank { s.id }
    fun fmtNum(value: Double?, digits: Int = 6): String {
        if (value == null || !value.isFinite()) return "—"
        return "%.${digits}f".format(value).trimEnd('0').trimEnd('.').ifBlank { "0" }
    }

    val pointsA = a.points.associateBy { pointKey(it) }
    val pointsB = b.points.associateBy { pointKey(it) }
    val labelsA = pointsA.keys
    val labelsB = pointsB.keys
    val onlyA = (labelsA - labelsB).sorted()
    val onlyB = (labelsB - labelsA).sorted()

    val speciesA = a.species.filter { anyCountPositive(it) }.map { speciesKey(it) }.filter { it.isNotBlank() }.toSet()
    val speciesB = b.species.filter { anyCountPositive(it) }.map { speciesKey(it) }.filter { it.isNotBlank() }.toSet()
    val speciesOnlyA = (speciesA - speciesB).sorted()
    val speciesOnlyB = (speciesB - speciesA).sorted()

    val calcA = calcDataset(a)
    val calcB = calcDataset(b)
    val commonLabels = labelsA.intersect(labelsB)
    val diffs = mutableListOf<IndexDiffRow>()

    fun addDiff(label: String, metric: String, aVal: Double?, bVal: Double?, tol: Double = 1e-6) {
        if (aVal == null && bVal == null) return
        val deltaValue = if (aVal != null && bVal != null) bVal - aVal else null
        val changed = if (aVal == null || bVal == null) true else abs(bVal - aVal) > tol
        if (!changed) return
        diffs += IndexDiffRow(
            pointLabel = label,
            metric = metric,
            aValue = fmtNum(aVal),
            bValue = fmtNum(bVal),
            delta = fmtNum(deltaValue, 6),
            deltaValue = deltaValue,
        )
    }

    for (label in commonLabels) {
        val pa = pointsA[label] ?: continue
        val pb = pointsB[label] ?: continue
        val ia = calcA.pointIndexById[pa.id]
        val ib = calcB.pointIndexById[pb.id]
        if (ia == null || ib == null) continue
        addDiff(label, "N", ia.totalCount.toDouble(), ib.totalCount.toDouble(), tol = 0.0)
        addDiff(label, "S", ia.speciesCountS.toDouble(), ib.speciesCountS.toDouble(), tol = 0.0)
        addDiff(label, "H'", ia.H, ib.H, tol = 1e-6)
        addDiff(label, "D", ia.D, ib.D, tol = 1e-6)
        addDiff(label, "J", ia.J, ib.J, tol = 1e-6)
    }

    return CompareResult(
        pointsOnlyInA = onlyA,
        pointsOnlyInB = onlyB,
        speciesOnlyInA = speciesOnlyA,
        speciesOnlyInB = speciesOnlyB,
        indexDiffs = diffs,
    )
}

private fun anyCountPositive(species: Species): Boolean = species.countsByPointId.values.any { it > 0 }
