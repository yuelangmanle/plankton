package com.plankton.one102.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.plankton.one102.domain.BiomassCell
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.Id
import com.plankton.one102.domain.calcDataset
import com.plankton.one102.export.ChartColorPalette
import com.plankton.one102.export.ChartExportFormat
import com.plankton.one102.export.ScientificChartExporter
import com.plankton.one102.export.ScientificChartType
import com.plankton.one102.ui.MainViewModel
import com.plankton.one102.ui.components.GlassBackground
import com.plankton.one102.ui.components.GlassCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun formatNumber(v: Double?): String {
    if (v == null || !v.isFinite()) return "—"
    val abs = kotlin.math.abs(v)
    return if (abs in 0.001..1000.0) {
        String.format("%.6f", v).trimEnd('0').trimEnd('.')
    } else {
        String.format("%.3g", v)
    }
}

private data class PointMetrics(
    val pointId: Id,
    val label: String,
    val N: Int,
    val S: Int,
    val H: Double?,
    val J: Double?,
    val D: Double?,
    val totalBiomassKnown: Double?,
    val biomassMissingWet: Int,
    val biomassUnknown: Int,
)

private fun buildPointMetrics(dataset: Dataset): List<PointMetrics> {
    val calc = calcDataset(dataset)
    val list = mutableListOf<PointMetrics>()
    for (p in dataset.points) {
        val idx = calc.pointIndexById[p.id] ?: continue
        var sum = 0.0
        var missingWet = 0
        var unknown = 0
        for (sp in dataset.species) {
            val per = calc.perSpeciesByPoint[sp.id]?.get(p.id) ?: continue
            val b = per.biomass
            when (b) {
                is BiomassCell.Value -> sum += b.mgPerL
                is BiomassCell.MissingWetWeight -> if (per.count > 0) missingWet += 1
                null -> if (per.count > 0) unknown += 1
            }
        }
        list += PointMetrics(
            pointId = p.id,
            label = p.label.ifBlank { "未命名" },
            N = idx.totalCount,
            S = idx.speciesCountS,
            H = idx.H,
            J = idx.J,
            D = idx.D,
            totalBiomassKnown = if (sum.isFinite()) sum else null,
            biomassMissingWet = missingWet,
            biomassUnknown = unknown,
        )
    }
    return list
}

@Composable
fun ChartsScreen(viewModel: MainViewModel, padding: PaddingValues) {
    val dataset by viewModel.currentDataset.collectAsStateWithLifecycle()
    val globalPointId by viewModel.activePointId.collectAsStateWithLifecycle()

    val ds = dataset ?: run {
        GlassBackground {
            Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) { Text("加载中…") }
        }
        return
    }

    if (ds.points.isEmpty()) {
        GlassBackground {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("结果图表", style = MaterialTheme.typography.titleLarge)
                Text(
                    "当前数据集没有采样点。请先在底部「采样点」页面新增至少 1 条采样点后再查看图表。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                )
            }
        }
        return
    }

    val points = remember(ds) { buildPointMetrics(ds) }
    var activePointId by remember(ds.id) { mutableStateOf(globalPointId ?: ds.points.firstOrNull()?.id ?: "") }
    if (ds.points.none { it.id == activePointId }) activePointId = ds.points.firstOrNull()?.id ?: ""
    LaunchedEffect(activePointId) {
        if (activePointId.isNotBlank()) viewModel.setActivePointId(activePointId)
    }

    val calc = remember(ds) { calcDataset(ds) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var chartType by remember { mutableStateOf(ScientificChartType.DensityStacked) }
    var palette by remember { mutableStateOf(ChartColorPalette.Nature) }
    var exportFormat by remember { mutableStateOf(ChartExportFormat.Png) }
    var exportBusy by remember { mutableStateOf(false) }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var showFullscreenPreview by remember { mutableStateOf(false) }
    var pointTableExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(ds, chartType, palette) {
        previewLoading = true
        val newBmp = withContext(Dispatchers.Default) {
            runCatching { ScientificChartExporter.renderPreviewBitmap(ds, chartType, 1200, 700, palette) }.getOrNull()
        }
        val oldBmp = previewBitmap
        previewBitmap = newBmp
        oldBmp?.let { if (!it.isRecycled) it.recycle() }
        previewLoading = false
    }

    DisposableEffect(Unit) {
        onDispose {
            previewBitmap?.let { if (!it.isRecycled) it.recycle() }
            previewBitmap = null
        }
    }

    val exportDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        if (uri == null || exportBusy) return@rememberLauncherForActivityResult
        exportBusy = true
        val chosenType = chartType
        val chosenFmt = exportFormat
        val chosenPalette = palette
        scope.launch {
            val res = runCatching {
                val bytes = withContext(Dispatchers.Default) {
                    ScientificChartExporter.exportBytes(ds, chosenType, chosenFmt, chosenPalette)
                }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("无法写入目标文件")
                }
            }
            val msg = res.fold(
                onSuccess = { "已导出 ${chosenType.shortLabel}（${chosenFmt.label} · ${chosenPalette.label}）" },
                onFailure = { "导出图表失败：${it.message}" },
            )
            exportStatus = msg
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            exportBusy = false
        }
    }

    fun shareCurrentChart() {
        if (exportBusy) return
        exportBusy = true
        val chosenType = chartType
        val chosenFmt = exportFormat
        val chosenPalette = palette
        scope.launch {
            val res = runCatching {
                val bytes = withContext(Dispatchers.Default) {
                    ScientificChartExporter.exportBytes(ds, chosenType, chosenFmt, chosenPalette)
                }
                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                val stem = ds.titlePrefix.trim().ifBlank { "浮游动物" }
                val file = File(dir, "${stem}-${chosenType.shortLabel}.${chosenFmt.ext}")
                withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = chosenFmt.mime
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "分享科研图表（${chosenFmt.label}）"))
            }
            res.onFailure { err ->
                val msg = "分享图表失败：${err.message}"
                exportStatus = msg
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
            exportBusy = false
        }
    }

    if (showFullscreenPreview && previewBitmap != null && !previewBitmap!!.isRecycled) {
        var zoomScale by remember { mutableFloatStateOf(1f) }
        var panOffset by remember { mutableStateOf(Offset.Zero) }
        AlertDialog(
            onDismissRequest = { showFullscreenPreview = false },
            title = { Text("${chartType.shortLabel} · 双指缩放预览") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(12f / 7f)
                            .clip(MaterialTheme.shapes.medium)
                            .background(Color.White)
                            .pointerInput(Unit) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val nextScale = (zoomScale * zoom).coerceIn(1f, 4f)
                                    zoomScale = nextScale
                                    panOffset = if (nextScale <= 1.01f) Offset.Zero else panOffset + pan
                                }
                            }
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    },
                                )
                            },
                    ) {
                        Image(
                            bitmap = previewBitmap!!.asImageBitmap(),
                            contentDescription = chartType.title,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = zoomScale,
                                    scaleY = zoomScale,
                                    translationX = panOffset.x,
                                    translationY = panOffset.y,
                                ),
                        )
                    }
                    Text(
                        "支持双指捏合缩放与拖动，双击还原（当前 ${String.format("%.1f", zoomScale)}×）· 导出 SVG/PDF 为无损真矢量图。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showFullscreenPreview = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(
                    enabled = !exportBusy,
                    onClick = {
                        showFullscreenPreview = false
                        shareCurrentChart()
                    },
                ) { Text("直接分享") }
            },
        )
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
            Text("结果图表", style = MaterialTheme.typography.titleLarge)
            Text(
                "科研图表工作室：6 类单/多指标图、4 套学术期刊配色、双指缩放预览，以及 PNG / JPEG / 真矢量 SVG / 矢量 PDF 导出。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            )
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("科研图表工作室", style = MaterialTheme.typography.titleMedium)
                        Text(chartType.unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ScientificChartType.entries.forEach { t ->
                            if (chartType == t) Button(onClick = {}) { Text("✓ ${t.shortLabel}") }
                            else OutlinedButton(onClick = { chartType = t }) { Text(t.shortLabel) }
                        }
                    }

                    // 4 套学术期刊配色切换
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ChartColorPalette.entries.forEach { pal ->
                            if (palette == pal) {
                                Button(onClick = {}, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("✓ ${pal.label}") }
                            } else {
                                OutlinedButton(onClick = { palette = pal }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text(pal.label) }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(12f / 7f)
                            .clip(MaterialTheme.shapes.medium)
                            .background(Color.White)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                                shape = MaterialTheme.shapes.medium,
                            )
                            .clickable(enabled = previewBitmap != null) { showFullscreenPreview = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = previewBitmap
                        if (bmp != null && !bmp.isRecycled) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = chartType.title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(
                                if (previewLoading) "正在渲染预览…" else "暂无可预览数据",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray,
                            )
                        }
                    }
                    Text(
                        "点击预览图可双指缩放查看 · 当前格式：${exportFormat.label}（.${exportFormat.ext}）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChartExportFormat.entries.forEach { fmt ->
                            if (exportFormat == fmt) Button(onClick = {}) { Text("✓ ${fmt.label}") }
                            else OutlinedButton(onClick = { exportFormat = fmt }) { Text(fmt.label) }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = !exportBusy,
                            onClick = {
                                val stem = ds.titlePrefix.trim().ifBlank { "浮游动物" }
                                exportDocLauncher.launch("${stem}-${chartType.shortLabel}.${exportFormat.ext}")
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (exportBusy) "导出中…" else "保存 ${exportFormat.ext.uppercase()}") }
                        OutlinedButton(
                            enabled = !exportBusy,
                            onClick = ::shareCurrentChart,
                            modifier = Modifier.weight(1f),
                        ) { Text("直接分享") }
                    }
                    exportStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("课题组微信汇报 · 一图流长图", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "一键将项目 KPI 指标、密度+生物量双轴图、优势种 Top10 与方法学溯源合成为 1200×2150 竖版汇报长图 PNG，直发微信群。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val posterSaveLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.CreateDocument("image/png"),
                    ) { uri ->
                        if (uri == null || exportBusy) return@rememberLauncherForActivityResult
                        exportBusy = true
                        scope.launch {
                            val res = runCatching {
                                val bytes = withContext(Dispatchers.Default) {
                                    com.plankton.one102.export.SummaryPosterExporter.exportPosterPngBytes(ds, palette)
                                }
                                withContext(Dispatchers.IO) {
                                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                                        ?: error("无法写入长图文件")
                                }
                            }
                            val msg = res.fold(onSuccess = { "已保存课题组汇报一图流长图 PNG" }, onFailure = { "保存长图失败：${it.message}" })
                            exportStatus = msg
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            exportBusy = false
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = !exportBusy,
                            onClick = {
                                val stem = ds.titlePrefix.trim().ifBlank { "浮游动物" }
                                posterSaveLauncher.launch("${stem}-一图流汇报长图.png")
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("保存汇报长图") }
                        OutlinedButton(
                            enabled = !exportBusy,
                            onClick = {
                                if (exportBusy) return@OutlinedButton
                                exportBusy = true
                                scope.launch {
                                    val res = runCatching {
                                        val bytes = withContext(Dispatchers.Default) {
                                            com.plankton.one102.export.SummaryPosterExporter.exportPosterPngBytes(ds, palette)
                                        }
                                        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                                        val stem = ds.titlePrefix.trim().ifBlank { "浮游动物" }
                                        val file = File(dir, "${stem}-一图流汇报长图.png")
                                        withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                                        val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "image/png"
                                            putExtra(Intent.EXTRA_STREAM, shareUri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "分享课题组汇报长图"))
                                    }
                                    res.onFailure {
                                        Toast.makeText(context, "分享长图失败：${it.message}", Toast.LENGTH_LONG).show()
                                    }
                                    exportBusy = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("分享到微信群") }
                    }
                }
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("点位指标速览表（${points.size} 个点位）", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { pointTableExpanded = !pointTableExpanded }) {
                            Text(if (pointTableExpanded) "收起" else "展开")
                        }
                    }
                    if (pointTableExpanded) {
                        for (p in points) {
                            val line = buildString {
                                append(p.label)
                                append("  N=").append(p.N)
                                append("  S=").append(p.S)
                                append("  H'=").append(formatNumber(p.H))
                                append("  D=").append(formatNumber(p.D))
                                append("  J=").append(formatNumber(p.J))
                                append("  生物量=").append(formatNumber(p.totalBiomassKnown)).append(" mg/L")
                            }
                            Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Top 物种（按生物量 mg/L）", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (p in ds.points) {
                            val selected = p.id == activePointId
                            OutlinedButton(onClick = { activePointId = p.id }) {
                                Text(if (selected) "✓ ${p.label.ifBlank { "未命名" }}" else p.label.ifBlank { "未命名" })
                            }
                        }
                    }

                    val top = remember(ds, activePointId) {
                        ds.species.mapNotNull { sp ->
                            val per = calc.perSpeciesByPoint[sp.id]?.get(activePointId) ?: return@mapNotNull null
                            val mg = (per.biomass as? BiomassCell.Value)?.mgPerL ?: return@mapNotNull null
                            Triple(sp.nameCn.ifBlank { "（未命名）" }, sp.nameLatin, mg)
                        }.sortedByDescending { it.third }.take(10)
                    }

                    if (top.isEmpty()) {
                        Text(
                            "暂无可计算的生物量（可能缺少浓缩体积或湿重）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                        )
                    } else {
                        for ((nameCn, latin, mg) in top) {
                            val line = buildString {
                                append(nameCn)
                                if (!latin.isNullOrBlank()) append("（$latin）")
                                append("：").append(formatNumber(mg)).append(" mg/L")
                            }
                            Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}
