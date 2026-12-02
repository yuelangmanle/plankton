package com.plankton.one102.data.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.plankton.one102.data.AppJson
import com.plankton.one102.domain.sync.SyncManifest
import com.plankton.one102.domain.sync.SyncPayloadBundle
import com.plankton.one102.domain.sync.SyncPullRequest
import com.plankton.one102.domain.sync.SyncPushRequest
import com.plankton.one102.domain.sync.SyncPushResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val HEADER_PIN = "X-Plankton-Pin"
private const val NSD_SERVICE_TYPE = "_planktonsync._tcp."
private const val DEFAULT_LAN_PORT = 18625

/**
 * 轻量嵌入式局域网/热点 HTTP/1.1 + GZIP 同步服务端（零外部依赖，支持 PIN 校验与多线程并发）。
 */
class LanSyncServer(
    private val snapshotRepo: SyncSnapshotRepository,
    private val deviceName: String,
    private val appVersion: String,
    val pin: String,
    private val onHostLog: (String) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: DEFAULT_LAN_PORT

    fun start(preferredPort: Int = DEFAULT_LAN_PORT): Int {
        if (running.get()) return boundPort
        val socket = runCatching { ServerSocket(preferredPort) }
            .getOrElse { ServerSocket(0) }
        serverSocket = socket
        workerPool = Executors.newFixedThreadPool(4)
        running.set(true)

        acceptThread = Thread({
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    workerPool?.execute { handleClient(client) }
                } catch (_: IOException) {
                    if (!running.get()) break
                }
            }
        }, "PlanktonLanSyncAccept").apply {
            isDaemon = true
            start()
        }
        onHostLog("局域网/热点同步服务已开启，端口 ${socket.localPort}")
        return socket.localPort
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        acceptThread = null
        onHostLog("已关闭局域网/热点同步服务")
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 30_000
                val input = BufferedInputStream(s.getInputStream())
                val output = BufferedOutputStream(s.getOutputStream())

                val requestLine = readAsciiLine(input) ?: return
                val parts = requestLine.trim().split(" ")
                if (parts.size < 2) {
                    writeResponse(output, 400, "Bad Request", """{"error":"invalid request"}""".toByteArray(), false)
                    return
                }
                val method = parts[0].uppercase()
                val path = parts[1].substringBefore('?')

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                }

                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                val rawBody = if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)
                val bodyBytes = if (headers["content-encoding"]?.lowercase() == "gzip" && rawBody.isNotEmpty()) {
                    SyncCodec.gzipDecompress(rawBody)
                } else {
                    rawBody
                }

                if (path == "/api/v1/ping") {
                    writeResponse(output, 200, "OK", """{"ok":true,"device":"$deviceName"}""".toByteArray(), false)
                    return
                }

                val suppliedPin = headers[HEADER_PIN.lowercase()].orEmpty().trim()
                if (suppliedPin != pin) {
                    onHostLog("拦截到一次配对码错误的连接请求（${s.inetAddress.hostAddress}）")
                    writeResponse(output, 403, "Forbidden", """{"error":"配对码不正确，请核对 6 位同步码"}""".toByteArray(), false)
                    return
                }

                val acceptGzip = headers["accept-encoding"]?.lowercase()?.contains("gzip") == true

                when {
                    method == "GET" && path == "/api/v1/manifest" -> {
                        onHostLog("对方（${s.inetAddress.hostAddress}）正在获取本机数据清单…")
                        val manifest = runBlocking { snapshotRepo.buildLocalManifest(deviceName, appVersion) }
                        val json = AppJson.encodeToString(SyncManifest.serializer(), manifest)
                        writeResponse(output, 200, "OK", json.toByteArray(Charsets.UTF_8), acceptGzip)
                        onHostLog("已发送本机清单（共 ${manifest.items.size} 条）")
                    }

                    method == "POST" && path == "/api/v1/pull" -> {
                        val req = AppJson.decodeFromString(SyncPullRequest.serializer(), bodyBytes.toString(Charsets.UTF_8))
                        val bundle = runBlocking { snapshotRepo.exportBundleForKeys(req.itemsByCategory) }
                        val json = AppJson.encodeToString(SyncPayloadBundle.serializer(), bundle)
                        writeResponse(output, 200, "OK", json.toByteArray(Charsets.UTF_8), acceptGzip)
                        onHostLog("已向对方发送选中的 ${bundle.totalCount} 项数据")
                    }

                    method == "POST" && path == "/api/v1/push" -> {
                        val req = AppJson.decodeFromString(SyncPushRequest.serializer(), bodyBytes.toString(Charsets.UTF_8))
                        val applied = runBlocking { snapshotRepo.applyPushedBundleOnHost(req.bundle) }
                        val resp = SyncPushResponse(ok = true, appliedCount = applied, message = "主机已接收并写入 $applied 项")
                        val json = AppJson.encodeToString(SyncPushResponse.serializer(), resp)
                        writeResponse(output, 200, "OK", json.toByteArray(Charsets.UTF_8), acceptGzip)
                        onHostLog("已接收对方推送并写入 $applied 项数据")
                    }

                    else -> {
                        writeResponse(output, 404, "Not Found", """{"error":"unknown endpoint"}""".toByteArray(), false)
                    }
                }
            }.onFailure { err ->
                runCatching {
                    val out = BufferedOutputStream(s.getOutputStream())
                    val msg = (err.message ?: "server error").replace("\"", "'")
                    writeResponse(out, 500, "Internal Server Error", """{"error":"$msg"}""".toByteArray(), false)
                }
            }
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val bos = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) return if (bos.size() == 0) null else bos.toString("UTF-8")
            if (b == '\n'.code) break
            if (b != '\r'.code) bos.write(b)
        }
        return bos.toString("UTF-8")
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
        if (length > 64 * 1024 * 1024) throw IOException("请求体过大（超过 64MB）")
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buf, offset, length - offset)
            if (read == -1) throw IOException("连接提前断开")
            offset += read
        }
        return buf
    }

    private fun writeResponse(
        output: BufferedOutputStream,
        status: Int,
        reason: String,
        plainBytes: ByteArray,
        gzip: Boolean,
    ) {
        val payload = if (gzip) SyncCodec.gzipCompress(plainBytes) else plainBytes
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            if (gzip) append("Content-Encoding: gzip\r\n")
            append("Content-Length: ").append(payload.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.write(payload)
        output.flush()
    }
}

/**
 * 局域网/热点 HTTP 同步客户端（复用 OkHttp，自动处理 GZIP 压缩）。
 */
class LanSyncClient(
    private val host: String,
    private val port: Int,
    private val pin: String,
) : SyncPeerClient {

    override val peerLabel: String = "$host:$port"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val baseUrl = "http://$host:$port"
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun fetchManifest(): SyncManifest = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$baseUrl/api/v1/manifest")
            .header(HEADER_PIN, pin)
            .header("Accept-Encoding", "gzip")
            .get()
            .build()
        val body = executeForJson(req)
        AppJson.decodeFromString(SyncManifest.serializer(), body)
    }

    override suspend fun pullBundle(request: SyncPullRequest): SyncPayloadBundle = withContext(Dispatchers.IO) {
        val raw = AppJson.encodeToString(SyncPullRequest.serializer(), request)
        val req = Request.Builder()
            .url("$baseUrl/api/v1/pull")
            .header(HEADER_PIN, pin)
            .header("Accept-Encoding", "gzip")
            .post(raw.toRequestBody(jsonMediaType))
            .build()
        val body = executeForJson(req)
        AppJson.decodeFromString(SyncPayloadBundle.serializer(), body)
    }

    override suspend fun pushBundle(request: SyncPushRequest): SyncPushResponse = withContext(Dispatchers.IO) {
        val raw = AppJson.encodeToString(SyncPushRequest.serializer(), request)
        val gzipped = SyncCodec.gzipCompress(raw.toByteArray(Charsets.UTF_8))
        val req = Request.Builder()
            .url("$baseUrl/api/v1/push")
            .header(HEADER_PIN, pin)
            .header("Content-Encoding", "gzip")
            .header("Accept-Encoding", "gzip")
            .post(gzipped.toRequestBody(jsonMediaType))
            .build()
        val body = executeForJson(req)
        AppJson.decodeFromString(SyncPushResponse.serializer(), body)
    }

    private fun executeForJson(request: Request): String {
        client.newCall(request).execute().use { resp ->
            val rawBytes = resp.body?.bytes() ?: ByteArray(0)
            val isGzip = resp.header("Content-Encoding")?.equals("gzip", ignoreCase = true) == true
            val plain = if (isGzip && rawBytes.isNotEmpty()) {
                SyncCodec.gzipDecompress(rawBytes).toString(Charsets.UTF_8)
            } else {
                rawBytes.toString(Charsets.UTF_8)
            }
            if (!resp.isSuccessful) {
                if (resp.code == 403) error("配对码不正确，请核对对方屏幕上的 6 位数字码")
                error("连接失败（HTTP ${resp.code}）：${plain.take(200)}")
            }
            return plain
        }
    }
}

/**
 * Android 原生 NSD (mDNS) 局域网自动发现与广播助手。
 */
class LanNsdHelper(context: Context) {
    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun registerHost(serviceName: String, port: Int) {
        unregisterHost()
        val manager = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = NSD_SERVICE_TYPE
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun unregisterHost() {
        val manager = nsdManager ?: return
        registrationListener?.let { listener ->
            runCatching { manager.unregisterService(listener) }
        }
        registrationListener = null
    }

    fun startDiscovery(
        onPeerFound: (LanPeerInfo) -> Unit,
        onPeerLost: (String) -> Unit,
    ) {
        stopDiscovery()
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("planktonsync", ignoreCase = true)) return
                resolveServiceCompat(manager, service, onPeerFound)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                onPeerLost(service.serviceName)
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        runCatching { manager.discoverServices(NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopDiscovery() {
        val manager = nsdManager ?: return
        discoveryListener?.let { listener ->
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
    }

    @Suppress("DEPRECATION")
    private fun resolveServiceCompat(
        manager: NsdManager,
        service: NsdServiceInfo,
        onPeerFound: (LanPeerInfo) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                manager.registerServiceInfoCallback(
                    service,
                    Executors.newSingleThreadExecutor(),
                    object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                            val host = serviceInfo.hostAddresses
                                .firstOrNull { it is java.net.Inet4Address }
                                ?.hostAddress
                                ?: serviceInfo.hostAddresses.firstOrNull()?.hostAddress
                            if (!host.isNullOrBlank() && serviceInfo.port > 0) {
                                onPeerFound(
                                    LanPeerInfo(
                                        serviceName = serviceInfo.serviceName,
                                        host = host,
                                        port = serviceInfo.port,
                                    ),
                                )
                            }
                            runCatching { manager.unregisterServiceInfoCallback(this) }
                        }

                        override fun onServiceLost() = Unit
                        override fun onServiceInfoCallbackUnregistered() = Unit
                    },
                )
            }
        } else {
            runCatching {
                manager.resolveService(
                    service,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            val host: InetAddress? = serviceInfo.host
                            val ip = host?.hostAddress
                            if (!ip.isNullOrBlank() && serviceInfo.port > 0) {
                                onPeerFound(
                                    LanPeerInfo(
                                        serviceName = serviceInfo.serviceName,
                                        host = ip,
                                        port = serviceInfo.port,
                                    ),
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}
