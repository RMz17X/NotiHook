package com.hijilabs.notihook.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hijilabs.notihook.data.AppConfigEntity
import com.hijilabs.notihook.data.GlobalSettingsEntity
import com.hijilabs.notihook.data.HttpMethod
import com.hijilabs.notihook.data.InstalledAppItem
import com.hijilabs.notihook.data.NotificationRecordEntity
import com.hijilabs.notihook.data.AppUpdateCheckResult
import com.hijilabs.notihook.data.NotificationRepository
import com.hijilabs.notihook.data.PayloadType
import com.hijilabs.notihook.data.AppUpdateInfo
import com.hijilabs.notihook.forward.AdditionalValuesCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppUiItem(
    val packageName: String,
    val appName: String,
    val enabled: Boolean,
    val forwardEnabled: Boolean,
)

data class PerAppConfigForm(
    val packageName: String,
    val appName: String,
    val notificationCatchEnabled: Boolean,
    val forwardEnabled: Boolean,
    val apiUrl: String,
    val httpMethod: String,
    val payloadType: String,
    val additionalValuesEditor: String,
    val expectedResponse: String = AppConfigEntity.DEFAULT_EXPECTED_RESPONSE,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = NotificationRepository(application.applicationContext)

    private val installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    private val backgroundVerification = MutableStateFlow(BackgroundVerificationState(false, false))
    private val selectedTab = MutableStateFlow(0)
    private val editingConfig = MutableStateFlow<PerAppConfigForm?>(null)
    private val appsRefreshing = MutableStateFlow(false)
    private val appsRefreshController = RefreshController(appsRefreshing)
    private val appUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    private val updateCheckInProgress = MutableStateFlow(false)
    private val updateCheckToastMessage = MutableStateFlow<String?>(null)
    // Bumped every time a per-app configuration is written. It lets the
    // configuration screen show the "saved" feedback without leaving the
    // screen; null means "nothing to announce".
    private val configSaveToken = MutableStateFlow<Int?>(null)

    val globalSettings: StateFlow<GlobalSettingsEntity> = repository.observeGlobalSettings()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GlobalSettingsEntity())

    val histories: StateFlow<List<NotificationRecordEntity>> = repository.observeEnabledHistories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val appItems: StateFlow<List<AppUiItem>> = combine(
        installedApps,
        repository.observeAppConfigs()
    ) { apps, configs ->
        val byPackage = configs.associateBy { it.packageName }
        apps.map { app ->
            val config = byPackage[app.packageName]
            AppUiItem(
                packageName = app.packageName,
                appName = app.appName,
                enabled = config?.enabled == true,
                forwardEnabled = config?.forwardEnabled == true
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedTabIndex: StateFlow<Int> = selectedTab
    val editingConfigState: StateFlow<PerAppConfigForm?> = editingConfig
    val backgroundVerificationState: StateFlow<BackgroundVerificationState> = backgroundVerification
    val appsRefreshingState: StateFlow<Boolean> = appsRefreshing
    val appUpdateState: StateFlow<AppUpdateInfo?> = appUpdate
    val updateCheckInProgressState: StateFlow<Boolean> = updateCheckInProgress
    val updateCheckToastMessageState: StateFlow<String?> = updateCheckToastMessage
    val configSaveTokenState: StateFlow<Int?> = configSaveToken

    init {
        loadInstalledApps()
        refreshBackgroundVerification()
        checkForAppUpdate()
    }

    fun selectTab(index: Int) {
        selectedTab.value = index
    }

    fun refreshBackgroundVerification() {
        backgroundVerification.value = BackgroundVerifier.verify(getApplication())
    }

    fun setAppEnabled(item: AppUiItem, enabled: Boolean) {
        viewModelScope.launch {
            repository.setAppEnabled(item.packageName, item.appName, enabled)
        }
    }

    fun openPerAppConfig(item: AppUiItem) {
        viewModelScope.launch {
            val existing = repository.getAppConfig(item.packageName)
            editingConfig.value = if (existing == null) {
                val globalDefault = repository.getGlobalSettingsSync().defaultExpectedResponse
                PerAppConfigForm(
                    packageName = item.packageName,
                    appName = item.appName,
                    notificationCatchEnabled = item.enabled,
                    forwardEnabled = false,
                    apiUrl = "",
                    httpMethod = HttpMethod.POST,
                    payloadType = PayloadType.FORM,
                    additionalValuesEditor = "",
                    expectedResponse = globalDefault
                )
            } else {
                PerAppConfigForm(
                    packageName = existing.packageName,
                    appName = existing.appName,
                    notificationCatchEnabled = existing.enabled,
                    forwardEnabled = existing.forwardEnabled,
                    apiUrl = existing.apiUrl,
                    httpMethod = existing.httpMethod,
                    payloadType = existing.payloadType,
                    additionalValuesEditor = mapToEditor(AdditionalValuesCodec.decodeOrEmpty(existing.additionalValuesJson)),
                    expectedResponse = existing.expectedResponse
                )
            }
        }
    }

    fun closePerAppConfig() {
        editingConfig.value = null
    }

    fun updateEditingConfig(transform: (PerAppConfigForm) -> PerAppConfigForm) {
        editingConfig.update { current ->
            if (current == null) null else transform(current)
        }
    }

    fun saveEditingConfig() {
        val current = editingConfig.value ?: return
        viewModelScope.launch {
            repository.savePerAppForwardConfig(
                packageName = current.packageName,
                appName = current.appName,
                forwardEnabled = current.forwardEnabled,
                apiUrl = current.apiUrl,
                httpMethod = current.httpMethod,
                payloadType = current.payloadType,
                additionalValues = editorToMap(current.additionalValuesEditor),
                expectedResponse = current.expectedResponse
            )
            // The configuration screen stays open after a save: the user
            // often adjusts one field and saves again. Clearing
            // editingConfig here is what used to close the screen. The
            // token only announces the write so the screen can show the
            // "saved" feedback.
            configSaveToken.value = (configSaveToken.value ?: 0) + 1
        }
    }

    fun consumeConfigSaveToken() {
        configSaveToken.value = null
    }

    fun saveGlobalSettings(userAgent: String) {
        viewModelScope.launch {
            repository.saveGlobalSettings(userAgent)
        }
    }

    fun saveDefaultExpectedResponse(value: String) {
        viewModelScope.launch {
            val current = repository.getGlobalSettingsSync()
            repository.saveGlobalSettings(userAgent = current.userAgent, defaultExpectedResponse = value)
        }
    }

    fun resendNotification(record: NotificationRecordEntity) {
        viewModelScope.launch {
            // Reset to pending first so the history shows it is being re-sent,
            // then enqueue a fresh forward attempt (replacing any old work).
            // The reset keeps the previous error message; the worker replaces
            // it once the new attempt produces its own result. Resetting
            // after the enqueue would risk overwriting the worker's result
            // with "pending" if the worker happened to finish first.
            repository.markForwardPending(record.id)
            repository.enqueueForward(record.id, force = true)
        }
    }

    fun refreshApps() {
        loadInstalledApps()
    }

    fun dismissAppUpdate() {
        appUpdate.value = null
    }

    fun checkForAppUpdateManually() {
        if (updateCheckInProgress.value) return

        viewModelScope.launch {
            updateCheckInProgress.value = true
            try {
                when (val result = repository.checkAppUpdate()) {
                    is AppUpdateCheckResult.Available -> {
                        appUpdate.value = result.update
                    }
                    AppUpdateCheckResult.NoUpdate -> {
                        updateCheckToastMessage.value = "APP_UPDATE_NONE"
                    }
                    is AppUpdateCheckResult.Failure -> {
                        updateCheckToastMessage.value = "APP_UPDATE_FAILED:${result.httpStatus}"
                    }
                }
            } finally {
                updateCheckInProgress.value = false
            }
        }
    }

    fun consumeUpdateCheckToast() {
        updateCheckToastMessage.value = null
    }

    private fun loadInstalledApps() {
        if (!appsRefreshController.begin()) return
        viewModelScope.launch {
            try {
                installedApps.value = withContext(Dispatchers.IO) {
                    repository.getInstalledApps()
                }
            } finally {
                appsRefreshController.end()
            }
        }
    }

    private fun checkForAppUpdate() {
        viewModelScope.launch {
            appUpdate.value = repository.getAvailableAppUpdate()
        }
    }

    private fun editorToMap(editor: String): Map<String, String> {
        return editor
            .lineSequence()
            .map { it.trim() }
            .filter { it.contains("=") }
            .map {
                val parts = it.split("=", limit = 2)
                parts[0].trim() to parts[1].trim()
            }
            .filter { it.first.isNotBlank() }
            .toMap()
    }

    private fun mapToEditor(values: Map<String, String>): String {
        return values.entries.joinToString("\n") { (key, value) -> "$key=$value" }
    }
}
