package com.plankton.one102.ui

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.plankton.one102.PlanktonApplication
import com.plankton.one102.data.api.ApiRouting
import com.plankton.one102.data.api.ApiTaskExecutor
import com.plankton.one102.data.api.CalcAuditOutput
import com.plankton.one102.data.api.CalcAuditPointInput
import com.plankton.one102.data.api.ChatCompletionClient
import com.plankton.one102.data.api.applyCalcAuditOutputs
import com.plankton.one102.data.api.buildCalcAuditBatchPrompt
import com.plankton.one102.data.api.buildCalcAuditPointInput
import com.plankton.one102.data.api.buildCalcAuditPointPrompt
import com.plankton.one102.data.api.buildCalcAuditRepairPrompt
import com.plankton.one102.data.api.callAiWithContinuation
import com.plankton.one102.data.api.parseCalcAuditOutputFromText
import com.plankton.one102.data.api.parseCalcAuditOutputsFromText
import com.plankton.one102.data.repo.BackupExportOptions
import com.plankton.one102.data.repo.BackupImportOptions
import com.plankton.one102.data.repo.BackupSummary
import com.plankton.one102.domain.ApiConfig
import com.plankton.one102.domain.ApiInvocationRecord
import com.plankton.one102.domain.ApiRouteMode
import com.plankton.one102.domain.ApiTaskType
import com.plankton.one102.domain.Dataset
import com.plankton.one102.domain.DatasetCalc
import com.plankton.one102.domain.IssueLevel
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.calcDataset
import com.plankton.one102.domain.diffCalc
import com.plankton.one102.domain.nowIso
import com.plankton.one102.domain.toConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TaskFeedbackState(
    val running: Boolean = false,
    val title: String = "",
    val detail: String = "",
    val level: IssueLevel = IssueLevel.Info,
)

/**
 * 专注管理导入导出、备份恢复、图片识别任务、预览核对/报告与助手 AI 后台任务状态。
 */
class ImportExportViewModel(app: Application) : AndroidViewModel(app) {
    private val application = app as PlanktonApplication
    private val backupRepo = application.backupRepository
    private val prefs = application.preferences

    private val assistantClient = ChatCompletionClient()
    private val apiTaskExecutor = ApiTaskExecutor(assistantClient)

    private var assistantAiJob: Job? = null
    private var assistantTraceJob: Job? = null
    private var previewCalcJob: Job? = null
    private var previewReportJob: Job? = null
    private var imageImportJob: Job? = null

    val lastExportUri: StateFlow<String?> = prefs.lastExportUri.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    val lastExportAt: StateFlow<String?> = prefs.lastExportAt.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    private val _taskFeedback = MutableStateFlow(TaskFeedbackState())
    val taskFeedback: StateFlow<TaskFeedbackState> = _taskFeedback.asStateFlow()

    private val _assistantState = MutableStateFlow(AssistantUiState())
    val assistantState: StateFlow<AssistantUiState> = _assistantState.asStateFlow()

    private val _previewState = MutableStateFlow(PreviewUiState())
    val previewState: StateFlow<PreviewUiState> = _previewState.asStateFlow()

    private val _previewCommand = MutableStateFlow<PreviewCommand?>(null)
    val previewCommand: StateFlow<PreviewCommand?> = _previewCommand.asStateFlow()

    private val _imageImportState = MutableStateFlow(ImageImportUiState())
    val imageImportState: StateFlow<ImageImportUiState> = _imageImportState.asStateFlow()

    val backgroundTaskCount: StateFlow<Int> = combine(_taskFeedback, _imageImportState) { task, image ->
        (if (task.running) 1 else 0) + (if (image.busy) 1 else 0)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = 0,
    )

    fun setTaskFeedback(state: TaskFeedbackState) {
        _taskFeedback.value = state
    }

    fun clearTaskFeedback() {
        _taskFeedback.value = TaskFeedbackState()
    }

    fun resetAssistantState(datasetId: String?) {
        _assistantState.value = AssistantUiState(datasetId = datasetId)
    }

    fun updateAssistantQuestion(text: String) {
        _assistantState.update { state -> state.copy(ai = state.ai.copy(question = text)) }
    }

    fun setAssistantIncludeTrace(value: Boolean) {
        _assistantState.update { state -> state.copy(trace = state.trace.copy(includeTrace = value)) }
    }

    fun clearAssistantReplies() {
        _assistantState.update { state ->
            state.copy(
                ai = state.ai.copy(
                    answer1 = "",
                    answer2 = "",
                    answer1Label = "",
                    answer2Label = "",
                    error = null,
                    busy = false,
                    taskLabel = "",
                    lastUpdatedAt = null,
                ),
            )
        }
    }

    fun clearAssistantTrace(pointId: String? = null) {
        _assistantState.update { state ->
            val nextMap = if (pointId == null) emptyMap() else state.trace.byPointId - pointId
            state.copy(trace = state.trace.copy(byPointId = nextMap, error = null, busyPointId = null))
        }
    }

    fun updateAssistantFixState(update: (AssistantFixState) -> AssistantFixState) {
        _assistantState.update { state -> state.copy(fix = update(state.fix)) }
    }

    fun updateAssistantTraceState(update: (AssistantTraceState) -> AssistantTraceState) {
        _assistantState.update { state -> state.copy(trace = update(state.trace)) }
    }

    fun updateAssistantApiCheckBusy(busy: Boolean) {
        _assistantState.update { state -> state.copy(apiCheckBusy = busy) }
    }

    fun resetPreviewState(datasetId: String?) {
        previewCalcJob?.cancel()
        previewReportJob?.cancel()
        _previewState.value = PreviewUiState(datasetId = datasetId)
    }

    fun resetImageImportState(datasetId: String?) {
        _imageImportState.value = ImageImportUiState(datasetId = datasetId)
    }

    fun updateImageImportState(update: (ImageImportUiState) -> ImageImportUiState) {
        _imageImportState.update(update)
    }

    fun updatePreviewCalcState(update: (PreviewCalcCheckState) -> PreviewCalcCheckState) {
        _previewState.update { state -> state.copy(calcCheck = update(state.calcCheck)) }
    }

    fun updatePreviewReportState(update: (PreviewReportState) -> PreviewReportState) {
        _previewState.update { state -> state.copy(report = update(state.report)) }
    }

    fun clearPreviewCalcResults() {
        previewCalcJob?.cancel()
        _previewState.update { state ->
            state.copy(
                calcCheck = state.calcCheck.copy(
                    busy = false,
                    message = null,
                    error = null,
                    apiCalc1 = null,
                    apiCalc2 = null,
                    apiWarn1 = emptyList(),
                    apiWarn2 = emptyList(),
                    source1Label = "",
                    source2Label = "",
                    diffReport1 = null,
                    diffReport2 = null,
                    calcSource = CalcSource.Internal,
                    lastUpdatedAt = null,
                ),
            )
        }
    }

    fun clearPreviewReportResults() {
        previewReportJob?.cancel()
        _previewState.update { state ->
            state.copy(
                report = state.report.copy(
                    busy = false,
                    progress = null,
                    error = null,
                    text1 = null,
                    text2 = null,
                    source1Label = "",
                    source2Label = "",
                    lastUpdatedAt = null,
                ),
            )
        }
    }

    fun requestPreviewCommand(command: PreviewCommand) {
        _previewCommand.value = command
    }

    fun clearPreviewCommand() {
        _previewCommand.value = null
    }

    fun startPreviewReport(
        prompt: String,
        settings: Settings,
        onRecordInvocation: (Settings, ApiInvocationRecord) -> Unit,
    ) {
        previewReportJob?.cancel()
        val snapshot = _previewState.value.report
        if (!settings.aiAssistantEnabled) {
            _previewState.update { state -> state.copy(report = snapshot.copy(error = "请先在设置中开启 AI 功能。", busy = false)) }
            return
        }
        if (!ApiRouting.resolve(settings, ApiTaskType.Report).hasPrimary) {
            _previewState.update { state -> state.copy(report = snapshot.copy(error = "请先在 API 中心为报告生成分配服务和模型。", busy = false)) }
            return
        }

        _previewState.update { state ->
            state.copy(
                report = snapshot.copy(
                    busy = true,
                    progress = "生成中…",
                    error = null,
                    text1 = null,
                    text2 = null,
                ),
            )
        }

        previewReportJob = viewModelScope.launch {
            val routeMode = if (snapshot.useApi1 && snapshot.useApi2) ApiRouteMode.Dual else ApiRouteMode.Specific
            val result = apiTaskExecutor.callText(
                settings = settings,
                task = ApiTaskType.Report,
                prompt = prompt,
                maxTokens = 1600,
                modeOverride = routeMode,
                onRecord = { record -> onRecordInvocation(settings, record) },
            )

            _previewState.update { state ->
                state.copy(
                    report = state.report.copy(
                        busy = false,
                        progress = null,
                        text1 = result.primaryText,
                        text2 = result.secondaryText,
                        source1Label = result.primaryConnection?.name.orEmpty(),
                        source2Label = result.secondaryConnection?.name.orEmpty(),
                        error = result.error?.takeIf { result.primaryText == null && result.secondaryText == null },
                        lastUpdatedAt = nowIso(),
                    ),
                )
            }
        }
    }

    fun startPreviewCalcCheck(dataset: Dataset, settings: Settings) {
        previewCalcJob?.cancel()
        val snapshot = _previewState.value.calcCheck
        val calcPlan = ApiRouting.resolve(settings, ApiTaskType.CalculationCheck)
        val calcPrimary = calcPlan.primary?.toConfig()
        val calcSecondary = (calcPlan.secondary ?: calcPlan.fallback)?.toConfig()
        if (!settings.aiAssistantEnabled) {
            _previewState.update { state -> state.copy(calcCheck = snapshot.copy(error = "请先在设置中开启 AI 功能。", busy = false)) }
            return
        }
        if (!snapshot.useApi1 && !snapshot.useApi2) {
            _previewState.update { state -> state.copy(calcCheck = snapshot.copy(error = "请至少选择一个服务。", busy = false)) }
            return
        }
        if (snapshot.useApi1 && (calcPrimary == null || !hasApi(calcPrimary))) {
            _previewState.update { state -> state.copy(calcCheck = snapshot.copy(error = "请先在 API 中心为计算核对分配主服务和模型。", busy = false)) }
            return
        }
        if (snapshot.useApi2 && (calcSecondary == null || !hasApi(calcSecondary))) {
            _previewState.update { state -> state.copy(calcCheck = snapshot.copy(error = "双 API 核对需要在 API 中心分配第二服务和模型。", busy = false)) }
            return
        }

        _previewState.update { state ->
            state.copy(
                calcCheck = snapshot.copy(
                    busy = true,
                    message = null,
                    error = null,
                    apiCalc1 = null,
                    apiCalc2 = null,
                    apiWarn1 = emptyList(),
                    apiWarn2 = emptyList(),
                    diffReport1 = null,
                    diffReport2 = null,
                ),
            )
        }

        previewCalcJob = viewModelScope.launch {
            val internalCalc = calcDataset(dataset)
            val auditInputs = dataset.points.indices.map { buildCalcAuditPointInput(dataset, internalCalc, it) }
            val totalPoints = auditInputs.size
            val batchSize = calcAuditBatchSize(dataset.species.size, totalPoints)

            suspend fun callOne(api: ApiConfig, label: String): CalcAuditRunResult {
                val warnings = mutableListOf<String>()
                val outputs = mutableListOf<CalcAuditOutput>()
                var callFail = 0
                var parseFail = 0
                var rateLimited = false
                var authFailed = false
                var checkedPoints = 0
                var firstCallFail: String? = null
                var firstParseFail: String? = null
                val pending = ArrayDeque<List<CalcAuditPointInput>>()
                auditInputs.chunked(batchSize).forEach { pending.add(it) }

                suspend fun retrySingle(input: CalcAuditPointInput): List<CalcAuditOutput>? {
                    val prompt = buildCalcAuditPointPrompt(input, decimals = 8, strictJsonOnly = true)
                    val raw = try {
                        assistantClient.call(api, prompt, maxTokens = 700)
                    } catch (_: Exception) {
                        return null
                    }
                    var single = parseCalcAuditOutputFromText(raw)
                    if (single == null) {
                        val repaired = try {
                            assistantClient.call(api, buildCalcAuditRepairPrompt(raw), maxTokens = 500)
                        } catch (_: Exception) {
                            null
                        }
                        single = repaired?.let { parseCalcAuditOutputFromText(it) }
                    }
                    return single?.let { listOf(it) }
                }

                while (pending.isNotEmpty()) {
                    if (rateLimited || authFailed) break
                    val batch = pending.removeFirst()
                    val pointLabel = batch.joinToString("、") { it.point.label.ifBlank { (it.point.idx + 1).toString() } }
                    val prompt = buildCalcAuditBatchPrompt(batch, decimals = 8, strictJsonOnly = true)
                    val maxTokens = if (batch.size <= 2) 900 else 1200

                    val raw = try {
                        assistantClient.call(api, prompt, maxTokens = maxTokens)
                    } catch (e: Exception) {
                        val msg = e.message ?: "未知错误"
                        when {
                            isRateLimitError(msg) -> rateLimited = true
                            isAuthError(msg) -> authFailed = true
                            else -> {
                                callFail += 1
                                if (firstCallFail == null) firstCallFail = pointLabel
                            }
                        }
                        continue
                    }

                    var outs = parseCalcAuditOutputsFromText(raw)
                    if (outs == null) {
                        val repaired = try {
                            assistantClient.call(api, buildCalcAuditRepairPrompt(raw), maxTokens = 600)
                        } catch (_: Exception) {
                            null
                        }
                        outs = repaired?.let { parseCalcAuditOutputsFromText(it) }
                    }

                    if (outs == null && batch.size == 1) {
                        outs = retrySingle(batch.first())
                    }

                    if (outs == null) {
                        if (batch.size > 1) {
                            val mid = batch.size / 2
                            val left = batch.subList(0, mid)
                            val right = batch.subList(mid, batch.size)
                            pending.addFirst(right)
                            pending.addFirst(left)
                        } else {
                            parseFail += 1
                            if (firstParseFail == null) firstParseFail = pointLabel
                        }
                        continue
                    }

                    val byIdx = outs.associateBy { it.pointIdx }
                    for (input in batch) {
                        val out = byIdx[input.point.idx] ?: CalcAuditOutput(pointIdx = input.point.idx)
                        outputs += out
                    }
                    checkedPoints += batch.size
                    delay(420)
                }

                if (rateLimited) warnings += "$label 触发限流(429)，已停止后续核对"
                if (authFailed) warnings += "$label 鉴权失败，已停止后续核对"
                if (callFail > 0) warnings += "$label 调用失败 $callFail 次${firstCallFail?.let { "（如：$it）" }.orEmpty()}"
                if (parseFail > 0) warnings += "$label 解析失败 $parseFail 次${firstParseFail?.let { "（如：$it）" }.orEmpty()}"
                if (checkedPoints in 1 until totalPoints) {
                    warnings += "$label 仅核对 $checkedPoints/$totalPoints 点位，其余按内置结果处理"
                }

                val calc = if (outputs.isNotEmpty()) applyCalcAuditOutputs(dataset, internalCalc, outputs) else null
                val notes = outputs.flatMap { it.notes }.mapNotNull { it.trim().ifBlank { null } }
                val warns = warnings + notes
                return CalcAuditRunResult(calc = calc, warnings = warns, checkedPoints = checkedPoints, totalPoints = totalPoints)
            }

            val primaryLabel = calcPrimary?.let { apiLabel(it, "主服务") } ?: "主服务"
            val secondaryLabel = calcSecondary?.let { apiLabel(it, "第二服务") } ?: "第二服务"
            val (r1, r2) = supervisorScope {
                val a1 = if (snapshot.useApi1 && calcPrimary != null) async { runCatching { callOne(calcPrimary, primaryLabel) }.getOrNull() } else null
                val a2 = if (snapshot.useApi2 && calcSecondary != null) async { runCatching { callOne(calcSecondary, secondaryLabel) }.getOrNull() } else null
                a1?.await() to a2?.await()
            }

            val apiCalc1 = r1?.calc
            val apiCalc2 = r2?.calc
            val diffReport1 = apiCalc1?.let { diffCalc(dataset, internalCalc, it) }
            val diffReport2 = apiCalc2?.let { diffCalc(dataset, internalCalc, it) }

            val hasMismatch = listOf(diffReport1, diffReport2).any { (it?.mismatchCount ?: 0) > 0 }
            val prevSource = _previewState.value.calcCheck.calcSource
            val nextSource = when {
                !hasMismatch -> CalcSource.Internal
                prevSource == CalcSource.Api1 && apiCalc1 != null -> CalcSource.Api1
                prevSource == CalcSource.Api2 && apiCalc2 != null -> CalcSource.Api2
                else -> CalcSource.Internal
            }

            fun summary(label: String, res: CalcAuditRunResult?): String? {
                if (res == null) return null
                return if (res.calc == null) {
                    "$label 未获取到核对结果"
                } else {
                    "$label 核对 ${res.checkedPoints}/${res.totalPoints}"
                }
            }

            val summaries = buildList {
                summary(primaryLabel, r1)?.let { add(it) }
                summary(secondaryLabel, r2)?.let { add(it) }
            }
            val calcCheckMessage = summaries.joinToString(" · ").ifBlank { "未获取到可用结果" }

            _previewState.update { state ->
                state.copy(
                    calcCheck = state.calcCheck.copy(
                        busy = false,
                        message = calcCheckMessage,
                        error = null,
                        apiCalc1 = apiCalc1,
                        apiCalc2 = apiCalc2,
                        apiWarn1 = r1?.warnings.orEmpty(),
                        apiWarn2 = r2?.warnings.orEmpty(),
                        source1Label = primaryLabel,
                        source2Label = secondaryLabel,
                        diffReport1 = diffReport1,
                        diffReport2 = diffReport2,
                        calcSource = nextSource,
                        lastUpdatedAt = nowIso(),
                    ),
                )
            }
        }
    }

    fun launchAssistantTask(block: suspend CoroutineScope.() -> Unit): Job {
        return viewModelScope.launch { block() }
    }

    fun launchImageImportTask(block: suspend CoroutineScope.() -> Unit): Job {
        imageImportJob?.cancel()
        return viewModelScope.launch { block() }.also { imageImportJob = it }
    }

    fun cancelImageImport() {
        imageImportJob?.cancel()
        imageImportJob = null
        _imageImportState.update { state ->
            state.copy(
                busy = false,
                message = "已取消图片识别；已完成的预览结果仍可查看。",
                tasks = state.tasks.map { task ->
                    when (task.phase) {
                        ImageTaskPhase.Ready,
                        ImageTaskPhase.Failed,
                        ImageTaskPhase.Canceled -> task
                        else -> task.copy(phase = ImageTaskPhase.Canceled, detail = "已取消")
                    }
                },
            )
        }
    }

    fun startAssistantAiTask(
        prompt: String,
        api1: ApiConfig,
        api2: ApiConfig,
        useDualApi: Boolean,
        taskLabel: String,
        currentSettingsProvider: () -> Settings,
        onRecordInvocation: (Settings, ApiInvocationRecord) -> Unit,
    ) {
        assistantAiJob?.cancel()
        assistantAiJob = viewModelScope.launch {
            _assistantState.update { state ->
                state.copy(
                    ai = state.ai.copy(
                        busy = true,
                        error = null,
                        answer1 = "",
                        answer2 = "",
                        answer1Label = apiLabel(api1, "API1"),
                        answer2Label = if (useDualApi) apiLabel(api2, "API2") else "",
                        taskLabel = taskLabel,
                    ),
                )
            }

            try {
                suspend fun callTracked(api: ApiConfig): Result<String> {
                    val start = System.currentTimeMillis()
                    return try {
                        val text = callAiWithContinuation(assistantClient, api, prompt)
                        onRecordInvocation(
                            currentSettingsProvider(),
                            ApiInvocationRecord(
                                task = ApiTaskType.Chat,
                                connectionName = apiLabel(api, "主服务"),
                                model = api.model,
                                ok = true,
                                message = "OK",
                                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(0L),
                            ),
                        )
                        Result.success(text)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (error: Throwable) {
                        onRecordInvocation(
                            currentSettingsProvider(),
                            ApiInvocationRecord(
                                task = ApiTaskType.Chat,
                                connectionName = apiLabel(api, "主服务"),
                                model = api.model,
                                ok = false,
                                message = error.message ?: error.javaClass.simpleName,
                                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(0L),
                            ),
                        )
                        Result.failure(error)
                    }
                }
                val (r1, r2) = supervisorScope {
                    val a1 = async { callTracked(api1) }
                    val a2 = if (useDualApi) async { callTracked(api2) } else null
                    a1.await() to a2?.await()
                }
                val res1 = r1.getOrNull().orEmpty()
                val res2 = r2?.getOrNull().orEmpty()
                val errors = buildList {
                    r1.exceptionOrNull()?.let { add("${apiLabel(api1, "主服务")}：${it.message ?: it.javaClass.simpleName}") }
                    r2?.exceptionOrNull()?.let { add("${apiLabel(api2, "第二服务")}：${it.message ?: it.javaClass.simpleName}") }
                }
                _assistantState.update { state ->
                    state.copy(
                        ai = state.ai.copy(
                            busy = false,
                            answer1 = res1,
                            answer2 = res2,
                            answer1Label = apiLabel(api1, "主服务"),
                            answer2Label = if (useDualApi) apiLabel(api2, "第二服务") else "",
                            error = errors.joinToString("；").ifBlank { null },
                            lastUpdatedAt = nowIso(),
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                _assistantState.update { state -> state.copy(ai = state.ai.copy(busy = false)) }
                throw ce
            } catch (e: Throwable) {
                _assistantState.update { state ->
                    state.copy(ai = state.ai.copy(busy = false, error = e.message ?: e.toString()))
                }
            }
        }
    }

    fun startAssistantTrace(dataset: Dataset, pointId: String, builder: suspend (Dataset, String) -> String) {
        if (pointId.isBlank()) return
        assistantTraceJob?.cancel()
        assistantTraceJob = viewModelScope.launch {
            _assistantState.update { state ->
                state.copy(trace = state.trace.copy(busyPointId = pointId, error = null))
            }
            try {
                val result = builder(dataset, pointId)
                _assistantState.update { state ->
                    state.copy(
                        trace = state.trace.copy(
                            busyPointId = null,
                            byPointId = state.trace.byPointId + (pointId to result),
                        ),
                    )
                }
            } catch (e: Exception) {
                _assistantState.update { state ->
                    state.copy(trace = state.trace.copy(busyPointId = null, error = e.message ?: e.toString()))
                }
            }
        }
    }

    fun readBackupSummary(
        contentResolver: ContentResolver,
        uri: Uri,
        password: String? = null,
        onDone: (Result<BackupSummary>) -> Unit,
    ) {
        viewModelScope.launch {
            val result = runCatching { backupRepo.readBackupSummary(contentResolver, uri, password = password) }
            onDone(result)
        }
    }

    fun exportBackup(
        contentResolver: ContentResolver,
        uri: Uri,
        options: BackupExportOptions = BackupExportOptions(),
        flushPendingSave: suspend () -> Unit = {},
        onDone: (Result<Unit>) -> Unit,
    ) {
        viewModelScope.launch {
            _taskFeedback.value = TaskFeedbackState(running = true, title = "导出备份", detail = "正在写入备份文件…")
            flushPendingSave()
            val result = runCatching { backupRepo.exportBackup(contentResolver, uri, options = options) }
            _taskFeedback.value = result.fold(
                onSuccess = {
                    TaskFeedbackState(running = false, title = "导出备份完成", detail = "备份文件已写入。", level = IssueLevel.Info)
                },
                onFailure = {
                    TaskFeedbackState(running = false, title = "导出备份失败", detail = it.message ?: "未知错误", level = IssueLevel.Error)
                },
            )
            onDone(result)
        }
    }

    fun importBackup(
        contentResolver: ContentResolver,
        uri: Uri,
        options: BackupImportOptions = BackupImportOptions(),
        flushPendingSave: suspend () -> Unit = {},
        beforeImportSnapshot: suspend () -> Unit = {},
        onDone: (Result<Int>) -> Unit,
    ) {
        viewModelScope.launch {
            _taskFeedback.value = TaskFeedbackState(running = true, title = "导入备份", detail = "正在导入并校验…")
            flushPendingSave()
            if (options.importDatasets) {
                runCatching { beforeImportSnapshot() }
            }
            val result = runCatching { backupRepo.importBackup(contentResolver, uri, options = options) }
            _taskFeedback.value = result.fold(
                onSuccess = {
                    TaskFeedbackState(running = false, title = "导入备份完成", detail = "已导入 ${it} 条数据。", level = IssueLevel.Info)
                },
                onFailure = {
                    TaskFeedbackState(running = false, title = "导入备份失败", detail = it.message ?: "未知错误", level = IssueLevel.Error)
                },
            )
            onDone(result)
        }
    }

    private data class CalcAuditRunResult(
        val calc: DatasetCalc?,
        val warnings: List<String>,
        val checkedPoints: Int,
        val totalPoints: Int,
    )

    private fun hasApi(api: ApiConfig): Boolean = api.baseUrl.isNotBlank() && api.model.isNotBlank()

    private fun apiLabel(api: ApiConfig, fallback: String): String = api.name.trim().ifBlank { fallback }

    private fun isRateLimitError(message: String): Boolean {
        val msg = message.lowercase()
        return msg.contains("429") || msg.contains("too many requests") || msg.contains("rate limit")
    }

    private fun isAuthError(message: String): Boolean {
        val msg = message.lowercase()
        return msg.contains("401") || msg.contains("403") || msg.contains("unauthorized") || msg.contains("forbidden")
    }

    private fun calcAuditBatchSize(speciesCount: Int, pointCount: Int): Int {
        if (pointCount <= 1) return 1
        return when {
            speciesCount >= 140 -> 1
            speciesCount >= 100 -> 2
            speciesCount >= 60 -> 3
            speciesCount >= 30 -> 4
            else -> 6
        }
    }
}
