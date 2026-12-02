package com.plankton.one102.data.sync

import com.plankton.one102.domain.sync.SyncManifest
import com.plankton.one102.domain.sync.SyncPayloadBundle
import com.plankton.one102.domain.sync.SyncPullRequest
import com.plankton.one102.domain.sync.SyncPushRequest
import com.plankton.one102.domain.sync.SyncPushResponse
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

enum class SyncChannelType(val label: String) {
    LAN_OR_HOTSPOT("局域网 / 热点"),
    BLUETOOTH("蓝牙直连"),
}

data class LanPeerInfo(
    val serviceName: String,
    val host: String,
    val port: Int,
)

data class BluetoothPeerInfo(
    val name: String,
    val address: String,
)

/**
 * 统一对端客户端抽象：局域网/热点 HTTP 与蓝牙 RFCOMM 共用同一套清单比对与冲突解决流程。
 */
interface SyncPeerClient {
    val peerLabel: String
    suspend fun fetchManifest(): SyncManifest
    suspend fun pullBundle(request: SyncPullRequest): SyncPayloadBundle
    suspend fun pushBundle(request: SyncPushRequest): SyncPushResponse
}

@Serializable
internal data class BtRpcRequest(
    val action: String, // "MANIFEST" | "PULL" | "PUSH"
    val pin: String,
    val pullRequest: SyncPullRequest? = null,
    val pushRequest: SyncPushRequest? = null,
)

@Serializable
internal data class BtRpcResponse(
    val ok: Boolean = true,
    val error: String = "",
    val manifest: SyncManifest? = null,
    val bundle: SyncPayloadBundle? = null,
    val pushResponse: SyncPushResponse? = null,
)

object SyncCodec {
    fun generateSixDigitPin(): String {
        val n = SecureRandom().nextInt(900_000) + 100_000
        return n.toString()
    }

    fun gzipCompress(bytes: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream(bytes.size.coerceAtMost(65536))
        GZIPOutputStream(bos).use { it.write(bytes) }
        return bos.toByteArray()
    }

    fun gzipDecompress(bytes: ByteArray): ByteArray {
        return GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
    }

    /**
     * 枚举本机活跃的局域网 / 手机热点 IPv4 地址（优先 Wi-Fi 与热点网卡）。
     */
    fun detectLocalIpv4Addresses(): List<String> {
        val preferred = mutableListOf<String>()
        val others = mutableListOf<String>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                val name = nif.name.lowercase()
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("eth")) {
                            preferred += ip
                        } else {
                            others += ip
                        }
                    }
                }
            }
        }
        return (preferred + others).distinct()
    }
}
