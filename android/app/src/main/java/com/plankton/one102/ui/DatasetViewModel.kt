package com.plankton.one102.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.plankton.one102.PlanktonApplication
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.DatasetSavePhase
import com.plankton.one102.domain.DatasetSummary
import com.plankton.one102.domain.Id
import com.plankton.one102.domain.QuickCountKey
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.WorkSession
import com.plankton.one102.domain.applyQuickCount
import com.plankton.one102.domain.buildWorkSession
import com.plankton.one102.domain.newId
import com.plankton.one102.domain.nowIso
import com.plankton.one102.domain.shouldMergeQuickCountUndo
import com.plankton.one102.domain.touchDataset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class PendingSpeciesActionKind { EditTaxonomy, EditWetWeight }

data class PendingSpeciesAction(
    val speciesId: Id,
    val kind: PendingSpeciesActionKind,
)

private data class EditSessionMetrics(
    val savePhase: DatasetSavePhase,
    val lastSavedAt: String?,
    val undoCount: Int,
    val redoCount: Int,
)

/**
 * 专注管理数据集生命周期、活动点位、快速计数、防抖落盘与撤销/重做会话。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DatasetViewModel(app: Application) : AndroidViewModel(app) {
    private val application = app as PlanktonApplication
    private val datasetRepo = application.datasetRepository
    private val prefs = application.preferences

    private val updateMutex = Mutex()
    private var pendingSaveJob: Job? = null
    private var pendingDirtyId: String? = null
    private var lastQuickCountKey: QuickCountKey? = null
    private var lastQuickCountAtMs: Long = Long.MIN_VALUE
    private val undoStack = ArrayDeque<Dataset>()
    private val redoStack = ArrayDeque<Dataset>()
    private val maxUndoDepth = 40

    private val _activePointId = MutableStateFlow<Id?>(null)
    val activePointId: StateFlow<Id?> = _activePointId.asStateFlow()

    private val _pendingSpeciesAction = MutableStateFlow<PendingSpeciesAction?>(null)
    val pendingSpeciesAction: StateFlow<PendingSpeciesAction?> = _pendingSpeciesAction.asStateFlow()

    private val _readOnlyEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val readOnlyEvents = _readOnlyEvents.asSharedFlow()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private val _undoCount = MutableStateFlow(0)
    private val _redoCount = MutableStateFlow(0)
    private val _savePhase = MutableStateFlow(DatasetSavePhase.Saved)
    private val _lastSavedAt = MutableStateFlow<String?>(null)

    private val _draftDataset = MutableStateFlow<Dataset?>(null)
    val currentDataset: StateFlow<Dataset?> = _draftDataset.asStateFlow()

    private val _datasetPageSize = MutableStateFlow(30)

    val datasetSummaries: StateFlow<List<DatasetSummary>> = _datasetPageSize
        .flatMapLatest { datasetRepo.observeSummaries(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val datasetTotalCount: StateFlow<Int> = datasetRepo.observeCount().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = 0,
    )

    val currentDatasetId: StateFlow<String?> = prefs.currentDatasetId.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    private val editSessionMetrics = combine(_savePhase, _lastSavedAt, _undoCount, _redoCount) { phase, savedAt, undo, redo ->
        EditSessionMetrics(phase, savedAt, undo, redo)
    }

    fun buildWorkSessionFlow(backgroundTaskCount: StateFlow<Int>): StateFlow<WorkSession> {
        return combine(
            _draftDataset,
            _activePointId,
            editSessionMetrics,
            backgroundTaskCount,
        ) { dataset, pointId, metrics, activeTasks ->
            buildWorkSession(
                dataset = dataset,
                activePointId = pointId,
                savePhase = metrics.savePhase,
                lastSavedAt = metrics.lastSavedAt,
                undoCount = metrics.undoCount,
                redoCount = metrics.redoCount,
                activeTaskCount = activeTasks,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = buildWorkSession(null, null, DatasetSavePhase.Saved, null, 0, 0, 0),
        )
    }

    init {
        viewModelScope.launch {
            ensureCurrentDataset()
        }
        viewModelScope.launch {
            currentDatasetId
                .flatMapLatest { id ->
                    if (id.isNullOrBlank()) flowOf(null) else datasetRepo.observeById(id)
                }
                .collect { ds ->
                    if (ds == null) {
                        ensureCurrentDataset()
                    } else {
                        val prevId = _draftDataset.value?.id
                        if (prevId != ds.id) {
                            clearUndoRedo()
                        }
                        _draftDataset.value = ds
                        pendingDirtyId = null
                        _savePhase.value = DatasetSavePhase.Saved
                        _lastSavedAt.value = ds.updatedAt
                    }
                }
        }
    }

    private suspend fun ensureCurrentDataset(settingsOverride: Settings? = null) {
        val count = datasetRepo.countAll()
        if (count <= 0) {
            val currentSettings = settingsOverride ?: prefs.settings.first()
            val ds = datasetRepo.createNew(currentSettings)
            prefs.setCurrentDatasetId(ds.id)
            return
        }

        val curId = currentDatasetId.value
        val exists = curId != null && datasetRepo.exists(curId)
        if (!exists) {
            val latest = datasetRepo.getLatestId()
            prefs.setCurrentDatasetId(latest)
        }
    }

    fun selectDataset(id: String) {
        viewModelScope.launch {
            flushPendingSave()
            prefs.setCurrentDatasetId(id)
        }
    }

    fun createNewDataset(settings: Settings) {
        viewModelScope.launch {
            flushPendingSave()
            val ds = datasetRepo.createNew(settings)
            prefs.setCurrentDatasetId(ds.id)
        }
    }

    fun duplicateDataset(id: String) {
        viewModelScope.launch {
            flushPendingSave()
            val copy = datasetRepo.duplicate(id) ?: return@launch
            prefs.setCurrentDatasetId(copy.id)
        }
    }

    fun importNewDataset(dataset: Dataset) {
        viewModelScope.launch {
            flushPendingSave()
            datasetRepo.save(dataset)
            prefs.setCurrentDatasetId(dataset.id)
        }
    }

    fun createTemplateDataset(resetCounts: Boolean = true) {
        viewModelScope.launch {
            flushPendingSave()
            val cur = _draftDataset.value ?: return@launch
            val now = nowIso()
            val nextPoints = cur.points
            val nextSpecies = if (resetCounts) {
                cur.species.map { sp ->
                    sp.copy(countsByPointId = nextPoints.associate { it.id to 0 })
                }
            } else {
                cur.species
            }
            val copy = cur.copy(
                id = newId(),
                createdAt = now,
                updatedAt = now,
                species = nextSpecies,
                lastAutoMatch = null,
                readOnly = false,
                snapshotAt = null,
                snapshotSourceId = null,
            )
            datasetRepo.save(copy)
            prefs.setCurrentDatasetId(copy.id)
        }
    }

    fun deleteDataset(id: String) {
        viewModelScope.launch {
            val wasCurrent = currentDatasetId.value == id
            if (wasCurrent) flushPendingSave()
            datasetRepo.deleteById(id)
            if (wasCurrent) ensureCurrentDataset()
        }
    }

    fun updateCurrentDataset(updater: (Dataset) -> Dataset) {
        viewModelScope.launch {
            updateMutex.withLock {
                val cur = _draftDataset.value ?: return@withLock
                if (cur.readOnly) {
                    _readOnlyEvents.tryEmit("当前数据集为只读快照，请先复制为新数据集再编辑。")
                    return@withLock
                }
                val updated = updater(cur)
                if (updated == cur) return@withLock
                lastQuickCountKey = null
                pushUndo(cur)
                val next = touchDataset(updated)
                _draftDataset.value = next
                pendingDirtyId = next.id
                _savePhase.value = DatasetSavePhase.Unsaved
                refreshUndoRedoFlags()

                pendingSaveJob?.cancel()
                pendingSaveJob = viewModelScope.launch {
                    delay(350)
                    flushPendingSave()
                }
            }
        }
    }

    fun updateCurrentDatasetInBackground(
        updater: (Dataset) -> Dataset,
        onApplied: (Dataset) -> Unit = {},
    ) {
        viewModelScope.launch {
            updateMutex.withLock {
                val cur = _draftDataset.value ?: return@withLock
                if (cur.readOnly) {
                    _readOnlyEvents.tryEmit("当前数据集为只读快照，请先复制为新数据集再编辑。")
                    return@withLock
                }
                val updated = withContext(Dispatchers.Default) { updater(cur) }
                if (updated == cur) return@withLock
                lastQuickCountKey = null
                pushUndo(cur)
                val next = touchDataset(updated)
                _draftDataset.value = next
                pendingDirtyId = next.id
                _savePhase.value = DatasetSavePhase.Unsaved
                refreshUndoRedoFlags()

                pendingSaveJob?.cancel()
                pendingSaveJob = viewModelScope.launch {
                    delay(350)
                    flushPendingSave()
                }
                onApplied(next)
            }
        }
    }

    fun adjustQuickCount(speciesId: Id, pointId: Id, delta: Int) {
        if (delta == 0) return
        viewModelScope.launch {
            updateMutex.withLock {
                val cur = _draftDataset.value ?: return@withLock
                if (cur.readOnly) {
                    _readOnlyEvents.tryEmit("当前数据集为只读快照，请先复制为新数据集再编辑。")
                    return@withLock
                }
                val outcome = withContext(Dispatchers.Default) {
                    applyQuickCount(cur, speciesId, pointId, delta)
                }
                if (outcome.dataset == cur) return@withLock

                val now = System.currentTimeMillis()
                val key = QuickCountKey(cur.id, speciesId, pointId)
                if (!shouldMergeQuickCountUndo(lastQuickCountKey, key, now - lastQuickCountAtMs)) {
                    pushUndo(cur)
                }
                lastQuickCountKey = key
                lastQuickCountAtMs = now

                val next = touchDataset(outcome.dataset)
                _draftDataset.value = next
                pendingDirtyId = next.id
                _savePhase.value = DatasetSavePhase.Unsaved
                refreshUndoRedoFlags()

                pendingSaveJob?.cancel()
                pendingSaveJob = viewModelScope.launch {
                    delay(350)
                    flushPendingSave()
                }
            }
        }
    }

    fun undoDatasetEdit() {
        viewModelScope.launch {
            updateMutex.withLock {
                val cur = _draftDataset.value ?: return@withLock
                val prev = undoStack.removeLastOrNull() ?: return@withLock
                lastQuickCountKey = null
                pushRedo(cur)
                val next = touchDataset(prev.copy(updatedAt = nowIso()))
                _draftDataset.value = next
                pendingDirtyId = next.id
                _savePhase.value = DatasetSavePhase.Unsaved
                refreshUndoRedoFlags()
                pendingSaveJob?.cancel()
                pendingSaveJob = viewModelScope.launch {
                    delay(120)
                    flushPendingSave()
                }
            }
        }
    }

    fun redoDatasetEdit() {
        viewModelScope.launch {
            updateMutex.withLock {
                val cur = _draftDataset.value ?: return@withLock
                val nextFromRedo = redoStack.removeLastOrNull() ?: return@withLock
                lastQuickCountKey = null
                pushUndo(cur)
                val next = touchDataset(nextFromRedo.copy(updatedAt = nowIso()))
                _draftDataset.value = next
                pendingDirtyId = next.id
                _savePhase.value = DatasetSavePhase.Unsaved
                refreshUndoRedoFlags()
                pendingSaveJob?.cancel()
                pendingSaveJob = viewModelScope.launch {
                    delay(120)
                    flushPendingSave()
                }
            }
        }
    }

    fun setActivePointId(id: Id) {
        _activePointId.value = id
    }

    fun clearActivePointId() {
        _activePointId.value = null
    }

    fun requestSpeciesAction(speciesId: Id, kind: PendingSpeciesActionKind) {
        _pendingSpeciesAction.value = PendingSpeciesAction(speciesId = speciesId, kind = kind)
    }

    fun clearPendingSpeciesAction() {
        _pendingSpeciesAction.value = null
    }

    suspend fun flushPendingSave() {
        updateMutex.withLock {
            val dirtyId = pendingDirtyId ?: return@withLock
            val ds = _draftDataset.value ?: return@withLock
            if (ds.id != dirtyId) {
                pendingDirtyId = null
                return@withLock
            }
            pendingDirtyId = null
            _savePhase.value = DatasetSavePhase.Saving
            runCatching { datasetRepo.save(ds) }
                .onSuccess {
                    _lastSavedAt.value = ds.updatedAt
                    _savePhase.value = DatasetSavePhase.Saved
                }
                .onFailure { error ->
                    pendingDirtyId = dirtyId
                    _savePhase.value = DatasetSavePhase.Unsaved
                    _readOnlyEvents.tryEmit("保存失败：${error.message ?: "请稍后重试"}")
                }
        }
    }

    fun renameDataset(id: String, titlePrefix: String) {
        viewModelScope.launch {
            val cur = _draftDataset.value
            if (cur != null && cur.id == id) {
                updateCurrentDataset { it.copy(titlePrefix = titlePrefix) }
                return@launch
            }
            val ds = datasetRepo.getById(id) ?: return@launch
            if (ds.readOnly) {
                _readOnlyEvents.tryEmit("当前数据集为只读快照，请先复制为新数据集再重命名。")
                return@launch
            }
            datasetRepo.save(ds.copy(titlePrefix = titlePrefix))
        }
    }

    fun createSnapshotNow(source: Dataset, reason: String) {
        if (source.readOnly) return
        viewModelScope.launch {
            flushPendingSave()
            datasetRepo.createSnapshot(source, reason)
        }
    }

    suspend fun createSnapshotSync(source: Dataset, reason: String) {
        if (source.readOnly) return
        datasetRepo.createSnapshot(source, reason)
    }

    fun loadMoreDatasets() {
        viewModelScope.launch {
            val total = datasetTotalCount.value
            if (_datasetPageSize.value >= total) return@launch
            _datasetPageSize.value = (_datasetPageSize.value + 30).coerceAtMost(total)
        }
    }

    suspend fun getDatasetById(id: String): Dataset? {
        return datasetRepo.getById(id)
    }

    private fun pushUndo(dataset: Dataset) {
        if (undoStack.size >= maxUndoDepth) undoStack.removeFirst()
        undoStack.addLast(dataset)
        redoStack.clear()
        refreshUndoRedoFlags()
    }

    private fun pushRedo(dataset: Dataset) {
        if (redoStack.size >= maxUndoDepth) redoStack.removeFirst()
        redoStack.addLast(dataset)
        refreshUndoRedoFlags()
    }

    private fun clearUndoRedo() {
        undoStack.clear()
        redoStack.clear()
        lastQuickCountKey = null
        refreshUndoRedoFlags()
    }

    private fun refreshUndoRedoFlags() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
        _undoCount.value = undoStack.size
        _redoCount.value = redoStack.size
    }
}
