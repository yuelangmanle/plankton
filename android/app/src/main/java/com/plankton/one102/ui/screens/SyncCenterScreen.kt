package com.plankton.one102.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.plankton.one102.data.sync.SyncChannelType
import com.plankton.one102.domain.sync.ConflictChoice
import com.plankton.one102.domain.sync.SyncCategory
import com.plankton.one102.domain.sync.SyncDiffEngine
import com.plankton.one102.domain.sync.SyncDiffEntry
import com.plankton.one102.domain.sync.SyncDiffStatus
import com.plankton.one102.ui.SyncCenterViewModel
import com.plankton.one102.ui.SyncRole
import com.plankton.one102.ui.components.GlassBackground
import com.plankton.one102.ui.components.GlassCard
import com.plankton.one102.ui.theme.LocalDensityTokens

private enum class DiffStatusFilter(val label: String) {
    ACTIONABLE("待处理"),
    CONFLICT("仅冲突"),
    REMOTE_ONLY("仅对方有"),
    LOCAL_ONLY("仅本机有"),
    IDENTICAL("已一致跳过"),
    ALL("全部"),
}

@Composable
fun SyncCenterScreen(
    padding: PaddingValues,
    onDataSynced: () -> Unit = {},
    syncViewModel: SyncCenterViewModel = viewModel(),
) {
    val context = LocalContext.current
    val tokens = LocalDensityTokens.current
    val state by syncViewModel.uiState.collectAsStateWithLifecycle()

    var categoryFilter by remember { mutableStateOf<SyncCategory?>(null) }
    var statusFilter by remember { mutableStateOf(DiffStatusFilter.ACTIONABLE) }

    val btPermissions = remember {
        arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
        )
    }
    var hasBtPermission by remember {
        mutableStateOf(
            btPermissions.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            },
        )
    }
    val btPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        hasBtPermission = granted.values.all { it }
        if (hasBtPermission) {
            syncViewModel.refreshBluetoothPairedDevices()
        } else {
            Toast.makeText(context, "需要授予“附近设备（蓝牙）”权限才能使用蓝牙直连同步", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(state.channel, state.role, hasBtPermission) {
        if (state.channel == SyncChannelType.BLUETOOTH && hasBtPermission && state.role == SyncRole.CLIENT) {
            syncViewModel.refreshBluetoothPairedDevices()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            syncViewModel.stopLanDiscovery()
        }
    }

    val diffSummary = remember(state.diffEntries) { SyncDiffEngine.summarize(state.diffEntries) }
    val filteredEntries = remember(state.diffEntries, categoryFilter, statusFilter) {
        state.diffEntries.filter { e ->
            val catOk = categoryFilter == null || e.category == categoryFilter
            val statusOk = when (statusFilter) {
                DiffStatusFilter.ACTIONABLE -> e.status != SyncDiffStatus.IDENTICAL
                DiffStatusFilter.CONFLICT -> e.status == SyncDiffStatus.CONFLICT
                DiffStatusFilter.REMOTE_ONLY -> e.status == SyncDiffStatus.REMOTE_ONLY
                DiffStatusFilter.LOCAL_ONLY -> e.status == SyncDiffStatus.LOCAL_ONLY
                DiffStatusFilter.IDENTICAL -> e.status == SyncDiffStatus.IDENTICAL
                DiffStatusFilter.ALL -> true
            }
            catOk && statusOk
        }
    }

    GlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(tokens.sectionGap),
        ) {
            Text("数据同步中心", style = MaterialTheme.typography.titleLarge)
            Text(
                "双机离线互传：支持数据集、分类库、别名库与平均湿重（含全部自定义库）。系统先比对内容哈希，完全一致自动跳过，存在差异由你逐条抉择，绝不传输 API Key。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
            )

            // 1. 通道与角色切换
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(tokens.blockPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("1. 选择连接方式与本机角色", style = MaterialTheme.typography.titleMedium)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SyncChannelType.entries.forEach { ch ->
                            val selected = state.channel == ch
                            FilterChip(
                                selected = selected,
                                onClick = { syncViewModel.setChannel(ch) },
                                label = { Text(ch.label) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (ch == SyncChannelType.LAN_OR_HOTSPOT) Icons.Outlined.Wifi else Icons.Outlined.Bluetooth,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SyncRole.entries.forEach { r ->
                            FilterChip(
                                selected = state.role == r,
                                onClick = { syncViewModel.setRole(r) },
                                label = { Text(r.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Text(
                        when (state.channel) {
                            SyncChannelType.LAN_OR_HOTSPOT ->
                                "提示：两台手机连入同一 Wi-Fi，或由其中一台手机开启个人热点供另一台连接即可，速度最快（1–2 秒完成）。"
                            SyncChannelType.BLUETOOTH ->
                                "提示：无需 Wi-Fi 或热点。请先在系统蓝牙设置中将两台手机配对，再在一台点击「开启蓝牙主机」，另一台选择该设备连接。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.68f),
                    )
                }
            }

            // 2. 主机模式 or 客户端模式
            if (state.role == SyncRole.HOST) {
                HostPanel(
                    state = state,
                    hasBtPermission = hasBtPermission,
                    onRequestBtPermission = { btPermissionLauncher.launch(btPermissions) },
                    onStartHost = { syncViewModel.startHost() },
                    onStopHost = { syncViewModel.stopHost() },
                    onRegeneratePin = { syncViewModel.regeneratePin() },
                    onRefreshIp = { syncViewModel.refreshLocalAddresses() },
                    onCopyCode = { code ->
                        copyToClipboard(context, "浮游动物同步口令", code)
                        Toast.makeText(context, "已复制连接口令，可发给另一台手机粘贴", Toast.LENGTH_SHORT).show()
                    },
                )
            } else {
                ClientConnectPanel(
                    state = state,
                    hasBtPermission = hasBtPermission,
                    onRequestBtPermission = { btPermissionLauncher.launch(btPermissions) },
                    onStartLanScan = { syncViewModel.startLanDiscovery() },
                    onStopLanScan = { syncViewModel.stopLanDiscovery() },
                    onSelectLanPeer = { syncViewModel.selectLanPeer(it) },
                    onRefreshBtPeers = { syncViewModel.refreshBluetoothPairedDevices() },
                    onSelectBtPeer = { syncViewModel.selectBluetoothPeer(it) },
                    onManualHostChange = { syncViewModel.updateManualHost(it) },
                    onManualPortChange = { syncViewModel.updateManualPort(it) },
                    onManualPinChange = { syncViewModel.updateManualPin(it) },
                    onPasteCode = {
                        val pasted = readFromClipboard(context)
                        if (pasted.isNullOrBlank() || !syncViewModel.applyConnectionCode(pasted)) {
                            Toast.makeText(context, "剪贴板中没有有效的同步口令或 IP 地址", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onConnectAndCompare = { syncViewModel.connectAndCompare() },
                )
            }

            // 状态/错误反馈
            if (state.busy) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        Text(state.busyHint.ifBlank { "处理中…" }, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            state.errorMessage?.let { err ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        err,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }

            state.statusMessage?.let { msg ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                ) {
                    Text(
                        msg,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            // 3. 差异比对与人工抉择工作台
            if (state.role == SyncRole.CLIENT && state.connectedPeerName != null) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(tokens.blockPadding),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "3. 比对结果与选择性同步",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    "已连接：${state.connectedPeerName}" +
                                        (state.connectedPeerAppVersion?.let { "（v$it）" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                )
                            }
                            TextButton(
                                enabled = !state.busy,
                                onClick = { syncViewModel.connectAndCompare() },
                            ) { Text("重新比对") }
                        }

                        // 统计概览条
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            StatPill("冲突", diffSummary.conflicts, Color(0xFFD93025), Modifier.weight(1f))
                            StatPill("对方有", diffSummary.remoteOnly, Color(0xFF007AFF), Modifier.weight(1f))
                            StatPill("本机有", diffSummary.localOnly, Color(0xFF5856D6), Modifier.weight(1f))
                            StatPill("已一致", diffSummary.identical, Color(0xFF2E7D32), Modifier.weight(1f))
                        }

                        // 类别筛选
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChip(
                                selected = categoryFilter == null,
                                onClick = { categoryFilter = null },
                                label = { Text("全部分类") },
                            )
                            SyncCategory.entries.forEach { cat ->
                                val count = state.diffEntries.count { it.category == cat }
                                if (count > 0) {
                                    FilterChip(
                                        selected = categoryFilter == cat,
                                        onClick = { categoryFilter = if (categoryFilter == cat) null else cat },
                                        label = { Text("${cat.label} ($count)") },
                                    )
                                }
                            }
                        }

                        // 状态筛选
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            DiffStatusFilter.entries.forEach { f ->
                                FilterChip(
                                    selected = statusFilter == f,
                                    onClick = { statusFilter = f },
                                    label = { Text(f.label) },
                                )
                            }
                        }

                        // 批量冲突决策工具栏
                        if (diffSummary.conflicts > 0) {
                            Text(
                                "冲突批量抉择（未决定 ${diffSummary.undecidedConflicts} 项）：",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedButton(onClick = { syncViewModel.resolveAllConflictsByNewer() }) {
                                    Text("全部以较新为准")
                                }
                                OutlinedButton(onClick = { syncViewModel.resolveAllConflicts(ConflictChoice.USE_REMOTE) }) {
                                    Text("全部采用对方")
                                }
                                OutlinedButton(onClick = { syncViewModel.resolveAllConflicts(ConflictChoice.KEEP_LOCAL) }) {
                                    Text("全部保留本机")
                                }
                                OutlinedButton(onClick = { syncViewModel.resolveAllConflicts(ConflictChoice.KEEP_BOTH_COPY) }) {
                                    Text("全部另存副本")
                                }
                            }
                        }

                        // 批量勾选工具栏
                        if (diffSummary.remoteOnly > 0 || diffSummary.localOnly > 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (diffSummary.remoteOnly > 0) {
                                    TextButton(onClick = { syncViewModel.setSelectionForStatus(SyncDiffStatus.REMOTE_ONLY, true, categoryFilter) }) {
                                        Text("全选拉取对方")
                                    }
                                    TextButton(onClick = { syncViewModel.setSelectionForStatus(SyncDiffStatus.REMOTE_ONLY, false, categoryFilter) }) {
                                        Text("取消拉取")
                                    }
                                }
                                if (diffSummary.localOnly > 0) {
                                    TextButton(onClick = { syncViewModel.setSelectionForStatus(SyncDiffStatus.LOCAL_ONLY, true, categoryFilter) }) {
                                        Text("全选推送本机")
                                    }
                                    TextButton(onClick = { syncViewModel.setSelectionForStatus(SyncDiffStatus.LOCAL_ONLY, false, categoryFilter) }) {
                                        Text("取消推送")
                                    }
                                }
                            }
                        }

                        // 执行同步主按钮
                        Button(
                            enabled = !state.busy &&
                                diffSummary.undecidedConflicts == 0 &&
                                (diffSummary.selectedPull > 0 || diffSummary.selectedPush > 0),
                            onClick = { syncViewModel.executeSync(onCompleted = onDataSynced) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            val btnText = when {
                                diffSummary.undecidedConflicts > 0 ->
                                    "请先处理剩余 ${diffSummary.undecidedConflicts} 项冲突"
                                diffSummary.selectedPull == 0 && diffSummary.selectedPush == 0 ->
                                    "当前无需变更（两侧数据已同步或未勾选）"
                                else ->
                                    "执行同步（拉取 ${diffSummary.selectedPull} · 推送 ${diffSummary.selectedPush}）"
                            }
                            Text(btnText)
                        }

                        // 条目明细列表（最多渲染前 120 条避免极端大库卡顿）
                        if (filteredEntries.isEmpty()) {
                            Text(
                                if (diffSummary.total == 0) "两台设备当前均无同步条目。" else "当前筛选条件下暂无条目。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
                            )
                        } else {
                            val shown = filteredEntries.take(120)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                shown.forEach { entry ->
                                    SyncDiffEntryCard(
                                        entry = entry,
                                        onToggleSelect = { syncViewModel.toggleEntrySelection(entry.uniqueId) },
                                        onPickConflictChoice = { choice -> syncViewModel.setConflictChoice(entry.uniqueId, choice) },
                                    )
                                }
                            }
                            if (filteredEntries.size > shown.size) {
                                Text(
                                    "仅展示前 ${shown.size} 条（共 ${filteredEntries.size} 条），可用上方分类/状态筛选精确定位，或使用一键批量抉择。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun HostPanel(
    state: com.plankton.one102.ui.SyncCenterUiState,
    hasBtPermission: Boolean,
    onRequestBtPermission: () -> Unit,
    onStartHost: () -> Unit,
    onStopHost: () -> Unit,
    onRegeneratePin: () -> Unit,
    onRefreshIp: () -> Unit,
    onCopyCode: (String) -> Unit,
) {
    val tokens = LocalDensityTokens.current
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(tokens.blockPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("2. 主机等待连接", style = MaterialTheme.typography.titleMedium)

            if (state.channel == SyncChannelType.BLUETOOTH && !hasBtPermission) {
                Text(
                    "使用蓝牙直连前，需要先授予「附近设备（蓝牙）」权限。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = onRequestBtPermission, modifier = Modifier.fillMaxWidth()) {
                    Text("授予蓝牙连接权限")
                }
                return@Column
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("6 位同步配对码", style = MaterialTheme.typography.labelMedium)
                        if (!state.hostRunning) {
                            TextButton(onClick = onRegeneratePin) { Text("换一个") }
                        }
                    }
                    Text(
                        state.hostPin.chunked(3).joinToString(" "),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (state.channel == SyncChannelType.LAN_OR_HOTSPOT) {
                        val ipText = if (state.localIpv4List.isEmpty()) {
                            "未检测到局域网/热点 IP（请先连 Wi-Fi 或开热点）"
                        } else {
                            state.localIpv4List.joinToString(" / ") { "$it:${state.hostPort}" }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "本机地址：$ipText",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onRefreshIp) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "刷新 IP", modifier = Modifier.size(16.dp))
                            }
                        }
                        state.primaryConnectionCode?.let { code ->
                            OutlinedButton(
                                onClick = { onCopyCode(code) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("复制一键连接口令")
                            }
                        }
                    } else {
                        Text(
                            "本机蓝牙名：${state.deviceName}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            if (state.hostRunning) {
                OutlinedButton(onClick = onStopHost, modifier = Modifier.fillMaxWidth()) {
                    Text("停止主机等待")
                }
            } else {
                Button(onClick = onStartHost, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (state.channel == SyncChannelType.LAN_OR_HOTSPOT) {
                            "开启局域网 / 热点主机"
                        } else {
                            "开启蓝牙直连主机"
                        },
                    )
                }
            }

            if (state.hostLogs.isNotEmpty()) {
                Text("连接动态", style = MaterialTheme.typography.labelMedium)
                state.hostLogs.take(6).forEach { log ->
                    Text(
                        "• $log",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClientConnectPanel(
    state: com.plankton.one102.ui.SyncCenterUiState,
    hasBtPermission: Boolean,
    onRequestBtPermission: () -> Unit,
    onStartLanScan: () -> Unit,
    onStopLanScan: () -> Unit,
    onSelectLanPeer: (com.plankton.one102.data.sync.LanPeerInfo) -> Unit,
    onRefreshBtPeers: () -> Unit,
    onSelectBtPeer: (com.plankton.one102.data.sync.BluetoothPeerInfo) -> Unit,
    onManualHostChange: (String) -> Unit,
    onManualPortChange: (String) -> Unit,
    onManualPinChange: (String) -> Unit,
    onPasteCode: () -> Unit,
    onConnectAndCompare: () -> Unit,
) {
    val tokens = LocalDensityTokens.current
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(tokens.blockPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("2. 发现并连接对方主机", style = MaterialTheme.typography.titleMedium)

            if (state.channel == SyncChannelType.LAN_OR_HOTSPOT) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = if (state.lanDiscoveryActive) onStopLanScan else onStartLanScan,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (state.lanDiscoveryActive) "停止扫描" else "自动扫描设备")
                    }
                    OutlinedButton(
                        onClick = onPasteCode,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("粘贴连接口令")
                    }
                }

                if (state.discoveredLanPeers.isNotEmpty()) {
                    Text("已发现的局域网/热点主机（点选填入）：", style = MaterialTheme.typography.labelMedium)
                    state.discoveredLanPeers.forEach { peer ->
                        val selected = state.manualHost == peer.host && state.manualPort == peer.port.toString()
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectLanPeer(peer) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                width = if (selected) 1.dp else 0.5.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFD1D1D6),
                            ),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(peer.serviceName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${peer.host}:${peer.port}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                )
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = state.manualHost,
                        onValueChange = onManualHostChange,
                        label = { Text("对方 IP（如 192.168.43.1）") },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                    OutlinedTextField(
                        value = state.manualPort,
                        onValueChange = onManualPortChange,
                        label = { Text("端口") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                if (!hasBtPermission) {
                    Text(
                        "使用蓝牙直连前，需要先授予「附近设备（蓝牙）」权限。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = onRequestBtPermission, modifier = Modifier.fillMaxWidth()) {
                        Text("授予蓝牙连接权限")
                    }
                    return@Column
                }

                OutlinedButton(onClick = onRefreshBtPeers, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("刷新已配对蓝牙设备")
                }

                if (state.bluetoothPairedPeers.isNotEmpty()) {
                    Text("选择目标蓝牙设备：", style = MaterialTheme.typography.labelMedium)
                    state.bluetoothPairedPeers.forEach { peer ->
                        val selected = state.selectedBluetoothPeer?.address == peer.address
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectBtPeer(peer) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                width = if (selected) 1.dp else 0.5.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFD1D1D6),
                            ),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(peer.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    peer.address,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = state.manualPin,
                onValueChange = onManualPinChange,
                label = { Text("对方屏幕上的 6 位配对码") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                enabled = !state.busy,
                onClick = onConnectAndCompare,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("连接并比对数据清单")
            }
        }
    }
}

@Composable
private fun StatPill(label: String, count: Int, accent: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.1f),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                count.toString(),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = accent,
            )
            Text(label, style = MaterialTheme.typography.labelSmall, color = accent)
        }
    }
}

@Composable
private fun SyncDiffEntryCard(
    entry: SyncDiffEntry,
    onToggleSelect: () -> Unit,
    onPickConflictChoice: (ConflictChoice) -> Unit,
) {
    val badgeColor = when (entry.status) {
        SyncDiffStatus.CONFLICT -> Color(0xFFD93025)
        SyncDiffStatus.REMOTE_ONLY -> Color(0xFF007AFF)
        SyncDiffStatus.LOCAL_ONLY -> Color(0xFF5856D6)
        SyncDiffStatus.IDENTICAL -> Color(0xFF2E7D32)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.UNDECIDED) 1.dp else 0.5.dp,
            color = if (entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.UNDECIDED) {
                Color(0xFFD93025)
            } else {
                Color(0xFFE0E0E5)
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entry.status == SyncDiffStatus.REMOTE_ONLY || entry.status == SyncDiffStatus.LOCAL_ONLY) {
                    Checkbox(
                        checked = entry.selected,
                        onCheckedChange = { onToggleSelect() },
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "[${entry.category.label}] ${entry.displayName}",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (entry.status != SyncDiffStatus.CONFLICT) {
                        val sub = entry.remote?.subtitle?.ifBlank { null }
                            ?: entry.local?.subtitle?.ifBlank { null }
                            ?: ""
                        if (sub.isNotBlank()) {
                            Text(
                                sub,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.12f),
                ) {
                    Text(
                        when (entry.status) {
                            SyncDiffStatus.REMOTE_ONLY -> if (entry.selected) "将拉取" else "不拉取"
                            SyncDiffStatus.LOCAL_ONLY -> if (entry.selected) "将推送" else "不推送"
                            SyncDiffStatus.CONFLICT -> entry.conflictChoice.label
                            SyncDiffStatus.IDENTICAL -> "一致跳过"
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                    )
                }
            }

            if (entry.status == SyncDiffStatus.CONFLICT) {
                val localInfo = entry.local
                val remoteInfo = entry.remote
                Text(
                    "本机：${localInfo?.subtitle.orEmpty().ifBlank { "—" }}（${formatShortTime(localInfo?.updatedAt)}）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                )
                Text(
                    "对方：${remoteInfo?.subtitle.orEmpty().ifBlank { "—" }}（${formatShortTime(remoteInfo?.updatedAt)}）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        ConflictChoice.KEEP_LOCAL to "保留本机",
                        ConflictChoice.USE_REMOTE to "采用对方",
                        ConflictChoice.KEEP_BOTH_COPY to "另存副本",
                    ).forEach { (choice, text) ->
                        FilterChip(
                            selected = entry.conflictChoice == choice,
                            onClick = { onPickConflictChoice(choice) },
                            label = { Text(text, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

private fun formatShortTime(iso: String?): String {
    if (iso.isNullOrBlank()) return "无时间"
    return iso.replace('T', ' ').take(16)
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun readFromClipboard(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
}
