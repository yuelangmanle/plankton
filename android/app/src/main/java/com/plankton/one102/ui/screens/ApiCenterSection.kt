package com.plankton.one102.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.plankton.one102.data.api.ChatCompletionClient
import com.plankton.one102.domain.ApiCapability
import com.plankton.one102.domain.ApiConnection
import com.plankton.one102.domain.ApiProviderGroup
import com.plankton.one102.domain.ApiProviderPresets
import com.plankton.one102.domain.ApiRoute
import com.plankton.one102.domain.ApiRouteMode
import com.plankton.one102.domain.ApiTaskType
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.apiConnectionsCompat
import com.plankton.one102.domain.apiRoutesCompat
import com.plankton.one102.domain.isInsecurePlainHttpUrl
import com.plankton.one102.domain.isMimoTokenPlanUrl
import com.plankton.one102.domain.label
import com.plankton.one102.domain.migratedApiCenter
import com.plankton.one102.domain.newId
import com.plankton.one102.domain.nowIso
import com.plankton.one102.domain.recommendedModel
import com.plankton.one102.domain.stableModelIds
import com.plankton.one102.domain.suggestedCapabilities
import com.plankton.one102.domain.toConfig
import com.plankton.one102.ui.MainViewModel
import com.plankton.one102.ui.components.GlassCard
import com.plankton.one102.ui.components.GlassContent
import com.plankton.one102.ui.components.IosHairlineDivider
import com.plankton.one102.ui.components.IosSegmentedControl
import kotlinx.coroutines.launch

@Composable
fun ApiCenterSection(
    settings: Settings,
    viewModel: MainViewModel,
) {
    val canonical = settings.migratedApiCenter()
    val connections = canonical.apiConnectionsCompat()
    val routes = canonical.apiRoutesCompat()
    var activeTab by rememberSaveable { mutableStateOf(0) } // 0=快速配置, 1=任务路由, 2=监控统计
    var editingConnection by remember { mutableStateOf<ApiConnection?>(null) }
    var creatingConnection by remember { mutableStateOf(false) }
    var editingRoute by remember { mutableStateOf<ApiRoute?>(null) }
    var deleteTarget by remember { mutableStateOf<ApiConnection?>(null) }

    LaunchedEffect(settings.apiConnections, settings.apiRoutes) {
        viewModel.ensureApiCenterMigration(settings)
    }

    fun save(next: Settings) = viewModel.saveSettings(next.migratedApiCenter())

    fun replaceConnection(next: ApiConnection) {
        val updated = canonical.apiConnections.toMutableList()
        val index = updated.indexOfFirst { it.id == next.id }
        if (index >= 0) updated[index] = next else updated += next
        val routesWithDefault = canonical.apiRoutesCompat().map { route ->
            when {
                route.primaryConnectionId == null -> route.copy(primaryConnectionId = next.id)
                index < 0 && route.mode == ApiRouteMode.Automatic && route.fallbackConnectionId == null && route.primaryConnectionId != next.id -> {
                    route.copy(fallbackConnectionId = next.id)
                }
                else -> route
            }
        }
        save(canonical.copy(apiConnections = updated, apiRoutes = routesWithDefault))
    }

    fun cloneConnection(src: ApiConnection) {
        val copy = src.copy(
            id = newId(),
            name = "${src.name.ifBlank { "服务" }} 副本",
            lastHealthOk = null,
            lastHealthMessage = null,
            lastLatencyMs = null,
            lastCheckedAt = null,
        )
        editingConnection = copy
    }

    fun sortConnectionsByLatency() {
        val sorted = connections.sortedWith(
            compareBy<ApiConnection>(
                {
                    when (it.lastHealthOk) {
                        true -> 0
                        null -> 1
                        false -> 2
                    }
                },
                { it.lastLatencyMs ?: Long.MAX_VALUE },
                { it.name },
            ),
        )
        save(canonical.copy(apiConnections = sorted))
    }

    fun assignConnectionToAllTasks(connectionId: String) {
        val updatedRoutes = ApiTaskType.entries.map { task ->
            val existing = routes.firstOrNull { it.task == task } ?: ApiRoute(task = task)
            existing.copy(
                primaryConnectionId = connectionId,
                fallbackConnectionId = existing.fallbackConnectionId.takeUnless { it == connectionId },
                secondaryConnectionId = existing.secondaryConnectionId.takeUnless { it == connectionId },
            )
        }
        save(canonical.copy(apiRoutes = updatedRoutes))
    }

    fun replaceRoute(next: ApiRoute) {
        val updated = canonical.apiRoutes.filterNot { it.task == next.task } + next
        save(canonical.copy(apiRoutes = updated))
    }

    fun importApilotConnection(next: ApiConnection) {
        val imported = next.copy(
            id = newId(),
            name = next.name.trim().ifBlank { "Apilot 导入服务" },
        )
        val updated = canonical.apiConnections + imported
        val routesWithDefault = canonical.apiRoutesCompat().map { route ->
            when {
                route.primaryConnectionId == null -> route.copy(primaryConnectionId = imported.id)
                route.mode == ApiRouteMode.Automatic && route.fallbackConnectionId == null && route.primaryConnectionId != imported.id -> route.copy(fallbackConnectionId = imported.id)
                else -> route
            }
        }
        save(canonical.copy(apiConnections = updated, apiRoutes = routesWithDefault))
    }

    val dominantPrimaryId = remember(routes) {
        routes.mapNotNull { it.primaryConnectionId }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("API 中心", style = MaterialTheme.typography.titleLarge)
            IosSegmentedControl(
                options = listOf("快速配置", "任务路由", "监控统计"),
                selectedIndex = activeTab,
                onSelected = { activeTab = it },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("隐私脱敏网关", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (canonical.privacyMaskingEnabled) {
                            "已开启：向云端 AI 发送内容前自动替换水体、点位与地理名称，返回后无损还原。"
                        } else {
                            "已关闭：原样发送真实水体与点位名称给云端 AI（涉密项目可随时开启）。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = canonical.privacyMaskingEnabled,
                    onCheckedChange = { enabled -> save(canonical.copy(privacyMaskingEnabled = enabled)) },
                )
            }

            if (connections.isNotEmpty()) {
                Text(
                    "一键切换全局主服务（点选即同步至全部 6 项任务）：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    connections.forEach { conn ->
                        val isGlobal = conn.id == dominantPrimaryId && routes.all { it.primaryConnectionId == conn.id }
                        Surface(
                            modifier = Modifier.clickable { assignConnectionToAllTasks(conn.id) },
                            shape = MaterialTheme.shapes.large,
                            border = BorderStroke(
                                width = if (isGlobal) 1.5.dp else 0.5.dp,
                                color = if (isGlobal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                            color = if (isGlobal) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        ) {
                            val latencyTag = conn.lastLatencyMs?.takeIf { conn.lastHealthOk == true }?.let { " · ${it}ms" }.orEmpty()
                            Text(
                                "${if (isGlobal) "✓ " else ""}${conn.name.ifBlank { "未命名" }}$latencyTag",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isGlobal) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }

    if (activeTab == 0) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { creatingConnection = true },
                        modifier = Modifier.weight(1.1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) { Text("＋ 添加服务") }
                    OutlinedButton(
                        onClick = { connections.forEach { viewModel.checkSavedApiConnection(it.id) } },
                        enabled = connections.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) { Text("全部测速") }
                    OutlinedButton(
                        onClick = ::sortConnectionsByLatency,
                        enabled = connections.size >= 2,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    ) { Text("按延迟排序") }
                }

                if (connections.isEmpty()) {
                    Text(
                        "尚未添加服务。点击“＋ 添加服务”，选好厂商与模型后即可自动分配到全部任务。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                connections.forEachIndexed { index, connection ->
                    if (index > 0) IosHairlineDivider()
                    val assignedCount = routes.count { it.primaryConnectionId == connection.id }
                    ConnectionRow(
                        connection = connection,
                        assignedCount = assignedCount,
                        onTest = { viewModel.checkSavedApiConnection(connection.id) },
                        onClone = { cloneConnection(connection) },
                        onSetDefaultAll = { assignConnectionToAllTasks(connection.id) },
                        onEdit = { editingConnection = connection },
                        onDelete = { deleteTarget = connection },
                    )
                }
            }
        }

        ApilotInteropCard(settings = canonical, onImport = ::importApilotConnection)
    }

    if (activeTab == 1) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("主服务故障时自动切备用", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "仅在超时、限流(429)或 5xx 时切换，鉴权与模型错误不静默切换。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = canonical.apiAutoFallbackEnabled,
                        onCheckedChange = { enabled -> save(canonical.copy(apiAutoFallbackEnabled = enabled)) },
                    )
                }
                IosHairlineDivider()
                Text("精细任务路由（可为识图/报告单独指定模型）", style = MaterialTheme.typography.titleSmall)
                ApiTaskType.entries.forEachIndexed { index, task ->
                    if (index > 0) IosHairlineDivider()
                    val route = routes.firstOrNull { it.task == task } ?: ApiRoute(task = task)
                    val primary = connections.firstOrNull { it.id == route.primaryConnectionId }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(task.label(), style = MaterialTheme.typography.titleSmall)
                            val source = primary?.let { "${it.name.ifBlank { "未命名" }} / ${it.selectedModel.ifBlank { "未选模型" }}" } ?: "尚未分配服务"
                            Text(
                                "${route.mode.label()} · $source",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { editingRoute = route }) { Text("配置") }
                    }
                }
            }
        }
    }

    if (activeTab == 2) {
        val records = canonical.apiInvocationRecords
        val statsByModel = remember(records) {
            records.groupBy { "${it.connectionName.ifBlank { "服务" }} / ${it.model.ifBlank { "模型" }}" }
                .map { (key, list) ->
                    val okCount = list.count { it.ok }
                    val avgMs = list.mapNotNull { it.latencyMs }.takeIf { it.isNotEmpty() }?.average()?.toLong()
                    val fallbackCount = list.count { it.fallbackUsed }
                    Triple(key, "$okCount/${list.size} 成功（${(okCount * 100 / list.size.coerceAtLeast(1))}%）", "均值 ${avgMs?.let { "${it}ms" } ?: "—"} · 切备 $fallbackCount")
                }
                .sortedByDescending { it.first }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("服务健康度与成功率看板", style = MaterialTheme.typography.titleMedium)
                if (statsByModel.isEmpty()) {
                    Text("尚无调用数据。使用 AI 功能后将自动汇总各模型成功率与平均耗时。", style = MaterialTheme.typography.bodySmall)
                } else {
                    statsByModel.forEachIndexed { idx, (label, rate, timing) ->
                        if (idx > 0) IosHairlineDivider()
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$rate · $timing", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("最近调用明细（最多 20 条）", style = MaterialTheme.typography.titleMedium)
                    if (records.isNotEmpty()) {
                        TextButton(onClick = { save(canonical.copy(apiInvocationRecords = emptyList())) }) { Text("清除") }
                    }
                }
                if (records.isEmpty()) {
                    Text("暂无调用记录。", style = MaterialTheme.typography.bodySmall)
                } else {
                    records.takeLast(20).asReversed().forEach { record ->
                        val reason = if (!record.ok && record.message.isNotBlank()) "（${record.message.take(80)}）" else ""
                        Text(
                            "${record.task.label()} · ${record.connectionName} / ${record.model} · ${if (record.ok) "成功" else "失败"}${record.latencyMs?.let { " · ${it}ms" }.orEmpty()}${if (record.fallbackUsed) " · 已切备" else ""}$reason",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (record.ok) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }

    if (creatingConnection || editingConnection != null) {
        ApiConnectionEditorDialog(
            existing = editingConnection,
            onDismiss = {
                creatingConnection = false
                editingConnection = null
            },
            onSave = {
                replaceConnection(it)
                creatingConnection = false
                editingConnection = null
            },
        )
    }

    editingRoute?.let { route ->
        ApiRouteEditorDialog(
            route = route,
            connections = connections,
            onDismiss = { editingRoute = null },
            onSave = {
                replaceRoute(it)
                editingRoute = null
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除服务连接") },
            text = { Text("删除“${target.name.ifBlank { target.baseUrl }}”后，引用它的任务会变为未分配。不会删除历史调用记录。") },
            confirmButton = {
                TextButton(onClick = {
                    val routesWithoutTarget = canonical.apiRoutes.map { route ->
                        route.copy(
                            primaryConnectionId = route.primaryConnectionId.takeUnless { it == target.id },
                            fallbackConnectionId = route.fallbackConnectionId.takeUnless { it == target.id },
                            secondaryConnectionId = route.secondaryConnectionId.takeUnless { it == target.id },
                        )
                    }
                    save(canonical.copy(apiConnections = canonical.apiConnections.filterNot { it.id == target.id }, apiRoutes = routesWithoutTarget))
                    deleteTarget = null
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ConnectionRow(
    connection: ApiConnection,
    assignedCount: Int,
    onTest: () -> Unit,
    onClone: () -> Unit,
    onSetDefaultAll: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val badge = if (assignedCount > 0) "（已用于 $assignedCount 项任务）" else ""
        Text("${connection.name.ifBlank { "未命名服务" }}$badge", style = MaterialTheme.typography.titleSmall)
        Text(
            "${connection.selectedModel.ifBlank { "未选择模型" }} · ${connection.baseUrl.ifBlank { "未填写地址" }}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val paramSummary = buildList {
            connection.maxTokensOverride?.takeIf { it > 0 }?.let { add("上限 ${it} tok") }
            if (connection.temperature > 0.0) add("温度 ${connection.temperature}")
            if (connection.timeoutSec != 240) add("超时 ${connection.timeoutSec}s")
        }.joinToString(" · ")
        if (paramSummary.isNotBlank()) {
            Text("自定义参数：$paramSummary", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        val healthColor = when (connection.lastHealthOk) {
            true -> Color(0xFF34C759)
            false -> MaterialTheme.colorScheme.error
            null -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        val health = when (connection.lastHealthOk) {
            true -> "● 可用${connection.lastLatencyMs?.let { " · ${it}ms" }.orEmpty()}"
            false -> "● 失败 · ${connection.lastHealthMessage.orEmpty()}"
            null -> "○ 尚未测速"
        }
        Text(
            health,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = healthColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            OutlinedButton(onClick = onTest, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("测速") }
            OutlinedButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("编辑") }
            OutlinedButton(onClick = onClone, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("克隆") }
            OutlinedButton(onClick = onSetDefaultAll, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("设为默认") }
            TextButton(onClick = onDelete, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text("删除", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun ApiConnectionEditorDialog(
    existing: ApiConnection?,
    onDismiss: () -> Unit,
    onSave: (ApiConnection) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val client = remember { ChatCompletionClient() }
    var step by remember(existing?.id) { mutableStateOf(if (existing == null) 1 else 2) }
    val connectionId = remember(existing?.id) { existing?.id ?: newId() }
    var providerId by remember(existing?.id) { mutableStateOf(existing?.providerId ?: "custom") }
    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var baseUrl by remember(existing?.id) { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var apiKey by remember(existing?.id) { mutableStateOf(existing?.apiKey.orEmpty()) }
    var model by remember(existing?.id) { mutableStateOf(existing?.selectedModel.orEmpty()) }
    var models by remember(existing?.id) { mutableStateOf(emptyList<String>()) }
    var loading by remember(existing?.id) { mutableStateOf(false) }
    var status by remember(existing?.id) { mutableStateOf<String?>(existing?.lastHealthMessage) }
    var healthOk by remember(existing?.id) { mutableStateOf(existing?.lastHealthOk) }
    var healthLatency by remember(existing?.id) { mutableStateOf(existing?.lastLatencyMs) }
    var checkedAt by remember(existing?.id) { mutableStateOf(existing?.lastCheckedAt) }
    var revealKey by remember(existing?.id) { mutableStateOf(false) }
    var capabilities by remember(existing?.id) { mutableStateOf(existing?.capabilities.orEmpty()) }
    var capabilityVerifiedAt by remember(existing?.id) { mutableStateOf(existing?.capabilityVerifiedAt) }
    var maxTokensText by remember(existing?.id) { mutableStateOf(existing?.maxTokensOverride?.toString().orEmpty()) }
    var temperatureText by remember(existing?.id) { mutableStateOf(existing?.temperature?.takeIf { it > 0.0 }?.toString().orEmpty()) }
    var timeoutSecText by remember(existing?.id) { mutableStateOf((existing?.timeoutSec ?: 240).toString()) }
    var advancedParamsOpen by remember(existing?.id) { mutableStateOf(false) }
    var providerQuery by remember(existing?.id) { mutableStateOf("") }
    var modelPickerOpen by remember(existing?.id) { mutableStateOf(false) }

    val preset = ApiProviderPresets.entries.firstOrNull { it.id == providerId }
    fun draft(): ApiConnection = ApiConnection(
        id = connectionId,
        name = name.trim().ifBlank { preset?.name ?: "自定义服务" },
        providerId = providerId,
        baseUrl = baseUrl.trim(),
        selectedModel = model.trim(),
        modelIds = emptyList(),
        apiKeyRef = existing?.apiKeyRef.orEmpty(),
        apiKey = apiKey,
        lastModelsAt = null,
        capabilities = capabilities,
        capabilityVerifiedAt = capabilityVerifiedAt,
        lastHealthOk = healthOk,
        lastHealthMessage = status,
        lastLatencyMs = healthLatency,
        lastCheckedAt = checkedAt,
        riskAcknowledged = existing?.riskAcknowledged == true || !isMimoTokenPlanUrl(baseUrl),
        maxTokensOverride = maxTokensText.trim().toIntOrNull()?.takeIf { it > 0 },
        temperature = temperatureText.trim().toDoubleOrNull()?.coerceIn(0.0, 2.0) ?: 0.0,
        timeoutSec = timeoutSecText.trim().toIntOrNull()?.coerceIn(30, 600) ?: 240,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "添加服务（$step / 2）" else "编辑服务") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (step == 1) {
                    Text("选择连接方案", style = MaterialTheme.typography.titleSmall)
                    Text("模板只填入厂商与兼容地址，不固化模型名；模型实时从你的账号获取。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = providerQuery,
                        onValueChange = { providerQuery = it },
                        singleLine = true,
                        label = { Text("搜索厂商") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val query = providerQuery.trim()
                    val visible = ApiProviderPresets.entries.filter { candidate ->
                        query.isBlank() || candidate.name.contains(query, ignoreCase = true) || candidate.description.contains(query, ignoreCase = true)
                    }
                    ApiProviderGroup.entries.forEach { group ->
                        val candidates = visible.filter { it.group == group }
                        if (candidates.isNotEmpty()) {
                            Text(group.label(), style = MaterialTheme.typography.labelLarge)
                            candidates.forEach { candidate ->
                                OutlinedButton(
                                    onClick = {
                                        providerId = candidate.id
                                        name = candidate.name
                                        baseUrl = candidate.baseUrl
                                        step = 2
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(candidate.name) }
                                Text(candidate.description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                } else {
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("服务名称") })
                    OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, singleLine = true, label = { Text("Base URL（OpenAI 兼容）") })
                    if (isInsecurePlainHttpUrl(baseUrl)) {
                        Text(
                            "安全提示：当前地址为明文 HTTP（非局域网），API Key 存在明文传输风险，建议改用 https://。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        singleLine = true,
                        label = { Text("API Key") },
                        visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = { TextButton(onClick = { revealKey = !revealKey }) { Text(if (revealKey) "隐藏" else "显示") } },
                    )
                    if (isMimoTokenPlanUrl(baseUrl)) {
                        Text(
                            "MiMo Token Plan 可能不适用于非编程自定义应用，存在停服或 Key 风险。继续保存即表示已了解风险。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    loading = true
                                    val result = client.listModels(draft().toConfig())
                                    val fetched = stableModelIds(result.models)
                                    models = fetched
                                    val selectedFromList = fetched.firstOrNull { it.equals(model.trim(), ignoreCase = true) }
                                    when {
                                        fetched.isEmpty() -> status = result.message
                                        selectedFromList != null -> {
                                            model = selectedFromList
                                            status = "${result.message}；保留当前模型：$selectedFromList"
                                        }
                                        model.isBlank() -> {
                                            val suggestion = recommendedModel(fetched, "")
                                            model = suggestion.orEmpty()
                                            status = "${result.message}；已智能推荐：${suggestion ?: "无"}。"
                                        }
                                        else -> status = "${result.message}；保留当前手动模型。"
                                    }
                                    loading = false
                                }
                            },
                            enabled = baseUrl.isNotBlank() && !loading,
                            modifier = Modifier.weight(1f),
                        ) { Text(if (loading) "获取中…" else "获取模型") }
                        OutlinedButton(
                            onClick = { modelPickerOpen = true },
                            enabled = models.isNotEmpty() && !loading,
                            modifier = Modifier.weight(1f),
                        ) { Text("选择模型") }
                    }
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        singleLine = true,
                        label = { Text("模型名称") },
                        placeholder = { Text("先获取模型，或直接手动填写") },
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                loading = true
                                val start = System.currentTimeMillis()
                                val result = client.check(draft().toConfig(), "请只回复：OK", maxTokens = 8)
                                healthOk = result.ok
                                if (result.ok) {
                                    capabilities = capabilities + ApiCapability.Text
                                    capabilityVerifiedAt = nowIso()
                                }
                                healthLatency = (System.currentTimeMillis() - start).coerceAtLeast(0L)
                                checkedAt = nowIso()
                                status = "${result.message}（${healthLatency}ms）"
                                loading = false
                            }
                        },
                        enabled = baseUrl.isNotBlank() && model.isNotBlank() && !loading,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("测试连接与延迟") }
                    status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

                    TextButton(
                        onClick = { advancedParamsOpen = !advancedParamsOpen },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (advancedParamsOpen) "收起高级参数（Tokens / 温度 / 超时 / 能力）" else "展开高级参数（可选：Tokens / 温度 / 超时）") }

                    GlassContent(visible = advancedParamsOpen) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = maxTokensText,
                                onValueChange = { maxTokensText = it },
                                singleLine = true,
                                label = { Text("最大输出 Tokens（留空按任务默认最高 64K）") },
                                placeholder = { Text("例如：16384 或 65536") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = temperatureText,
                                    onValueChange = { temperatureText = it },
                                    singleLine = true,
                                    label = { Text("温度 (0~1)") },
                                    placeholder = { Text("0.0") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = timeoutSecText,
                                    onValueChange = { timeoutSecText = it },
                                    singleLine = true,
                                    label = { Text("超时 (秒)") },
                                    placeholder = { Text("240") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            val hints = suggestedCapabilities(model)
                            if (hints.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        capabilities = capabilities + hints
                                        capabilityVerifiedAt = nowIso()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("一键标记推荐能力（${hints.joinToString("/") { it.label() }}）") }
                            }
                            ApiCapability.entries.forEach { capability ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(capability.label(), style = MaterialTheme.typography.bodySmall)
                                    Switch(
                                        checked = capability in capabilities,
                                        onCheckedChange = { checked ->
                                            capabilities = if (checked) capabilities + capability else capabilities - capability
                                            capabilityVerifiedAt = nowIso()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (step == 2 && existing == null) TextButton(onClick = { step = 1 }) { Text("上一步") }
                TextButton(onClick = { onSave(draft()) }, enabled = baseUrl.isNotBlank() && model.isNotBlank()) { Text("保存") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )

    if (modelPickerOpen) {
        ModelPickerDialog(
            models = models,
            selected = model,
            onDismiss = { modelPickerOpen = false },
            onSelect = {
                model = it
                status = "已选择模型：$it"
                modelPickerOpen = false
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModelPickerDialog(
    models: List<String>,
    selected: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var fullModelName by remember { mutableStateOf<String?>(null) }
    val visible = stableModelIds(models).filter { it.contains(query.trim(), ignoreCase = true) }
    val recommendation = recommendedModel(models, "")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择模型") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "智能推荐：${recommendation ?: "无"}。长按候选项可查看完整名称。",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("搜索模型") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    visible.forEach { item ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onSelect(item) },
                                    onLongClick = { fullModelName = item },
                                ),
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline),
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            Text(
                                if (item.equals(selected.trim(), ignoreCase = true)) "✓ $item" else item,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (visible.isEmpty()) Text("没有匹配的模型", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )

    fullModelName?.let { name ->
        AlertDialog(
            onDismissRequest = { fullModelName = null },
            title = { Text("模型完整名称") },
            text = { SelectionContainer { Text(name) } },
            confirmButton = { TextButton(onClick = { fullModelName = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun ApiRouteEditorDialog(
    route: ApiRoute,
    connections: List<ApiConnection>,
    onDismiss: () -> Unit,
    onSave: (ApiRoute) -> Unit,
) {
    var mode by remember(route.task) { mutableStateOf(route.mode) }
    var primary by remember(route.task) { mutableStateOf(route.primaryConnectionId) }
    var fallback by remember(route.task) { mutableStateOf(route.fallbackConnectionId) }
    var secondary by remember(route.task) { mutableStateOf(route.secondaryConnectionId) }
    val eligible = connections
    fun name(id: String?): String = connections.firstOrNull { it.id == id }?.name?.ifBlank { "未命名服务" } ?: "未分配"
    fun optionLabel(c: ApiConnection): String {
        val base = c.name.ifBlank { c.baseUrl }
        val modelTag = c.selectedModel.takeIf { it.isNotBlank() }?.let { " / $it" }.orEmpty()
        return "$base$modelTag"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${route.task.label()} 路由") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("自动切换仅在超时、限流或 5xx 时使用备用服务。", style = MaterialTheme.typography.bodySmall)
                RoutePicker("调用方式：${mode.label()}", ApiRouteMode.entries.map { it.label() to { mode = it } })
                RoutePicker("主服务：${name(primary)}", eligible.map { optionLabel(it) to { primary = it.id } })
                if (mode == ApiRouteMode.Automatic || mode == ApiRouteMode.Dual) {
                    RoutePicker("备用服务：${name(fallback)}", eligible.filter { it.id != primary }.map { optionLabel(it) to { fallback = it.id } })
                }
                if (mode == ApiRouteMode.Dual) {
                    Text("双 API 会并行调用两个服务，可能增加费用与耗时。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    RoutePicker("第二服务：${name(secondary)}", eligible.filter { it.id != primary }.map { optionLabel(it) to { secondary = it.id } })
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(route.copy(mode = mode, primaryConnectionId = primary, fallbackConnectionId = fallback, secondaryConnectionId = secondary)) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun RoutePicker(
    label: String,
    entries: List<Pair<String, () -> Unit>>,
) {
    var pickerOpen by remember(label) { mutableStateOf(false) }
    OutlinedButton(onClick = { pickerOpen = true }, modifier = Modifier.fillMaxWidth()) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    if (pickerOpen) {
        OptionPickerDialog(
            title = label.substringBefore('：'),
            entries = entries,
            onDismiss = { pickerOpen = false },
            onSelect = { action ->
                action()
                pickerOpen = false
            },
        )
    }
}

@Composable
private fun OptionPickerDialog(
    title: String,
    entries: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
    onSelect: (() -> Unit) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                entries.forEach { (name, action) ->
                    OutlinedButton(onClick = { onSelect(action) }, modifier = Modifier.fillMaxWidth()) {
                        Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (entries.isEmpty()) Text("没有可选项", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun ApiCapability.label(): String = when (this) {
    ApiCapability.Text -> "文本"
    ApiCapability.Vision -> "图片"
    ApiCapability.StructuredJson -> "结构化 JSON"
    ApiCapability.LongContext -> "长上下文"
}
