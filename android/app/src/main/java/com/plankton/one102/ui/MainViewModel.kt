package com.plankton.one102.ui

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.plankton.one102.data.repo.BackupExportOptions
import com.plankton.one102.data.repo.BackupImportOptions
import com.plankton.one102.data.repo.BackupSummary
import com.plankton.one102.domain.ApiConfig
import com.plankton.one102.domain.ApiConnection
import com.plankton.one102.domain.ApiInvocationRecord
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.DatasetSummary
import com.plankton.one102.domain.Id
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.WorkSession
import com.plankton.one102.voiceassistant.VoiceAssistantResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 轻量协调器门面（Facade）：
 * 所有真实状态与业务逻辑均已拆分至独立的 4 个领域 ViewModel：
 * - [DatasetViewModel]：数据集生命周期、活动点位、快速计数、撤销/重做与快照
 * - [ImportExportViewModel]：备份导入导出、图片识别、预览计算核对/报告、助手 AI 任务与全局进度反馈
 * - [SettingsViewModel]：设置持久化、API 中心测速与调用记录、语音助手载荷
 * - [DatabaseViewModel]：内置与自定义物种/湿重/分类数据库管理
 */
class MainViewModel(
    app: Application,
    val datasetVm: DatasetViewModel,
    val importExportVm: ImportExportViewModel,
    val settingsVm: SettingsViewModel,
) : AndroidViewModel(app) {

    // 兼容默认无参构造（仅当未通过 Factory 注入时兜底，正常入口均由 PlanktonApp 共享注入）
    constructor(app: Application) : this(
        app = app,
        datasetVm = DatasetViewModel(app),
        importExportVm = ImportExportViewModel(app),
        settingsVm = SettingsViewModel(app),
    )

    // --- DatasetViewModel 委托 ---
    val activePointId: StateFlow<Id?> get() = datasetVm.activePointId
    val pendingSpeciesAction: StateFlow<PendingSpeciesAction?> get() = datasetVm.pendingSpeciesAction
    val readOnlyEvents: SharedFlow<String> get() = datasetVm.readOnlyEvents
    val canUndo: StateFlow<Boolean> get() = datasetVm.canUndo
    val canRedo: StateFlow<Boolean> get() = datasetVm.canRedo
    val currentDataset: StateFlow<Dataset?> get() = datasetVm.currentDataset
    val datasetSummaries: StateFlow<List<DatasetSummary>> get() = datasetVm.datasetSummaries
    val datasetTotalCount: StateFlow<Int> get() = datasetVm.datasetTotalCount
    val currentDatasetId: StateFlow<String?> get() = datasetVm.currentDatasetId

    val workSession: StateFlow<WorkSession> =
        datasetVm.buildWorkSessionFlow(importExportVm.backgroundTaskCount)

    fun selectDataset(id: String) = datasetVm.selectDataset(id)
    fun createNewDataset() = datasetVm.createNewDataset(settingsVm.settings.value)
    fun duplicateDataset(id: String) = datasetVm.duplicateDataset(id)
    fun importNewDataset(dataset: Dataset) = datasetVm.importNewDataset(dataset)
    fun createTemplateDataset(resetCounts: Boolean = true) = datasetVm.createTemplateDataset(resetCounts)
    fun deleteDataset(id: String) = datasetVm.deleteDataset(id)
    fun updateCurrentDataset(updater: (Dataset) -> Dataset) = datasetVm.updateCurrentDataset(updater)
    fun updateCurrentDatasetInBackground(updater: (Dataset) -> Dataset, onApplied: (Dataset) -> Unit = {}) =
        datasetVm.updateCurrentDatasetInBackground(updater, onApplied)

    fun adjustQuickCount(speciesId: Id, pointId: Id, delta: Int) = datasetVm.adjustQuickCount(speciesId, pointId, delta)
    fun undoDatasetEdit() = datasetVm.undoDatasetEdit()
    fun redoDatasetEdit() = datasetVm.redoDatasetEdit()
    fun setActivePointId(id: Id) = datasetVm.setActivePointId(id)
    fun clearActivePointId() = datasetVm.clearActivePointId()
    fun requestSpeciesAction(speciesId: Id, kind: PendingSpeciesActionKind) =
        datasetVm.requestSpeciesAction(speciesId, kind)

    fun clearPendingSpeciesAction() = datasetVm.clearPendingSpeciesAction()
    fun renameDataset(id: String, titlePrefix: String) = datasetVm.renameDataset(id, titlePrefix)
    fun createSnapshotNow(source: Dataset, reason: String) = datasetVm.createSnapshotNow(source, reason)
    fun loadMoreDatasets() = datasetVm.loadMoreDatasets()
    suspend fun getDatasetById(id: String): Dataset? = datasetVm.getDatasetById(id)

    // --- SettingsViewModel 委托 ---
    val settings: StateFlow<Settings> get() = settingsVm.settings
    val api1Health: StateFlow<ApiHealthState?> get() = settingsVm.api1Health
    val api2Health: StateFlow<ApiHealthState?> get() = settingsVm.api2Health
    val apiHealthRecent: StateFlow<List<ApiHealthEntry>> get() = settingsVm.apiHealthRecent
    val voiceAssistantPayload: StateFlow<VoiceAssistantResult?> get() = settingsVm.voiceAssistantPayload

    fun saveSettings(next: Settings) = settingsVm.saveSettings(next)
    fun ensureApiCenterMigration(current: Settings) = settingsVm.ensureApiCenterMigration(current)
    fun setApiHealth(index: Int, state: ApiHealthState?) = settingsVm.setApiHealth(index, state)
    suspend fun checkApis(settings: Settings): Pair<ApiHealthState, ApiHealthState> =
        settingsVm.checkApis(settings) { feedback -> importExportVm.setTaskFeedback(feedback) }

    fun checkApiConnection(connection: ApiConnection, onDone: (ApiConnection) -> Unit) =
        settingsVm.checkApiConnection(connection, onDone)

    fun checkSavedApiConnection(connectionId: String) = settingsVm.checkSavedApiConnection(connectionId)
    fun recordApiInvocation(current: Settings, record: ApiInvocationRecord) =
        settingsVm.recordApiInvocation(current, record)

    fun registerVoiceAssistantRequest(requestId: String) = settingsVm.registerVoiceAssistantRequest(requestId)
    fun cancelVoiceAssistantRequest(requestId: String) = settingsVm.cancelVoiceAssistantRequest(requestId)
    fun pushVoiceAssistantPayload(payload: VoiceAssistantResult) = settingsVm.pushVoiceAssistantPayload(payload)
    fun clearVoiceAssistantPayload() = settingsVm.clearVoiceAssistantPayload()

    // --- ImportExportViewModel 委托 ---
    val lastExportUri: StateFlow<String?> get() = importExportVm.lastExportUri
    val lastExportAt: StateFlow<String?> get() = importExportVm.lastExportAt
    val taskFeedback: StateFlow<TaskFeedbackState> get() = importExportVm.taskFeedback
    val assistantState: StateFlow<AssistantUiState> get() = importExportVm.assistantState
    val previewState: StateFlow<PreviewUiState> get() = importExportVm.previewState
    val previewCommand: StateFlow<PreviewCommand?> get() = importExportVm.previewCommand
    val imageImportState: StateFlow<ImageImportUiState> get() = importExportVm.imageImportState

    fun clearTaskFeedback() = importExportVm.clearTaskFeedback()
    fun resetAssistantState(datasetId: String?) = importExportVm.resetAssistantState(datasetId)
    fun updateAssistantQuestion(text: String) = importExportVm.updateAssistantQuestion(text)
    fun setAssistantIncludeTrace(value: Boolean) = importExportVm.setAssistantIncludeTrace(value)
    fun clearAssistantReplies() = importExportVm.clearAssistantReplies()
    fun clearAssistantTrace(pointId: String? = null) = importExportVm.clearAssistantTrace(pointId)
    fun updateAssistantFixState(update: (AssistantFixState) -> AssistantFixState) =
        importExportVm.updateAssistantFixState(update)

    fun updateAssistantTraceState(update: (AssistantTraceState) -> AssistantTraceState) =
        importExportVm.updateAssistantTraceState(update)

    fun updateAssistantApiCheckBusy(busy: Boolean) = importExportVm.updateAssistantApiCheckBusy(busy)
    fun resetPreviewState(datasetId: String?) = importExportVm.resetPreviewState(datasetId)
    fun resetImageImportState(datasetId: String?) = importExportVm.resetImageImportState(datasetId)
    fun updateImageImportState(update: (ImageImportUiState) -> ImageImportUiState) =
        importExportVm.updateImageImportState(update)

    fun updatePreviewCalcState(update: (PreviewCalcCheckState) -> PreviewCalcCheckState) =
        importExportVm.updatePreviewCalcState(update)

    fun updatePreviewReportState(update: (PreviewReportState) -> PreviewReportState) =
        importExportVm.updatePreviewReportState(update)

    fun clearPreviewCalcResults() = importExportVm.clearPreviewCalcResults()
    fun clearPreviewReportResults() = importExportVm.clearPreviewReportResults()
    fun requestPreviewCommand(command: PreviewCommand) = importExportVm.requestPreviewCommand(command)
    fun clearPreviewCommand() = importExportVm.clearPreviewCommand()

    fun startPreviewReport(prompt: String, settings: Settings) =
        importExportVm.startPreviewReport(prompt, settings) { s, record ->
            settingsVm.recordApiInvocation(s, record)
        }

    fun startPreviewCalcCheck(dataset: Dataset, settings: Settings) =
        importExportVm.startPreviewCalcCheck(dataset, settings)

    fun launchAssistantTask(block: suspend CoroutineScope.() -> Unit): Job =
        importExportVm.launchAssistantTask(block)

    fun launchImageImportTask(block: suspend CoroutineScope.() -> Unit): Job =
        importExportVm.launchImageImportTask(block)

    fun cancelImageImport() = importExportVm.cancelImageImport()

    fun startAssistantAiTask(
        prompt: String,
        api1: ApiConfig,
        api2: ApiConfig,
        useDualApi: Boolean,
        taskLabel: String,
    ) = importExportVm.startAssistantAiTask(
        prompt = prompt,
        api1 = api1,
        api2 = api2,
        useDualApi = useDualApi,
        taskLabel = taskLabel,
        currentSettingsProvider = { settingsVm.settings.value },
        onRecordInvocation = { s, record -> settingsVm.recordApiInvocation(s, record) },
    )

    fun startAssistantTrace(dataset: Dataset, pointId: String, builder: suspend (Dataset, String) -> String) =
        importExportVm.startAssistantTrace(dataset, pointId, builder)

    fun readBackupSummary(
        contentResolver: ContentResolver,
        uri: Uri,
        password: String? = null,
        onDone: (Result<BackupSummary>) -> Unit,
    ) = importExportVm.readBackupSummary(contentResolver, uri, password, onDone)

    fun exportBackup(
        contentResolver: ContentResolver,
        uri: Uri,
        options: BackupExportOptions = BackupExportOptions(),
        onDone: (Result<Unit>) -> Unit,
    ) = importExportVm.exportBackup(
        contentResolver = contentResolver,
        uri = uri,
        options = options,
        flushPendingSave = { datasetVm.flushPendingSave() },
        onDone = onDone,
    )

    fun importBackup(
        contentResolver: ContentResolver,
        uri: Uri,
        options: BackupImportOptions = BackupImportOptions(),
        onDone: (Result<Int>) -> Unit,
    ) = importExportVm.importBackup(
        contentResolver = contentResolver,
        uri = uri,
        options = options,
        flushPendingSave = { datasetVm.flushPendingSave() },
        beforeImportSnapshot = {
            datasetVm.currentDataset.value?.takeUnless { it.readOnly }?.let { source ->
                datasetVm.createSnapshotSync(source, "导入备份前")
            }
        },
        onDone = onDone,
    )

    companion object {
        fun factory(
            app: Application,
            datasetVm: DatasetViewModel,
            importExportVm: ImportExportViewModel,
            settingsVm: SettingsViewModel,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
                    return MainViewModel(app, datasetVm, importExportVm, settingsVm) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
