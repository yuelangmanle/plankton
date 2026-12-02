package com.plankton.one102.data.sync

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.plankton.one102.data.AppJson
import com.plankton.one102.domain.sync.SyncManifest
import com.plankton.one102.domain.sync.SyncPayloadBundle
import com.plankton.one102.domain.sync.SyncPullRequest
import com.plankton.one102.domain.sync.SyncPushRequest
import com.plankton.one102.domain.sync.SyncPushResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private val PLANKTON_BT_SYNC_UUID: UUID = UUID.fromString("8c9b4d20-5e7a-4b1c-9f3a-2d6e8a1b4c01")
private const val PLANKTON_BT_SERVICE_NAME = "PlanktonDataSync"
private const val MAX_BT_FRAME_BYTES = 32 * 1024 * 1024

/**
 * 蓝牙经典 RFCOMM 同步服务端（无 Wi-Fi / 无热点时纯离线兜底，使用 4 字节长度前缀 + GZIP JSON 分帧）。
 */
class BluetoothSyncServer(
    private val context: Context,
    private val snapshotRepo: SyncSnapshotRepository,
    private val deviceName: String,
    private val appVersion: String,
    val pin: String,
    private val onHostLog: (String) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: BluetoothServerSocket? = null
    private var acceptThread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (running.get()) return
        val manager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter ?: error("当前设备不支持蓝牙")
        if (!adapter.isEnabled) error("请先在系统设置中开启蓝牙")

        val ss = adapter.listenUsingRfcommWithServiceRecord(PLANKTON_BT_SERVICE_NAME, PLANKTON_BT_SYNC_UUID)
        serverSocket = ss
        running.set(true)

        acceptThread = Thread({
            while (running.get()) {
                try {
                    val clientSocket = ss.accept()
                    handleSocket(clientSocket)
                } catch (_: IOException) {
                    if (!running.get()) break
                }
            }
        }, "PlanktonBtSyncAccept").apply {
            isDaemon = true
            start()
        }
        onHostLog("蓝牙直连服务已开启，等待已配对设备连接")
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        onHostLog("已关闭蓝牙直连服务")
    }

    @SuppressLint("MissingPermission")
    private fun handleSocket(socket: BluetoothSocket) {
        socket.use { s ->
            runCatching {
                val input = DataInputStream(s.inputStream)
                val output = DataOutputStream(s.outputStream)
                val reqBytes = readFramedGzip(input)
                val req = AppJson.decodeFromString(BtRpcRequest.serializer(), reqBytes.toString(Charsets.UTF_8))

                val resp = if (req.pin.trim() != pin) {
                    onHostLog("蓝牙连接配对码错误，已拒绝")
                    BtRpcResponse(ok = false, error = "配对码不正确，请核对 6 位同步码")
                } else {
                    when (req.action) {
                        "MANIFEST" -> {
                            onHostLog("对方通过蓝牙获取本机清单…")
                            val manifest = runBlocking { snapshotRepo.buildLocalManifest(deviceName, appVersion) }
                            onHostLog("已通过蓝牙发送清单（${manifest.items.size} 条）")
                            BtRpcResponse(ok = true, manifest = manifest)
                        }
                        "PULL" -> {
                            val pullReq = req.pullRequest ?: SyncPullRequest()
                            val bundle = runBlocking { snapshotRepo.exportBundleForKeys(pullReq.itemsByCategory) }
                            onHostLog("已通过蓝牙发送 ${bundle.totalCount} 项数据")
                            BtRpcResponse(ok = true, bundle = bundle)
                        }
                        "PUSH" -> {
                            val pushReq = req.pushRequest ?: SyncPushRequest(SyncPayloadBundle())
                            val applied = runBlocking { snapshotRepo.applyPushedBundleOnHost(pushReq.bundle) }
                            onHostLog("已通过蓝牙接收并写入 $applied 项数据")
                            BtRpcResponse(
                                ok = true,
                                pushResponse = SyncPushResponse(ok = true, appliedCount = applied, message = "主机已写入 $applied 项"),
                            )
                        }
                        else -> BtRpcResponse(ok = false, error = "未知蓝牙同步指令：${req.action}")
                    }
                }

                val respJson = AppJson.encodeToString(BtRpcResponse.serializer(), resp)
                writeFramedGzip(output, respJson.toByteArray(Charsets.UTF_8))
            }.onFailure { err ->
                onHostLog("蓝牙会话异常：${err.message ?: err}")
            }
        }
    }
}

/**
 * 蓝牙经典 RFCOMM 同步客户端。
 */
class BluetoothSyncClient(
    private val context: Context,
    private val peer: BluetoothPeerInfo,
    private val pin: String,
) : SyncPeerClient {

    override val peerLabel: String = "${peer.name}（蓝牙）"

    override suspend fun fetchManifest(): SyncManifest {
        val resp = sendRpc(BtRpcRequest(action = "MANIFEST", pin = pin))
        return resp.manifest ?: error("对方未返回清单数据")
    }

    override suspend fun pullBundle(request: SyncPullRequest): SyncPayloadBundle {
        val resp = sendRpc(BtRpcRequest(action = "PULL", pin = pin, pullRequest = request))
        return resp.bundle ?: error("对方未返回同步载荷")
    }

    override suspend fun pushBundle(request: SyncPushRequest): SyncPushResponse {
        val resp = sendRpc(BtRpcRequest(action = "PUSH", pin = pin, pushRequest = request))
        return resp.pushResponse ?: SyncPushResponse(ok = true)
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendRpc(request: BtRpcRequest): BtRpcResponse = withContext(Dispatchers.IO) {
        val manager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter ?: error("当前设备不支持蓝牙")
        if (!adapter.isEnabled) error("请先开启蓝牙")

        runCatching { adapter.cancelDiscovery() }
        val device = adapter.getRemoteDevice(peer.address)
        val socket = device.createRfcommSocketToServiceRecord(PLANKTON_BT_SYNC_UUID)
        socket.use { s ->
            s.connect()
            val output = DataOutputStream(s.outputStream)
            val input = DataInputStream(s.inputStream)

            val rawReq = AppJson.encodeToString(BtRpcRequest.serializer(), request)
            writeFramedGzip(output, rawReq.toByteArray(Charsets.UTF_8))

            val rawResp = readFramedGzip(input)
            val resp = AppJson.decodeFromString(BtRpcResponse.serializer(), rawResp.toString(Charsets.UTF_8))
            if (!resp.ok) error(resp.error.ifBlank { "蓝牙同步请求被拒绝" })
            resp
        }
    }

    companion object {
        @SuppressLint("MissingPermission")
        fun listPairedDevices(context: Context): List<BluetoothPeerInfo> {
            val manager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter = manager?.adapter ?: return emptyList()
            if (!adapter.isEnabled) return emptyList()
            return adapter.bondedDevices
                .orEmpty()
                .map { d ->
                    BluetoothPeerInfo(
                        name = d.name?.ifBlank { null } ?: d.address,
                        address = d.address,
                    )
                }
                .sortedBy { it.name.lowercase() }
        }
    }
}

private fun writeFramedGzip(output: DataOutputStream, plainBytes: ByteArray) {
    val compressed = SyncCodec.gzipCompress(plainBytes)
    output.writeInt(compressed.size)
    output.write(compressed)
    output.flush()
}

private fun readFramedGzip(input: DataInputStream): ByteArray {
    val size = input.readInt()
    if (size <= 0 || size > MAX_BT_FRAME_BYTES) {
        throw IOException("蓝牙帧大小异常：$size")
    }
    val compressed = ByteArray(size)
    input.readFully(compressed)
    return SyncCodec.gzipDecompress(compressed)
}
