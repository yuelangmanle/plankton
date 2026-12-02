package com.plankton.one102.data.sync

import com.plankton.one102.data.db.AliasDao
import com.plankton.one102.data.db.AliasEntity
import com.plankton.one102.data.db.TaxonomyDao
import com.plankton.one102.data.db.TaxonomyEntity
import com.plankton.one102.data.db.WetWeightDao
import com.plankton.one102.data.db.WetWeightEntity
import com.plankton.one102.data.db.WetWeightLibraryDao
import com.plankton.one102.data.db.WetWeightLibraryEntity
import com.plankton.one102.data.repo.DatasetRepository
import com.plankton.one102.domain.DEFAULT_WET_WEIGHT_LIBRARY_ID
import com.plankton.one102.domain.DEFAULT_WET_WEIGHT_LIBRARY_NAME
import com.plankton.one102.domain.newId
import com.plankton.one102.domain.nowIso
import com.plankton.one102.domain.sync.ConflictChoice
import com.plankton.one102.domain.sync.SyncAliasPayload
import com.plankton.one102.domain.sync.SyncApplyResult
import com.plankton.one102.domain.sync.SyncCategory
import com.plankton.one102.domain.sync.SyncDiffEngine
import com.plankton.one102.domain.sync.SyncDiffEntry
import com.plankton.one102.domain.sync.SyncDiffStatus
import com.plankton.one102.domain.sync.SyncItemDescriptor
import com.plankton.one102.domain.sync.SyncManifest
import com.plankton.one102.domain.sync.SyncPayloadBundle
import com.plankton.one102.domain.sync.SyncTaxonomyPayload
import com.plankton.one102.domain.sync.SyncWetWeightLibraryPayload
import com.plankton.one102.domain.sync.SyncWetWeightPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本地数据库与同步载荷之间的双向快照仓储。
 * 只同步数据集、湿重库、平均湿重条目、自定义分类库与别名库，绝不包含任何 API Key。
 */
class SyncSnapshotRepository(
    private val datasetRepo: DatasetRepository,
    private val wetWeightDao: WetWeightDao,
    private val wetWeightLibraryDao: WetWeightLibraryDao,
    private val taxonomyDao: TaxonomyDao,
    private val aliasDao: AliasDao,
) {

    suspend fun buildLocalManifest(deviceName: String, appVersion: String): SyncManifest = withContext(Dispatchers.IO) {
        val items = mutableListOf<SyncItemDescriptor>()

        val datasets = datasetRepo.getAll()
        for (ds in datasets) {
            val title = ds.titlePrefix.ifBlank { "未命名数据集" }
            val roTag = if (ds.readOnly) " · 只读快照" else ""
            items += SyncItemDescriptor(
                category = SyncCategory.DATASET,
                key = ds.id,
                displayName = title,
                subtitle = "${ds.points.size}点位 · ${ds.species.size}物种$roTag",
                updatedAt = ds.updatedAt,
                contentHash = SyncDiffEngine.hashDataset(ds),
            )
        }

        val libraries = wetWeightLibraryDao.getAll()
        val libNameById = libraries.associate { it.id to it.name }.toMutableMap()
        libNameById.putIfAbsent(DEFAULT_WET_WEIGHT_LIBRARY_ID, DEFAULT_WET_WEIGHT_LIBRARY_NAME)
        for (lib in libraries) {
            val payload = SyncWetWeightLibraryPayload(
                id = lib.id,
                name = lib.name,
                createdAt = lib.createdAt,
                updatedAt = lib.updatedAt,
            )
            items += SyncItemDescriptor(
                category = SyncCategory.WET_WEIGHT_LIBRARY,
                key = lib.id,
                displayName = lib.name.ifBlank { lib.id },
                subtitle = if (lib.id == DEFAULT_WET_WEIGHT_LIBRARY_ID) "默认湿重库" else "自定义湿重库",
                updatedAt = lib.updatedAt,
                contentHash = SyncDiffEngine.hashWetWeightLibrary(payload),
            )
        }

        val wetWeights = wetWeightDao.getAll()
        for (w in wetWeights) {
            val libId = w.libraryId.ifBlank { DEFAULT_WET_WEIGHT_LIBRARY_ID }
            val payload = SyncWetWeightPayload(
                nameCn = w.nameCn,
                nameLatin = w.nameLatin,
                wetWeightMg = w.wetWeightMg,
                groupName = w.groupName,
                subName = w.subName,
                origin = w.origin,
                importBatchId = w.importBatchId,
                updatedAt = w.updatedAt,
                libraryId = libId,
            )
            val libLabel = libNameById[libId] ?: libId
            val mgText = "%.6f".format(w.wetWeightMg).trimEnd('0').trimEnd('.')
            items += SyncItemDescriptor(
                category = SyncCategory.WET_WEIGHT,
                key = SyncDiffEngine.wetWeightKey(libId, w.nameCn),
                displayName = w.nameCn,
                subtitle = "${mgText} mg · ${w.groupName?.ifBlank { null } ?: "未分组"} · $libLabel",
                updatedAt = w.updatedAt,
                contentHash = SyncDiffEngine.hashWetWeight(payload),
            )
        }

        val taxonomies = taxonomyDao.getAll()
        for (t in taxonomies) {
            val payload = SyncTaxonomyPayload(
                nameCn = t.nameCn,
                nameLatin = t.nameLatin,
                lvl1 = t.lvl1,
                lvl2 = t.lvl2,
                lvl3 = t.lvl3,
                lvl4 = t.lvl4,
                lvl5 = t.lvl5,
                updatedAt = t.updatedAt,
            )
            val path = listOfNotNull(t.lvl1, t.lvl2, t.lvl4, t.lvl5)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .joinToString(" / ")
                .ifBlank { t.nameLatin?.ifBlank { null } ?: "自定义分类" }
            items += SyncItemDescriptor(
                category = SyncCategory.TAXONOMY,
                key = t.nameCn.trim(),
                displayName = t.nameCn.trim(),
                subtitle = path,
                updatedAt = t.updatedAt,
                contentHash = SyncDiffEngine.hashTaxonomy(payload),
            )
        }

        val aliases = aliasDao.getAll()
        for (a in aliases) {
            val payload = SyncAliasPayload(
                alias = a.alias.trim(),
                canonical = a.canonical.trim(),
                updatedAt = a.updatedAt,
            )
            items += SyncItemDescriptor(
                category = SyncCategory.ALIAS,
                key = a.alias.trim(),
                displayName = "${a.alias.trim()} → ${a.canonical.trim()}",
                subtitle = "物种别名映射",
                updatedAt = a.updatedAt,
                contentHash = SyncDiffEngine.hashAlias(payload),
            )
        }

        SyncManifest(
            protocolVersion = 1,
            deviceName = deviceName,
            appVersion = appVersion,
            generatedAt = nowIso(),
            items = items,
        )
    }

    suspend fun exportBundleForKeys(itemsByCategory: Map<String, List<String>>): SyncPayloadBundle = withContext(Dispatchers.IO) {
        val datasetKeys = itemsByCategory[SyncCategory.DATASET.name].orEmpty().toSet()
        val libKeys = itemsByCategory[SyncCategory.WET_WEIGHT_LIBRARY.name].orEmpty().toSet()
        val wetKeys = itemsByCategory[SyncCategory.WET_WEIGHT.name].orEmpty().toSet()
        val taxKeys = itemsByCategory[SyncCategory.TAXONOMY.name].orEmpty().toSet()
        val aliasKeys = itemsByCategory[SyncCategory.ALIAS.name].orEmpty().toSet()

        val datasets = if (datasetKeys.isEmpty()) {
            emptyList()
        } else {
            datasetRepo.getAll().filter { it.id in datasetKeys }
        }

        val wetWeights = if (wetKeys.isEmpty()) {
            emptyList()
        } else {
            wetWeightDao.getAll()
                .filter { SyncDiffEngine.wetWeightKey(it.libraryId, it.nameCn) in wetKeys }
                .map {
                    SyncWetWeightPayload(
                        nameCn = it.nameCn,
                        nameLatin = it.nameLatin,
                        wetWeightMg = it.wetWeightMg,
                        groupName = it.groupName,
                        subName = it.subName,
                        origin = it.origin,
                        importBatchId = it.importBatchId,
                        updatedAt = it.updatedAt,
                        libraryId = it.libraryId.ifBlank { DEFAULT_WET_WEIGHT_LIBRARY_ID },
                    )
                }
        }

        // 如果同步了某些湿重条目，自动附带它们所属的湿重库定义，避免孤儿 libraryId
        val neededLibIds = libKeys + wetWeights.map { it.libraryId }.toSet()
        val libraries = if (neededLibIds.isEmpty()) {
            emptyList()
        } else {
            wetWeightLibraryDao.getAll()
                .filter { it.id in neededLibIds }
                .map {
                    SyncWetWeightLibraryPayload(
                        id = it.id,
                        name = it.name,
                        createdAt = it.createdAt,
                        updatedAt = it.updatedAt,
                    )
                }
        }

        val taxonomies = if (taxKeys.isEmpty()) {
            emptyList()
        } else {
            taxonomyDao.getAll()
                .filter { it.nameCn.trim() in taxKeys }
                .map {
                    SyncTaxonomyPayload(
                        nameCn = it.nameCn,
                        nameLatin = it.nameLatin,
                        lvl1 = it.lvl1,
                        lvl2 = it.lvl2,
                        lvl3 = it.lvl3,
                        lvl4 = it.lvl4,
                        lvl5 = it.lvl5,
                        updatedAt = it.updatedAt,
                    )
                }
        }

        val aliases = if (aliasKeys.isEmpty()) {
            emptyList()
        } else {
            aliasDao.getAll()
                .filter { it.alias.trim() in aliasKeys }
                .map { SyncAliasPayload(alias = it.alias, canonical = it.canonical, updatedAt = it.updatedAt) }
        }

        SyncPayloadBundle(
            protocolVersion = 1,
            generatedAt = nowIso(),
            datasets = datasets,
            wetWeightLibraries = libraries,
            wetWeights = wetWeights,
            taxonomies = taxonomies,
            aliases = aliases,
        )
    }

    /**
     * 将远端拉取的数据按用户每条抉择写入本机数据库。
     */
    suspend fun applyPulledBundle(
        bundle: SyncPayloadBundle,
        entries: List<SyncDiffEntry>,
    ): SyncApplyResult = withContext(Dispatchers.IO) {
        val entryMap = entries.associateBy { it.category to it.key }
        var pulledNew = 0
        var pulledOverwrite = 0
        var pulledCopy = 0

        // 1. 湿重库先入库，确保湿重条目外键/引用完整
        for (lib in bundle.wetWeightLibraries) {
            val entry = entryMap[SyncCategory.WET_WEIGHT_LIBRARY to lib.id]
            val existing = wetWeightLibraryDao.getById(lib.id)
            when {
                entry == null || entry.status == SyncDiffStatus.REMOTE_ONLY -> {
                    wetWeightLibraryDao.upsert(
                        WetWeightLibraryEntity(
                            id = lib.id,
                            name = lib.name,
                            createdAt = lib.createdAt,
                            updatedAt = lib.updatedAt,
                        ),
                    )
                    if (entry != null) {
                        if (existing == null) pulledNew++ else pulledOverwrite++
                    }
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.USE_REMOTE -> {
                    wetWeightLibraryDao.upsert(
                        WetWeightLibraryEntity(
                            id = lib.id,
                            name = lib.name,
                            createdAt = lib.createdAt,
                            updatedAt = lib.updatedAt,
                        ),
                    )
                    pulledOverwrite++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.KEEP_BOTH_COPY -> {
                    val now = nowIso()
                    wetWeightLibraryDao.upsert(
                        WetWeightLibraryEntity(
                            id = newId(),
                            name = "${lib.name.ifBlank { "湿重库" }}（同步副本）",
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    pulledCopy++
                }
            }
        }

        // 2. 平均湿重条目
        for (w in bundle.wetWeights) {
            val libId = w.libraryId.ifBlank { DEFAULT_WET_WEIGHT_LIBRARY_ID }
            val key = SyncDiffEngine.wetWeightKey(libId, w.nameCn)
            val entry = entryMap[SyncCategory.WET_WEIGHT to key] ?: continue
            when {
                entry.status == SyncDiffStatus.REMOTE_ONLY -> {
                    wetWeightDao.upsert(w.toEntity(libId))
                    pulledNew++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.USE_REMOTE -> {
                    wetWeightDao.upsert(w.toEntity(libId))
                    pulledOverwrite++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.KEEP_BOTH_COPY -> {
                    ensureSyncCopyWetWeightLibrary()
                    wetWeightDao.upsert(w.toEntity(SyncDiffEngine.SYNC_COPY_WET_WEIGHT_LIB_ID))
                    pulledCopy++
                }
            }
        }

        // 3. 分类库
        for (t in bundle.taxonomies) {
            val key = t.nameCn.trim()
            val entry = entryMap[SyncCategory.TAXONOMY to key] ?: continue
            when {
                entry.status == SyncDiffStatus.REMOTE_ONLY -> {
                    taxonomyDao.upsert(t.toEntity())
                    pulledNew++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.USE_REMOTE -> {
                    taxonomyDao.upsert(t.toEntity())
                    pulledOverwrite++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.KEEP_BOTH_COPY -> {
                    // 分类库按中文名唯一，另存副本时附加后缀以保留参考
                    taxonomyDao.upsert(t.copy(nameCn = "${t.nameCn.trim()}（同步副本）").toEntity())
                    pulledCopy++
                }
            }
        }

        // 4. 别名库
        for (a in bundle.aliases) {
            val key = a.alias.trim()
            val entry = entryMap[SyncCategory.ALIAS to key] ?: continue
            when {
                entry.status == SyncDiffStatus.REMOTE_ONLY -> {
                    aliasDao.upsert(AliasEntity(alias = a.alias.trim(), canonical = a.canonical.trim(), updatedAt = a.updatedAt))
                    pulledNew++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.USE_REMOTE -> {
                    aliasDao.upsert(AliasEntity(alias = a.alias.trim(), canonical = a.canonical.trim(), updatedAt = a.updatedAt))
                    pulledOverwrite++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.KEEP_BOTH_COPY -> {
                    aliasDao.upsert(
                        AliasEntity(
                            alias = "${a.alias.trim()}（同步副本）",
                            canonical = a.canonical.trim(),
                            updatedAt = nowIso(),
                        ),
                    )
                    pulledCopy++
                }
            }
        }

        // 5. 数据集
        for (ds in bundle.datasets) {
            val entry = entryMap[SyncCategory.DATASET to ds.id] ?: continue
            when {
                entry.status == SyncDiffStatus.REMOTE_ONLY -> {
                    datasetRepo.save(ds)
                    pulledNew++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.USE_REMOTE -> {
                    datasetRepo.save(ds)
                    pulledOverwrite++
                }
                entry.status == SyncDiffStatus.CONFLICT && entry.conflictChoice == ConflictChoice.KEEP_BOTH_COPY -> {
                    val now = nowIso()
                    val baseTitle = ds.titlePrefix.trim().ifBlank { "未命名数据集" }
                    datasetRepo.save(
                        ds.copy(
                            id = newId(),
                            titlePrefix = "$baseTitle（同步副本）",
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                    pulledCopy++
                }
            }
        }

        val skippedIdentical = entries.count { it.status == SyncDiffStatus.IDENTICAL }
        val keptLocal = entries.count {
            it.status == SyncDiffStatus.CONFLICT && it.conflictChoice == ConflictChoice.KEEP_LOCAL
        }

        SyncApplyResult(
            pulledNew = pulledNew,
            pulledOverwrite = pulledOverwrite,
            pulledCopy = pulledCopy,
            skippedIdentical = skippedIdentical,
            keptLocal = keptLocal,
        )
    }

    /**
     * 主机侧接收来自客户端推送的“客户端独有条目”，以安全非破坏性方式写入（若同 ID 已存在则自动另存副本）。
     */
    suspend fun applyPushedBundleOnHost(bundle: SyncPayloadBundle): Int = withContext(Dispatchers.IO) {
        var applied = 0

        for (lib in bundle.wetWeightLibraries) {
            if (wetWeightLibraryDao.getById(lib.id) == null) {
                wetWeightLibraryDao.upsert(
                    WetWeightLibraryEntity(
                        id = lib.id,
                        name = lib.name,
                        createdAt = lib.createdAt,
                        updatedAt = lib.updatedAt,
                    ),
                )
                applied++
            }
        }

        for (w in bundle.wetWeights) {
            val libId = w.libraryId.ifBlank { DEFAULT_WET_WEIGHT_LIBRARY_ID }
            wetWeightDao.upsert(w.toEntity(libId))
            applied++
        }

        for (t in bundle.taxonomies) {
            taxonomyDao.upsert(t.toEntity())
            applied++
        }

        for (a in bundle.aliases) {
            aliasDao.upsert(AliasEntity(alias = a.alias.trim(), canonical = a.canonical.trim(), updatedAt = a.updatedAt))
            applied++
        }

        for (ds in bundle.datasets) {
            val exists = datasetRepo.getById(ds.id) != null
            val target = if (exists) {
                val now = nowIso()
                ds.copy(
                    id = newId(),
                    titlePrefix = "${ds.titlePrefix.trim().ifBlank { "未命名" }}（同步副本）",
                    createdAt = now,
                    updatedAt = now,
                )
            } else {
                ds
            }
            datasetRepo.save(target)
            applied++
        }

        applied
    }

    private suspend fun ensureSyncCopyWetWeightLibrary() {
        if (wetWeightLibraryDao.getById(SyncDiffEngine.SYNC_COPY_WET_WEIGHT_LIB_ID) == null) {
            val now = nowIso()
            wetWeightLibraryDao.upsert(
                WetWeightLibraryEntity(
                    id = SyncDiffEngine.SYNC_COPY_WET_WEIGHT_LIB_ID,
                    name = SyncDiffEngine.SYNC_COPY_WET_WEIGHT_LIB_NAME,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
    }

    private fun SyncWetWeightPayload.toEntity(targetLibraryId: String): WetWeightEntity {
        return WetWeightEntity(
            nameCn = nameCn.trim(),
            nameLatin = nameLatin,
            wetWeightMg = wetWeightMg,
            groupName = groupName,
            subName = subName,
            origin = origin,
            importBatchId = importBatchId,
            updatedAt = updatedAt.ifBlank { nowIso() },
            libraryId = targetLibraryId,
        )
    }

    private fun SyncTaxonomyPayload.toEntity(): TaxonomyEntity {
        return TaxonomyEntity(
            nameCn = nameCn.trim(),
            nameLatin = nameLatin,
            lvl1 = lvl1,
            lvl2 = lvl2,
            lvl3 = lvl3,
            lvl4 = lvl4,
            lvl5 = lvl5,
            updatedAt = updatedAt.ifBlank { nowIso() },
        )
    }
}
