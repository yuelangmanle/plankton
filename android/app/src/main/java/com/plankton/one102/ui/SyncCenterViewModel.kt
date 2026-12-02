package com.plankton.one102.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.plankton.one102.BuildConfig
import com.plankton.one102.PlanktonApplication
import com.plankton.one102.data.sync.BluetoothPeerInfo
import com.plankton.one102.data.sync.BluetoothSyncClient
import com.plankton.one102.data.sync.BluetoothSyncServer
import com.plankton.one102.data.sync.LanNsdHelper
import com.plankton.one102.data.sync.LanPeerInfo
import com.plankton.one102.data.sync.LanSyncClient
import com.plankton.one102.data.sync.LanSyncServer
import com.plankton.one102.data.sync.SyncChannelType
import com.plankton.one102.data.sync.SyncCodec
import com.plankton.one102.data.sync.SyncPeerClient
import com.plankton.one102.domain.sync.ConflictChoice
import com.plankton.one102.domain.sync.SyncApplyResult
import com.plankton.one102.domain.sync.SyncCategory
import com.plankton.one102.domain.sync.SyncDiffEngine
import com.plankton.one102.domain.sync.SyncDiffEntry
import com.plankton.one102.domain.sync.SyncDiffStatus
import com.plankton.one102.domain.sync.SyncPullRequest
import com.plankton.one102.domain.sync.SyncPushRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SyncRole(val label: String) {
    CLIENT("连接对方并比对"),
    HOST("作为主机等待连接"),
}

data class SyncCenterUiState(
    val channel: SyncChannelType = SyncChannelType.LAN_OR_HOTSPOT,
    val role: SyncRole = SyncRole.CLIENT,
    val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    // Host state
    val hostRunning: Boolean = false,
    val hostPin: String = SyncCodec.generateSixDigitPin(),
    val hostPort: Int = 18625,
    val localIpv4List: List<String> = emptyList(),
    val hostLogs: List<String> = emptyList(),
    // Discovery & peer inputs
    val lanDiscoveryActive: Boolean = false,
    val discoveredLanPeers: List<LanPeerInfo> = emptyList(),
    val bluetoothPairedPeers: List<BluetoothPeerInfo> = emptyList(),
    val selectedBluetoothPeer: BluetoothPeerInfo? = null,
    val manualHost: String = "",
    val manualPort: String = "18625",
    val manualPin: String = "",
    // Diff & execution state
    val busy: Boolean = false,
    val busyHint: String = "",
    val connectedPeerName: String? = null,
    val connectedPeerAppVersion: String? = null,
    val diffEntries: List<SyncDiffEntry> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val lastApplyResult: SyncApplyResult? = null,
) {
    val primaryConnectionCode: String?
        get() {
            val ip = localIpv4List.firstOrNull() ?: return null
            return "plankton-sync://$ip:$hostPort?pin=$hostPin"
        }
}

class SyncCenterViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as PlanktonApplication
    private val snapshotRepo = app.syncSnapshotRepository
    private val nsdHelper = LanNsdHelper(application)

    private var lanServer: LanSyncServer? = null
    private var btServer: BluetoothSyncServer? = null
    private var activeClient: SyncPeerClient? = null

    private val _uiState = MutableStateFlow(
        SyncCenterUiState(
            localIpv4List = SyncCodec.detectLocalIpv4Addresses(),
        ),
    )
    val uiState: StateFlow<SyncCenterUiState> = _uiState.asStateFlow()

    fun setChannel(channel: SyncChannelType) {
        if (_uiState.value.channel == channel) return
        stopHost()
        stopLanDiscovery()
        _uiState.update {
            it.copy(
                channel = channel,
                errorMessage = null,
                statusMessage = null,
            )
        }
    }

    fun setRole(role: SyncRole) {
        if (_uiState.value.role == role) return
        if (role == SyncRole.CLIENT) {
            stopHost()
        } else {
            stopLanDiscovery()
        }
        _uiState.update {
            it.copy(
                role = role,
                localIpv4List = SyncCodec.detectLocalIpv4Addresses(),
                errorMessage = null,
                statusMessage = null,
            )
        }
    }

    fun refreshLocalAddresses() {
        _uiState.update { it.copy(localIpv4List = SyncCodec.detectLocalIpv4Addresses()) }
    }

    fun regeneratePin() {
        if (_uiState.value.hostRunning) return
        _uiState.update { it.copy(hostPin = SyncCodec.generateSixDigitPin()) }
    }

    fun updateManualHost(value: String) {
        _uiState.update { it.copy(manualHost = value.trim()) }
    }

    fun updateManualPort(value: String) {
        _uiState.update { it.copy(manualPort = value.filter { c -> c.isDigit() }.take(5)) }
    }

    fun updateManualPin(value: String) {
        _uiState.update { it.copy(manualPin = value.filter { c -> c.isDigit() }.take(6)) }
    }

    fun applyConnectionCode(raw: String): Boolean {
        val parsed = SyncDiffEngine.parseConnectionCode(raw) ?: return false
        _uiState.update {
            it.copy(
                manualHost = parsed.host,
                manualPort = parsed.port.toString(),
                manualPin = parsed.pin.ifBlank { it.manualPin },
                statusMessage = "已解析连接地址：${parsed.host}:${parsed.port}",
                errorMessage = null,
            )
        }
        return true
    }

    fun selectLanPeer(peer: LanPeerInfo) {
        _uiState.update {
            it.copy(
                manualHost = peer.host,
                manualPort = peer.port.toString(),
                statusMessage = "已选中局域网设备「${peer.serviceName}」，请输入对方屏幕上的 6 位配对码后点击连接。",
                errorMessage = null,
            )
        }
    }

    fun selectBluetoothPeer(peer: BluetoothPeerInfo) {
        _uiState.update {
            it.copy(
                selectedBluetoothPeer = peer,
                statusMessage = "已选中蓝牙设备「${peer.name}」，请输入对方屏幕上的 6 位配对码后点击连接。",
                errorMessage = null,
            )
        }
    }

    fun refreshBluetoothPairedDevices() {
        val result = runCatching { BluetoothSyncClient.listPairedDevices(app) }
        result.fold(
            onSuccess = { list ->
                _uiState.update {
                    it.copy(
                        bluetoothPairedPeers = list,
                        selectedBluetoothPeer = it.selectedBluetoothPeer?.takeIf { sel -> list.any { d -> d.address == sel.address } }
                            ?: list.firstOrNull(),
                        errorMessage = if (list.isEmpty()) "未检测到已配对的蓝牙设备，请先在系统蓝牙设置中配对两台手机。" else null,
                    )
                }
            },
            onFailure = { err ->
                _uiState.update { it.copy(errorMessage = "读取蓝牙配对列表失败：${err.message ?: err}") }
            },
        )
    }

    fun startLanDiscovery() {
        stopLanDiscovery()
        _uiState.update {
            it.copy(
                lanDiscoveryActive = true,
                discoveredLanPeers = emptyList(),
                localIpv4List = SyncCodec.detectLocalIpv4Addresses(),
                statusMessage = "正在扫描同一 Wi-Fi / 热点下的设备…",
                errorMessage = null,
            )
        }
        nsdHelper.startDiscovery(
            onPeerFound = { peer ->
                _uiState.update { cur ->
                    val merged = (cur.discoveredLanPeers.filterNot { it.host == peer.host && it.port == peer.port } + peer)
                        .sortedBy { it.serviceName }
                    cur.copy(discoveredLanPeers = merged)
                }
            },
            onPeerLost = { name ->
                _uiState.update { cur ->
                    cur.copy(discoveredLanPeers = cur.discoveredLanPeers.filterNot { it.serviceName == name })
                }
            },
        )
    }

    fun stopLanDiscovery() {
        nsdHelper.stopDiscovery()
        _uiState.update { it.copy(lanDiscoveryActive = false) }
    }

    fun startHost() {
        val state = _uiState.value
        if (state.hostRunning) return
        val pin = state.hostPin.ifBlank { SyncCodec.generateSixDigitPin() }
        val ips = SyncCodec.detectLocalIpv4Addresses()

        viewModelScope.launch {
            runCatching {
                when (state.channel) {
                    SyncChannelType.LAN_OR_HOTSPOT -> {
                        val server = LanSyncServer(
                            snapshotRepo = snapshotRepo,
                            deviceName = state.deviceName,
                            appVersion = BuildConfig.VERSION_NAME,
                            pin = pin,
                            onHostLog = ::appendHostLog,
                        )
                        val port = withContext(Dispatchers.IO) { server.start() }
                        lanServer = server
                        val svcName = "Plankton-${state.deviceName.take(18)}"
                        nsdHelper.registerHost(svcName, port)
                        _uiState.update {
                            it.copy(
                                hostRunning = true,
                                hostPin = pin,
                                hostPort = port,
                                localIpv4List = ips,
                                statusMessage = "同步主机已开启，等待另一台设备连接。",
                                errorMessage = null,
                            )
                        }
                    }

                    SyncChannelType.BLUETOOTH -> {
                        val server = BluetoothSyncServer(
                            context = app,
                            snapshotRepo = snapshotRepo,
                            deviceName = state.deviceName,
                            appVersion = BuildConfig.VERSION_NAME,
                            pin = pin,
                            onHostLog = ::appendHostLog,
                        )
                        withContext(Dispatchers.IO) { server.start() }
                        btServer = server
                        _uiState.update {
                            it.copy(
                                hostRunning = true,
                                hostPin = pin,
                                statusMessage = "蓝牙同步主机已开启，请在另一台设备选择本机并输入 6 位码。",
                                errorMessage = null,
                            )
                        }
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        hostRunning = false,
                        errorMessage = "启动同步主机失败：${err.message ?: err}",
                    )
                }
            }
        }
    }

    fun stopHost() {
        nsdHelper.unregisterHost()
        lanServer?.stop()
        lanServer = null
        btServer?.stop()
        btServer = null
        _uiState.update {
            it.copy(
                hostRunning = false,
                statusMessage = if (it.hostRunning) "已停止主机等待" else it.statusMessage,
            )
        }
    }

    fun connectAndCompare() {
        val state = _uiState.value
        if (state.busy) return
        val pin = state.manualPin.trim()
        if (pin.length < 4) {
            _uiState.update { it.copy(errorMessage = "请输入对方屏幕上显示的 6 位配对码") }
            return
        }

        val client: SyncPeerClient = when (state.channel) {
            SyncChannelType.LAN_OR_HOTSPOT -> {
                val host = state.manualHost.trim()
                val port = state.manualPort.toIntOrNull() ?: 18625
                if (host.isBlank()) {
                    _uiState.update { it.copy(errorMessage = "请先选择发现的设备，或输入对方 IP 地址") }
                    return
                }
                LanSyncClient(host = host, port = port, pin = pin)
            }

            SyncChannelType.BLUETOOTH -> {
                val peer = state.selectedBluetoothPeer
                if (peer == null) {
                    _uiState.update { it.copy(errorMessage = "请先选择一个已配对的蓝牙设备") }
                    return
                }
                BluetoothSyncClient(context = app, peer = peer, pin = pin)
            }
        }

        activeClient = client
        _uiState.update {
            it.copy(
                busy = true,
                busyHint = "正在连接 ${client.peerLabel} 并比对清单…",
                errorMessage = null,
                statusMessage = null,
                lastApplyResult = null,
            )
        }

        viewModelScope.launch {
            runCatching {
                val remoteManifest = client.fetchManifest()
                val localManifest = snapshotRepo.buildLocalManifest(state.deviceName, BuildConfig.VERSION_NAME)
                val diff = SyncDiffEngine.diffManifests(local = localManifest, remote = remoteManifest)
                Pair(remoteManifest, diff)
            }.fold(
                onSuccess = { (remoteManifest, diff) ->
                    val summary = SyncDiffEngine.summarize(diff)
                    _uiState.update {
                        it.copy(
                            busy = false,
                            busyHint = "",
                            connectedPeerName = remoteManifest.deviceName.ifBlank { client.peerLabel },
                            connectedPeerAppVersion = remoteManifest.appVersion.ifBlank { null },
                            diffEntries = diff,
                            statusMessage = "比对完成：冲突 ${summary.conflicts} · 仅对方有 ${summary.remoteOnly} · 仅本机有 ${summary.localOnly} · 一致跳过 ${summary.identical}",
                            errorMessage = null,
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            busy = false,
                            busyHint = "",
                            errorMessage = "连接或比对失败：${err.message ?: err}",
                        )
                    }
                },
            )
        }
    }

    fun toggleEntrySelection(uniqueId: String) {
        _uiState.update { cur ->
            cur.copy(
                diffEntries = cur.diffEntries.map { e ->
                    if (e.uniqueId == uniqueId && (e.status == SyncDiffStatus.REMOTE_ONLY || e.status == SyncDiffStatus.LOCAL_ONLY)) {
                        e.copy(selected = !e.selected)
                    } else {
                        e
                    }
                },
            )
        }
    }

    fun setConflictChoice(uniqueId: String, choice: ConflictChoice) {
        _uiState.update { cur ->
            cur.copy(
                diffEntries = cur.diffEntries.map { e ->
                    if (e.uniqueId == uniqueId && e.status == SyncDiffStatus.CONFLICT) {
                        e.copy(conflictChoice = choice)
                    } else {
                        e
                    }
                },
            )
        }
    }

    fun resolveAllConflicts(choice: ConflictChoice) {
        _uiState.update { cur ->
            cur.copy(diffEntries = SyncDiffEngine.resolveAllConflicts(cur.diffEntries, choice))
        }
    }

    fun resolveAllConflictsByNewer() {
        _uiState.update { cur ->
            cur.copy(diffEntries = SyncDiffEngine.resolveAllConflictsByNewer(cur.diffEntries))
        }
    }

    fun setSelectionForStatus(status: SyncDiffStatus, selected: Boolean, category: SyncCategory? = null) {
        _uiState.update { cur ->
            cur.copy(
                diffEntries = cur.diffEntries.map { e ->
                    if (e.status == status && (category == null || e.category == category)) {
                        e.copy(selected = selected)
                    } else {
                        e
                    }
                },
            )
        }
    }

    fun executeSync(onCompleted: () -> Unit = {}) {
        val state = _uiState.value
        val client = activeClient
        if (state.busy || client == null) return

        val entries = state.diffEntries
        val summary = SyncDiffEngine.summarize(entries)
        if (summary.undecidedConflicts > 0) {
            _uiState.update {
                it.copy(errorMessage = "还有 ${summary.undecidedConflicts} 项冲突未抉择，请逐条选择或点击上方一键处理。")
            }
            return
        }
        if (summary.selectedPull == 0 && summary.selectedPush == 0) {
            _uiState.update { it.copy(statusMessage = "未勾选任何需要拉取或推送的数据。") }
            return
        }

        _uiState.update {
            it.copy(
                busy = true,
                busyHint = "正在同步数据（拉取 ${summary.selectedPull} 项 · 推送 ${summary.selectedPush} 项）…",
                errorMessage = null,
            )
        }

        viewModelScope.launch {
            runCatching {
                // 1. 拉取对方独有 + 需要采用对方/另存副本的冲突项
                val pullEntries = entries.filter { e ->
                    (e.status == SyncDiffStatus.REMOTE_ONLY && e.selected) ||
                        (e.status == SyncDiffStatus.CONFLICT &&
                            (e.conflictChoice == ConflictChoice.USE_REMOTE || e.conflictChoice == ConflictChoice.KEEP_BOTH_COPY))
                }
                var applyResult = SyncApplyResult(
                    skippedIdentical = entries.count { it.status == SyncDiffStatus.IDENTICAL },
                    keptLocal = entries.count {
                        it.status == SyncDiffStatus.CONFLICT && it.conflictChoice == ConflictChoice.KEEP_LOCAL
                    },
                )
                if (pullEntries.isNotEmpty()) {
                    val pullMap = pullEntries.groupBy({ it.category.name }, { it.key })
                    val bundle = client.pullBundle(SyncPullRequest(itemsByCategory = pullMap))
                    applyResult = snapshotRepo.applyPulledBundle(bundle, entries)
                }

                // 2. 推送本机独有且已勾选的条目给对方主机
                val pushEntries = entries.filter { e ->
                    e.status == SyncDiffStatus.LOCAL_ONLY && e.selected
                }
                var pushedCount = 0
                if (pushEntries.isNotEmpty()) {
                    val pushMap = pushEntries.groupBy({ it.category.name }, { it.key })
                    val localBundle = snapshotRepo.exportBundleForKeys(pushMap)
                    val pushResp = client.pushBundle(SyncPushRequest(bundle = localBundle))
                    pushedCount = pushResp.appliedCount
                }

                val finalResult = applyResult.copy(pushedToRemote = pushedCount)

                // 3. 同步完成后重新拉一次清单刷新比对状态
                val refreshedRemote = client.fetchManifest()
                val refreshedLocal = snapshotRepo.buildLocalManifest(state.deviceName, BuildConfig.VERSION_NAME)
                val refreshedDiff = SyncDiffEngine.diffManifests(refreshedLocal, refreshedRemote)

                Pair(finalResult, refreshedDiff)
            }.fold(
                onSuccess = { (result, refreshedDiff) ->
                    _uiState.update {
                        it.copy(
                            busy = false,
                            busyHint = "",
                            diffEntries = refreshedDiff,
                            lastApplyResult = result,
                            statusMessage = "同步完成：${result.toSummaryText()}",
                            errorMessage = null,
                        )
                    }
                    onCompleted()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            busy = false,
                            busyHint = "",
                            errorMessage = "同步执行失败：${err.message ?: err}",
                        )
                    }
                },
            )
        }
    }

    private fun appendHostLog(line: String) {
        _uiState.update { cur ->
            val updated = (listOf(line) + cur.hostLogs).take(12)
            cur.copy(hostLogs = updated)
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopHost()
        stopLanDiscovery()
    }
}
