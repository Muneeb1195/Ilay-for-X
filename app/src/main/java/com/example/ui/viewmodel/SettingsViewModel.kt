package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AccountEntity
import com.example.data.local.AppPreferences
import com.example.data.local.AuthorAffinityEntity
import com.example.data.local.EndpointHashEntity
import com.example.data.local.MutedRuleEntity
import com.example.data.local.UserModerationEntity
import com.example.data.remote.NitterHtmlParser
import com.example.BuildConfig
import com.example.data.repository.AppUpdateCoordinator
import com.example.data.repository.XRepository
import com.example.domain.model.AppReleaseInfo
import com.example.domain.model.AppUpdateStatus
import com.example.domain.model.FeedDensity
import com.example.domain.model.ImageQualityMode
import com.example.domain.model.SwipeAction
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val repository: XRepository,
    private val appUpdateCoordinator: AppUpdateCoordinator? = null,
) : ViewModel() {
    val preferences: StateFlow<AppPreferences> = repository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences())

    val accounts: StateFlow<List<AccountEntity>> = repository.allAccountsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mutedRules: StateFlow<List<MutedRuleEntity>> = repository.mutedRulesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val userModerations: StateFlow<List<UserModerationEntity>> = repository.userModerationsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val affinities: StateFlow<List<AuthorAffinityEntity>> = repository.affinitiesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val endpointDiagnostics: StateFlow<List<EndpointHashEntity>> = repository.endpointDiagnosticsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeMirrorUrl: StateFlow<String> = repository.nitterMirrorCoordinator.activeMirrorBaseUrl
    val cooldownMirrorCount: StateFlow<Int> = repository.nitterMirrorCoordinator.cooldownMirrorCount
    val mirrorCookieCount: StateFlow<Int> = repository.nitterCookieStore.totalCookieCount

    val updateStatus: StateFlow<AppUpdateStatus> = appUpdateCoordinator?.status
        ?: MutableStateFlow<AppUpdateStatus>(AppUpdateStatus.Idle).asStateFlow()
    val availableUpdate: StateFlow<AppReleaseInfo?> = appUpdateCoordinator?.availableRelease
        ?: MutableStateFlow<AppReleaseInfo?>(null).asStateFlow()
    val lastUpdateCheckedEpochMs: StateFlow<Long> = appUpdateCoordinator?.lastCheckedEpochMs
        ?: MutableStateFlow(0L).asStateFlow()
    val installedVersionName: String = appUpdateCoordinator?.installedVersionName ?: BuildConfig.VERSION_NAME

    private val _isRefreshingRegistry = MutableStateFlow(false)
    val isRefreshingRegistry: StateFlow<Boolean> = _isRefreshingRegistry.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    init {
        viewModelScope.launch { repository.ensureEndpointRegistryReady() }
        viewModelScope.launch { appUpdateCoordinator?.refreshStoredState() }
    }

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { repository.preferencesRepository.setThemeMode(mode) }
    fun setAmoledDark(enabled: Boolean) = viewModelScope.launch { repository.preferencesRepository.setAmoledDark(enabled) }
    fun setUseDynamicColor(enabled: Boolean) = viewModelScope.launch { repository.preferencesRepository.setUseDynamicColor(enabled) }
    fun setAccentPreset(preset: AccentPreset) = viewModelScope.launch { repository.preferencesRepository.setAccentPreset(preset) }
    fun setFeedDensity(density: FeedDensity) = viewModelScope.launch { repository.preferencesRepository.setFeedDensity(density) }
    fun setImageQualityMode(mode: ImageQualityMode) = viewModelScope.launch { repository.preferencesRepository.setImageQualityMode(mode) }
    fun setSwipeRight(action: SwipeAction) = viewModelScope.launch { repository.preferencesRepository.setSwipeRightAction(action) }
    fun setSwipeLeft(action: SwipeAction) = viewModelScope.launch { repository.preferencesRepository.setSwipeLeftAction(action) }
    fun setRecencyWeight(value: Float) = viewModelScope.launch { repository.preferencesRepository.setRecencyWeight(value) }
    fun setAffinityWeight(value: Float) = viewModelScope.launch { repository.preferencesRepository.setAffinityWeight(value) }
    fun setBlurSensitiveMedia(enabled: Boolean) = viewModelScope.launch { repository.preferencesRepository.setBlurSensitiveMedia(enabled) }
    fun setExcludeRiskyAndNsfw(enabled: Boolean) = viewModelScope.launch { repository.preferencesRepository.setExcludeRiskyAndNsfw(enabled) }
    fun setShowLocalRankBadges(enabled: Boolean) = viewModelScope.launch { repository.preferencesRepository.setShowLocalRankBadges(enabled) }
    fun setCustomProxyBaseUrl(url: String) = viewModelScope.launch {
        val cleaned = url.trim()
        repository.preferencesRepository.setCustomProxyBaseUrl(cleaned)
        repository.nitterMirrorCoordinator.clearAllHealth(cleaned)
        repository.clearPublicFallbackCaches()
        val activeHost = NitterHtmlParser.displayHost(cleaned)
        val msg = if (cleaned.isBlank()) {
            "Fallback reset to default ($activeHost)"
        } else {
            "Fallback Nitter set to $activeHost"
        }
        _events.tryEmit(msg)
    }
    fun setAutoFallbackNitterMirrors(enabled: Boolean) = viewModelScope.launch {
        repository.preferencesRepository.setAutoFallbackNitterMirrors(enabled)
        repository.clearPublicFallbackCaches()
    }
    fun verifyActiveMirror() {
        val mirrorUrl = repository.nitterMirrorCoordinator.pickPreferredMirrorForSettings(
            preferences.value.customProxyBaseUrl
        )
        val host = NitterHtmlParser.displayHost(mirrorUrl)
        repository.nitterVerificationCoordinator.requestVerification(
            mirrorBaseUrl = mirrorUrl,
            targetUrl = mirrorUrl,
            reason = "Complete verification on $host to save clearance cookies",
            userInitiated = true,
        )
    }
    fun clearNitterCookies() = viewModelScope.launch {
        repository.clearNitterCookiesAndHealth()
        _events.tryEmit("Cleared mirror cookies & reset mirror health")
    }
    fun setPublicHandlesCsv(csv: String) = viewModelScope.launch {
        repository.preferencesRepository.setPublicPreviewHandlesCsv(csv)
        _events.tryEmit("Public preview handles updated")
    }

    fun addMutedRule(value: String, isHandle: Boolean) = viewModelScope.launch {
        repository.addMutedRule(value, isHandle)
        _events.tryEmit(if (isHandle) "Muted @${value.trim().removePrefix("@")}" else "Added muted keyword")
    }

    fun removeMutedRule(id: Long) = viewModelScope.launch { repository.removeMutedRule(id) }

    fun unmuteUser(entity: UserModerationEntity) = viewModelScope.launch {
        repository.unmuteUserModeration(entity)
        _events.tryEmit("Unmuted @${entity.handleLower}")
    }

    fun unblockUser(entity: UserModerationEntity) = viewModelScope.launch {
        repository.unblockUserModeration(entity)
        _events.tryEmit("Unblocked @${entity.handleLower}")
    }

    fun resetLocalForYou() = viewModelScope.launch {
        repository.resetLocalForYouModel()
        _events.tryEmit("On-device For You affinity model reset")
    }

    fun refreshEndpointRegistry() = viewModelScope.launch {
        _isRefreshingRegistry.value = true
        repository.refreshEndpointRegistry()
            .onSuccess { count -> _events.tryEmit("Synced $count X GraphQL query hashes") }
            .onFailure { err -> _events.tryEmit(err.message ?: "Manifest sync failed; using cached hashes") }
        _isRefreshingRegistry.value = false
    }

    fun switchAccount(userId: String) = viewModelScope.launch { repository.switchAccount(userId) }
    fun removeAccount(userId: String) = viewModelScope.launch { repository.removeAccount(userId) }

    fun checkForAppUpdates() = viewModelScope.launch {
        val coordinator = appUpdateCoordinator ?: return@launch
        when (val result = coordinator.checkNowManual()) {
            is AppUpdateStatus.UpdateAvailable -> {
                _events.tryEmit("Update ${result.release.tagName} is available")
            }
            is AppUpdateStatus.UpToDate -> {
                _events.tryEmit("You're on the latest version (v${result.checkedVersion})")
            }
            is AppUpdateStatus.Error -> {
                _events.tryEmit(result.message)
            }
            else -> Unit
        }
    }

    companion object {
        fun factory(
            repository: XRepository,
            appUpdateCoordinator: AppUpdateCoordinator? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SettingsViewModel(repository, appUpdateCoordinator) as T
        }
    }
}
