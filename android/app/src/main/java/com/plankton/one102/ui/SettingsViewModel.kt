package com.plankton.one102.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.plankton.one102.PlanktonApplication
import com.plankton.one102.data.api.ApiRouting
import com.plankton.one102.data.api.ChatCompletionClient
import com.plankton.one102.domain.ApiConfig
import com.plankton.one102.domain.ApiConnection
import com.plankton.one102.domain.ApiInvocationRecord
import com.plankton.one102.domain.ApiTaskType
import com.plankton.one102.domain.DEFAULT_SETTINGS
import com.plankton.one102.domain.DEFAULT_WET_WEIGHT_LIBRARY_ID
import com.plankton.one102.domain.IssueLevel
import com.plankton.one102.domain.Settings
import com.plankton.one102.domain.migratedApiCenter
import com.plankton.one102.domain.nowIso
import com.plankton.one102.domain.toConfig
import com.plankton.one102.voiceassistant.VoiceAssistantResult
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ApiHealthState(
    val ok: Boolean,
    val message: String,
    val baseUrl: String,
    val model: String,
    val latencyMs: Long? = null,
)

data class ApiHealthEntry(
    val at: String,
    val apiName: String,
    val ok: Boolean,
    val message: String,
    val latencyMs: Long?,
)

/**
 * 专注管理应用偏好设置、API 中心配置与测速监控、湿重库激活同步及语音助手会话载荷。
 */
class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val application = app as PlanktonApplication
    private val prefs = application.preferences
    private val wetWeightRepo = application.wetWeightRepository
    private val voiceAssistantHub = application.voiceAssistantHub
    private val apiClient = ChatCompletionClient()

    val settings: StateFlow<Settings> = prefs.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DEFAULT_SETTINGS,
    )

    private val _api1Health = MutableStateFlow<ApiHealthState?>(null)
    val api1Health: StateFlow<ApiHealthState?> = _api1Health.asStateFlow()

    private val _api2Health = MutableStateFlow<ApiHealthState?>(null)
    val api2Health: StateFlow<ApiHealthState?> = _api2Health.asStateFlow()

    private val _apiHealthRecent = MutableStateFlow<List<ApiHealthEntry>>(emptyList())
    val apiHealthRecent: StateFlow<List<ApiHealthEntry>> = _apiHealthRecent.asStateFlow()

    private val _voiceAssistantPayload = MutableStateFlow<VoiceAssistantResult?>(null)
    val voiceAssistantPayload: StateFlow<VoiceAssistantResult?> = _voiceAssistantPayload.asStateFlow()

    init {
        viewModelScope.launch {
            settings.collect { s ->
                val migrated = s.migratedApiCenter()
                if (migrated != s) {
                    prefs.updateSettings { current -> current.migratedApiCenter() }
                }
                runCatching { wetWeightRepo.ensureDefaultLibrary() }
                val desired = s.activeWetWeightLibraryId.trim().ifBlank { DEFAULT_WET_WEIGHT_LIBRARY_ID }
                val libraries = runCatching { wetWeightRepo.getLibraries() }.getOrElse { emptyList() }
                val resolved = libraries.firstOrNull { it.id == desired }?.id ?: DEFAULT_WET_WEIGHT_LIBRARY_ID
                wetWeightRepo.setActiveLibraryId(resolved)
                if (resolved != s.activeWetWeightLibraryId) {
                    prefs.updateSettings { current ->
                        if (current.activeWetWeightLibraryId == resolved) current else current.copy(activeWetWeightLibraryId = resolved)
                    }
                }
            }
        }
        viewModelScope.launch {
            voiceAssistantHub.incoming.collect { payload ->
                _voiceAssistantPayload.value = payload
            }
        }
    }

    fun saveSettings(next: Settings) {
        viewModelScope.launch { prefs.saveSettings(next) }
    }

    fun ensureApiCenterMigration(current: Settings) {
        if (current.migratedApiCenter() != current) {
            viewModelScope.launch { prefs.updateSettings { it.migratedApiCenter() } }
        }
    }

    fun setApiHealth(index: Int, state: ApiHealthState?) {
        when (index) {
            1 -> _api1Health.value = state
            2 -> _api2Health.value = state
        }
    }

    suspend fun checkApis(
        settings: Settings,
        onTaskFeedback: (TaskFeedbackState) -> Unit = {},
    ): Pair<ApiHealthState, ApiHealthState> = kotlinx.coroutines.supervisorScope {
        val chatPlan = ApiRouting.resolve(settings, ApiTaskType.Chat)
        val primaryApi = chatPlan.primary?.toConfig() ?: settings.api1
        val distinctSecondary = (chatPlan.secondary ?: chatPlan.fallback)
            ?.takeIf { it.id != chatPlan.primary?.id }
            ?.toConfig()
            ?.takeIf(::hasApi)
        onTaskFeedback(TaskFeedbackState(running = true, title = "检测 API", detail = "正在检测当前路由服务…"))
        try {
            val a1 = async { checkOne(primaryApi) }
            val a2 = distinctSecondary?.let { sec -> async { checkOne(sec) } }
            val h1 = a1.await()
            val h2 = a2?.await() ?: ApiHealthState(
                ok = false,
                message = "未启用第二服务（当前为单服务模式）",
                baseUrl = "",
                model = "",
            )
            setApiHealth(1, h1)
            setApiHealth(2, if (distinctSecondary != null) h2 else null)
            appendApiHealthEntry(primaryApi, h1)
            if (distinctSecondary != null) {
                appendApiHealthEntry(distinctSecondary, h2)
            }
            val primaryName = apiLabel(primaryApi, "主服务")
            if (distinctSecondary == null) {
                onTaskFeedback(
                    TaskFeedbackState(
                        running = false,
                        title = if (h1.ok) "检测 API 正常" else "检测 API 异常",
                        detail = "$primaryName：${h1.message}",
                        level = if (h1.ok) IssueLevel.Info else IssueLevel.Error,
                    ),
                )
            } else {
                val okCount = listOf(h1, h2).count { it.ok }
                val secondaryName = apiLabel(distinctSecondary, "备用服务")
                onTaskFeedback(
                    TaskFeedbackState(
                        running = false,
                        title = "检测 API 完成",
                        detail = "可用 $okCount/2 · $primaryName:${h1.message} · $secondaryName:${h2.message}",
                        level = if (okCount == 0) IssueLevel.Error else IssueLevel.Info,
                    ),
                )
            }
            h1 to h2
        } catch (error: kotlinx.coroutines.CancellationException) {
            onTaskFeedback(
                TaskFeedbackState(
                    running = false,
                    title = "检测 API 已取消",
                    detail = "请求已停止，可再次检测。",
                    level = IssueLevel.Info,
                ),
            )
            throw error
        } catch (error: Throwable) {
            val message = error.message ?: error.javaClass.simpleName
            val failed1 = ApiHealthState(
                ok = false,
                message = "检测异常：$message",
                baseUrl = primaryApi.baseUrl,
                model = primaryApi.model,
            )
            val failed2 = ApiHealthState(
                ok = false,
                message = "检测异常：$message",
                baseUrl = distinctSecondary?.baseUrl.orEmpty(),
                model = distinctSecondary?.model.orEmpty(),
            )
            setApiHealth(1, failed1)
            setApiHealth(2, if (distinctSecondary != null) failed2 else null)
            onTaskFeedback(
                TaskFeedbackState(
                    running = false,
                    title = "检测 API 失败",
                    detail = "检测已结束：$message",
                    level = IssueLevel.Error,
                ),
            )
            failed1 to failed2
        }
    }

    fun checkApiConnection(connection: ApiConnection, onDone: (ApiConnection) -> Unit) {
        viewModelScope.launch {
            val health = checkOne(connection.toConfig())
            onDone(
                connection.copy(
                    lastHealthOk = health.ok,
                    lastHealthMessage = health.message,
                    lastLatencyMs = health.latencyMs,
                    lastCheckedAt = nowIso(),
                ),
            )
        }
    }

    fun checkSavedApiConnection(connectionId: String) {
        val original = settings.value.migratedApiCenter().apiConnections.firstOrNull { it.id == connectionId } ?: return
        checkApiConnection(original) { checked ->
            val current = settings.value.migratedApiCenter()
            val updated = current.apiConnections.map { if (it.id == checked.id) checked else it }
            saveSettings(current.copy(apiConnections = updated))
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun recordApiInvocation(current: Settings, record: ApiInvocationRecord) {
        val base = settings.value.migratedApiCenter()
        val next = base.copy(apiInvocationRecords = (base.apiInvocationRecords + record).takeLast(60))
        saveSettings(next)
    }

    fun registerVoiceAssistantRequest(requestId: String) {
        voiceAssistantHub.registerRequest(requestId)
    }

    fun cancelVoiceAssistantRequest(requestId: String) {
        voiceAssistantHub.cancelRequest(requestId)
    }

    fun pushVoiceAssistantPayload(payload: VoiceAssistantResult) {
        _voiceAssistantPayload.value = payload
    }

    fun clearVoiceAssistantPayload() {
        _voiceAssistantPayload.value = null
    }

    private fun hasApi(api: ApiConfig): Boolean = api.baseUrl.isNotBlank() && api.model.isNotBlank()

    private fun apiLabel(api: ApiConfig, fallback: String): String = api.name.trim().ifBlank { fallback }

    private fun pingPrompt(): String = "请只回复一行：OK"

    private suspend fun checkOne(api: ApiConfig): ApiHealthState {
        if (!hasApi(api)) {
            return ApiHealthState(ok = false, message = "未配置 Base URL / Model", baseUrl = api.baseUrl, model = api.model)
        }
        val start = System.currentTimeMillis()
        return try {
            val res = apiClient.check(api, pingPrompt(), maxTokens = 16)
            ApiHealthState(
                ok = res.ok,
                message = res.message,
                baseUrl = api.baseUrl,
                model = api.model,
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(0L),
            )
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            ApiHealthState(
                ok = false,
                message = "请求失败：${error.message ?: error.javaClass.simpleName}",
                baseUrl = api.baseUrl,
                model = api.model,
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(0L),
            )
        }
    }

    private fun appendApiHealthEntry(api: ApiConfig, result: ApiHealthState) {
        val name = api.name.trim().ifBlank { api.model.trim().ifBlank { "API" } }
        val entry = ApiHealthEntry(
            at = nowIso(),
            apiName = name,
            ok = result.ok,
            message = result.message,
            latencyMs = result.latencyMs,
        )
        _apiHealthRecent.update { old -> (old + entry).takeLast(20) }
    }
}
