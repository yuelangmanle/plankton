package com.plankton.one102.domain.sync

import com.plankton.one102.domain.DEFAULT_WET_WEIGHT_LIBRARY_ID
import com.plankton.one102.domain.Dataset
import kotlinx.serialization.Serializable

/**
 * 同步数据类型：覆盖数据集、分类/物种库、别名库、湿重库与平均湿重条目（含自定义）。
 */
@Serializable
enum class SyncCategory(val label: String) {
    DATASET("数据集"),
    WET_WEIGHT_LIBRARY("湿重库"),
    WET_WEIGHT("平均湿重"),
    TAXONOMY("分类库"),
    ALIAS("物种别名"),
}

/**
 * 清单中的轻量条目描述：用于第一阶段极速比对，无需先传输完整数据。
 */
@Serializable
data class SyncItemDescriptor(
    val category: SyncCategory,
    val key: String,
    val displayName: String,
    val subtitle: String = "",
    val updatedAt: String = "",
    val contentHash: String,
)

/**
 * 设备数据清单（Manifest）。
 */
@Serializable
data class SyncManifest(
    val protocolVersion: Int = 1,
    val deviceName: String = "",
    val appVersion: String = "",
    val generatedAt: String = "",
    val items: List<SyncItemDescriptor> = emptyList(),
)

@Serializable
data class SyncWetWeightLibraryPayload(
    val id: String,
    val name: String,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class SyncWetWeightPayload(
    val nameCn: String,
    val nameLatin: String? = null,
    val wetWeightMg: Double,
    val groupName: String? = null,
    val subName: String? = null,
    val origin: String = "manual",
    val importBatchId: String? = null,
    val updatedAt: String = "",
    val libraryId: String = DEFAULT_WET_WEIGHT_LIBRARY_ID,
)

@Serializable
data class SyncTaxonomyPayload(
    val nameCn: String,
    val nameLatin: String? = null,
    val lvl1: String? = null,
    val lvl2: String? = null,
    val lvl3: String? = null,
    val lvl4: String? = null,
    val lvl5: String? = null,
    val updatedAt: String = "",
)

@Serializable
data class SyncAliasPayload(
    val alias: String,
    val canonical: String,
    val updatedAt: String = "",
)

/**
 * 按需传输的数据载荷包：仅包含用户勾选或需要覆盖/另存的条目，天然不包含 API Key。
 */
@Serializable
data class SyncPayloadBundle(
    val protocolVersion: Int = 1,
    val generatedAt: String = "",
    val datasets: List<Dataset> = emptyList(),
    val wetWeightLibraries: List<SyncWetWeightLibraryPayload> = emptyList(),
    val wetWeights: List<SyncWetWeightPayload> = emptyList(),
    val taxonomies: List<SyncTaxonomyPayload> = emptyList(),
    val aliases: List<SyncAliasPayload> = emptyList(),
) {
    val totalCount: Int
        get() = datasets.size + wetWeightLibraries.size + wetWeights.size + taxonomies.size + aliases.size
}

/**
 * 客户端向主机按需拉取指定条目的请求体。
 */
@Serializable
data class SyncPullRequest(
    val itemsByCategory: Map<String, List<String>> = emptyMap(),
)

/**
 * 客户端向主机推送本机独有条目的请求体。
 */
@Serializable
data class SyncPushRequest(
    val bundle: SyncPayloadBundle,
)

/**
 * 主机接收推送后的确认结果。
 */
@Serializable
data class SyncPushResponse(
    val ok: Boolean = true,
    val appliedCount: Int = 0,
    val message: String = "",
)

/**
 * 单条比对结果状态。
 */
enum class SyncDiffStatus(val label: String) {
    CONFLICT("内容冲突"),
    REMOTE_ONLY("仅对方有"),
    LOCAL_ONLY("仅本机有"),
    IDENTICAL("完全一致"),
}

/**
 * 冲突条目的人工抉择方案。
 */
enum class ConflictChoice(val label: String) {
    UNDECIDED("待抉择"),
    KEEP_LOCAL("保留本机"),
    USE_REMOTE("采用对方"),
    KEEP_BOTH_COPY("保留双方（另存副本）"),
}

/**
 * 单条比对视图项（用于 UI 展示、选择性勾选与人工冲突抉择）。
 */
data class SyncDiffEntry(
    val category: SyncCategory,
    val key: String,
    val status: SyncDiffStatus,
    val local: SyncItemDescriptor? = null,
    val remote: SyncItemDescriptor? = null,
    val selected: Boolean = false,
    val conflictChoice: ConflictChoice = ConflictChoice.UNDECIDED,
) {
    val displayName: String
        get() = local?.displayName?.ifBlank { null }
            ?: remote?.displayName?.ifBlank { null }
            ?: key

    val uniqueId: String
        get() = "${category.name}::$key"
}

data class SyncDiffSummary(
    val total: Int,
    val identical: Int,
    val remoteOnly: Int,
    val localOnly: Int,
    val conflicts: Int,
    val selectedPull: Int,
    val selectedPush: Int,
    val undecidedConflicts: Int,
)

data class SyncApplyResult(
    val pulledNew: Int = 0,
    val pulledOverwrite: Int = 0,
    val pulledCopy: Int = 0,
    val pushedToRemote: Int = 0,
    val skippedIdentical: Int = 0,
    val keptLocal: Int = 0,
) {
    fun toSummaryText(): String {
        val parts = mutableListOf<String>()
        if (pulledNew > 0) parts += "拉取新增 $pulledNew 项"
        if (pulledOverwrite > 0) parts += "覆盖更新 $pulledOverwrite 项"
        if (pulledCopy > 0) parts += "另存副本 $pulledCopy 项"
        if (pushedToRemote > 0) parts += "推送给对方 $pushedToRemote 项"
        if (keptLocal > 0) parts += "保留本机 $keptLocal 项"
        if (skippedIdentical > 0) parts += "跳过一致 $skippedIdentical 项"
        return if (parts.isEmpty()) "本次未变更任何数据" else parts.joinToString(" · ")
    }
}

data class ParsedLanEndpoint(
    val host: String,
    val port: Int,
    val pin: String,
)
