package com.plankton.one102.domain.sync

import com.plankton.one102.domain.DEFAULT_WET_WEIGHT_LIBRARY_ID
import com.plankton.one102.domain.Dataset
import java.security.MessageDigest
import java.time.Instant

/**
 * 同步比对与内容哈希引擎（纯 Kotlin/JVM，可 100% 单元测试）。
 *
 * 设计要点：
 * 1. 内容哈希忽略易变的 createdAt/updatedAt 字段，只对业务实质内容计算 SHA-256，
 *    确保两台设备拥有完全一致的数据时必定判为 IDENTICAL 并自动跳过。
 * 2. 冲突条目默认状态为 UNDECIDED，强制人工抉择（保留本机 / 采用对方 / 保留双方另存副本）
 *    或由用户主动点击“全部以较新为准”。
 */
object SyncDiffEngine {

    const val SYNC_COPY_WET_WEIGHT_LIB_ID = "sync_conflict_copies"
    const val SYNC_COPY_WET_WEIGHT_LIB_NAME = "同步冲突副本库"

    fun wetWeightKey(libraryId: String, nameCn: String): String {
        val lib = libraryId.trim().ifBlank { DEFAULT_WET_WEIGHT_LIBRARY_ID }
        return "$lib::${nameCn.trim()}"
    }

    fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun hashDataset(ds: Dataset): String {
        val sb = StringBuilder(2048)
        sb.append("v1|")
        sb.append(ds.id).append('|')
        sb.append(ds.titlePrefix.trim()).append('|')
        sb.append(ds.readOnly).append('|')
        sb.append(ds.stratification.enabled).append('|')
        sb.append(ds.stratification.upper.minM).append('-').append(ds.stratification.upper.maxM).append('|')
        sb.append(ds.stratification.middle.minM).append('-').append(ds.stratification.middle.maxM).append('|')
        sb.append(ds.stratification.lower.minM).append('-').append(ds.stratification.lower.maxM).append('|')
        sb.append(ds.countFrameVolumeMl).append('|')

        // 点位按 id 排序保证确定性
        ds.points.sortedBy { it.id }.forEach { p ->
            sb.append("P:")
            sb.append(p.id).append(',')
            sb.append(p.label.trim()).append(',')
            sb.append(p.vConcMl).append(',')
            sb.append(p.vOrigL).append(',')
            sb.append(p.site?.trim().orEmpty()).append(',')
            sb.append(p.depthM).append(',')
            sb.append(p.envNote.trim()).append(';')
        }
        sb.append('|')

        // 物种按 id 排序，计数按 pointId 排序
        ds.species.sortedBy { it.id }.forEach { sp ->
            sb.append("S:")
            sb.append(sp.id).append(',')
            sb.append(sp.nameCn.trim()).append(',')
            sb.append(sp.nameLatin.trim()).append(',')
            sb.append(sp.taxonomy.lvl1.trim()).append(',')
            sb.append(sp.taxonomy.lvl2.trim()).append(',')
            sb.append(sp.taxonomy.lvl3.trim()).append(',')
            sb.append(sp.taxonomy.lvl4.trim()).append(',')
            sb.append(sp.taxonomy.lvl5.trim()).append(',')
            sb.append(sp.avgWetWeightMg).append(',')
            sp.countsByPointId.entries.sortedBy { it.key }.forEach { (pid, cnt) ->
                if (cnt != 0) sb.append(pid).append('=').append(cnt).append('&')
            }
            sb.append(';')
        }
        return sha256Hex(sb.toString())
    }

    fun hashWetWeightLibrary(lib: SyncWetWeightLibraryPayload): String {
        return sha256Hex("wl|${lib.id.trim()}|${lib.name.trim()}")
    }

    fun hashWetWeight(item: SyncWetWeightPayload): String {
        val lib = item.libraryId.trim().ifBlank { DEFAULT_WET_WEIGHT_LIBRARY_ID }
        val normalizedMg = "%.8f".format(item.wetWeightMg)
        return sha256Hex(
            "ww|$lib|${item.nameCn.trim()}|${item.nameLatin?.trim().orEmpty()}|$normalizedMg|" +
                "${item.groupName?.trim().orEmpty()}|${item.subName?.trim().orEmpty()}|${item.origin.trim()}",
        )
    }

    fun hashTaxonomy(item: SyncTaxonomyPayload): String {
        return sha256Hex(
            "tx|${item.nameCn.trim()}|${item.nameLatin?.trim().orEmpty()}|" +
                "${item.lvl1?.trim().orEmpty()}|${item.lvl2?.trim().orEmpty()}|" +
                "${item.lvl3?.trim().orEmpty()}|${item.lvl4?.trim().orEmpty()}|" +
                "${item.lvl5?.trim().orEmpty()}",
        )
    }

    fun hashAlias(item: SyncAliasPayload): String {
        return sha256Hex("al|${item.alias.trim()}|${item.canonical.trim()}")
    }

    /**
     * 比对本机清单与对方清单，输出按优先级排序的差异列表：
     * 1) CONFLICT（内容冲突，需人工抉择）
     * 2) REMOTE_ONLY（仅对方有，默认勾选拉取）
     * 3) LOCAL_ONLY（仅本机有，默认不强推，用户可按需勾选推送）
     * 4) IDENTICAL（完全一致，自动跳过）
     */
    fun diffManifests(
        local: SyncManifest,
        remote: SyncManifest,
        defaultSelectRemoteOnly: Boolean = true,
        defaultSelectLocalOnly: Boolean = false,
    ): List<SyncDiffEntry> {
        val localMap = local.items.associateBy { it.category to it.key }
        val remoteMap = remote.items.associateBy { it.category to it.key }
        val allKeys = (localMap.keys + remoteMap.keys).toList()

        val entries = allKeys.map { pair ->
            val (cat, key) = pair
            val l = localMap[pair]
            val r = remoteMap[pair]
            when {
                l != null && r != null -> {
                    if (l.contentHash == r.contentHash) {
                        SyncDiffEntry(
                            category = cat,
                            key = key,
                            status = SyncDiffStatus.IDENTICAL,
                            local = l,
                            remote = r,
                            selected = false,
                            conflictChoice = ConflictChoice.KEEP_LOCAL,
                        )
                    } else {
                        SyncDiffEntry(
                            category = cat,
                            key = key,
                            status = SyncDiffStatus.CONFLICT,
                            local = l,
                            remote = r,
                            selected = true,
                            conflictChoice = ConflictChoice.UNDECIDED,
                        )
                    }
                }

                r != null -> SyncDiffEntry(
                    category = cat,
                    key = key,
                    status = SyncDiffStatus.REMOTE_ONLY,
                    local = null,
                    remote = r,
                    selected = defaultSelectRemoteOnly,
                )

                else -> SyncDiffEntry(
                    category = cat,
                    key = key,
                    status = SyncDiffStatus.LOCAL_ONLY,
                    local = l,
                    remote = null,
                    selected = defaultSelectLocalOnly,
                )
            }
        }

        val statusOrder = mapOf(
            SyncDiffStatus.CONFLICT to 0,
            SyncDiffStatus.REMOTE_ONLY to 1,
            SyncDiffStatus.LOCAL_ONLY to 2,
            SyncDiffStatus.IDENTICAL to 3,
        )
        return entries.sortedWith(
            compareBy<SyncDiffEntry> { statusOrder[it.status] ?: 9 }
                .thenBy { it.category.ordinal }
                .thenBy { it.displayName },
        )
    }

    fun summarize(entries: List<SyncDiffEntry>): SyncDiffSummary {
        var identical = 0
        var remoteOnly = 0
        var localOnly = 0
        var conflicts = 0
        var selectedPull = 0
        var selectedPush = 0
        var undecided = 0

        for (e in entries) {
            when (e.status) {
                SyncDiffStatus.IDENTICAL -> identical++
                SyncDiffStatus.REMOTE_ONLY -> {
                    remoteOnly++
                    if (e.selected) selectedPull++
                }
                SyncDiffStatus.LOCAL_ONLY -> {
                    localOnly++
                    if (e.selected) selectedPush++
                }
                SyncDiffStatus.CONFLICT -> {
                    conflicts++
                    when (e.conflictChoice) {
                        ConflictChoice.UNDECIDED -> undecided++
                        ConflictChoice.USE_REMOTE, ConflictChoice.KEEP_BOTH_COPY -> selectedPull++
                        ConflictChoice.KEEP_LOCAL -> Unit
                    }
                }
            }
        }

        return SyncDiffSummary(
            total = entries.size,
            identical = identical,
            remoteOnly = remoteOnly,
            localOnly = localOnly,
            conflicts = conflicts,
            selectedPull = selectedPull,
            selectedPush = selectedPush,
            undecidedConflicts = undecided,
        )
    }

    fun resolveAllConflicts(entries: List<SyncDiffEntry>, choice: ConflictChoice): List<SyncDiffEntry> {
        return entries.map { e ->
            if (e.status == SyncDiffStatus.CONFLICT) e.copy(conflictChoice = choice) else e
        }
    }

    fun resolveAllConflictsByNewer(entries: List<SyncDiffEntry>): List<SyncDiffEntry> {
        return entries.map { e ->
            if (e.status != SyncDiffStatus.CONFLICT) return@map e
            val localInstant = parseIsoOrNull(e.local?.updatedAt)
            val remoteInstant = parseIsoOrNull(e.remote?.updatedAt)
            val choice = when {
                localInstant != null && remoteInstant != null -> {
                    if (remoteInstant.isAfter(localInstant)) ConflictChoice.USE_REMOTE else ConflictChoice.KEEP_LOCAL
                }
                remoteInstant != null -> ConflictChoice.USE_REMOTE
                else -> ConflictChoice.KEEP_LOCAL
            }
            e.copy(conflictChoice = choice)
        }
    }

    /**
     * 解析连接口令，支持以下格式：
     * - `plankton-sync://192.168.43.1:18625?pin=482910`
     * - `192.168.43.1:18625 482910`
     * - `192.168.43.1:18625|482910`
     */
    fun parseConnectionCode(raw: String, fallbackPort: Int = 18625): ParsedLanEndpoint? {
        val text = raw.trim()
        if (text.isBlank()) return null

        val uriRegex = Regex("""^plankton-sync://([^:/?\s]+)(?::(\d+))?(?:\?pin=(\d{4,8}))?""", RegexOption.IGNORE_CASE)
        uriRegex.find(text)?.let { m ->
            val host = m.groupValues[1].trim()
            val port = m.groupValues[2].toIntOrNull() ?: fallbackPort
            val pin = m.groupValues[3].trim()
            if (host.isNotBlank() && port in 1..65535) {
                return ParsedLanEndpoint(host = host, port = port, pin = pin)
            }
        }

        val tokens = text.split(Regex("""[\s|·,，]+""")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        val hostPort = tokens[0].removePrefix("http://").removePrefix("https://").trimEnd('/')
        val colonIdx = hostPort.lastIndexOf(':')
        val host = if (colonIdx > 0) hostPort.substring(0, colonIdx).trim() else hostPort
        val port = if (colonIdx > 0) hostPort.substring(colonIdx + 1).toIntOrNull() ?: fallbackPort else fallbackPort
        val pin = tokens.getOrNull(1)?.filter { it.isDigit() }.orEmpty()
        if (host.isBlank() || port !in 1..65535) return null
        return ParsedLanEndpoint(host = host, port = port, pin = pin)
    }

    private fun parseIsoOrNull(iso: String?): Instant? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso.trim()) }.getOrNull()
    }
}
