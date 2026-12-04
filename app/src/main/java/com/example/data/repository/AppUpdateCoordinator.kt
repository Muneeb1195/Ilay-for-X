package com.example.data.repository

import com.example.BuildConfig
import com.example.data.local.PreferencesRepository
import com.example.data.remote.GitHubReleaseClient
import com.example.data.remote.GitHubReleaseFetchResult
import com.example.domain.model.AppReleaseInfo
import com.example.domain.model.AppUpdateStatus
import com.example.domain.model.ReleaseUrlValidator
import com.example.domain.model.SemanticVersion
import com.squareup.moshi.Moshi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface UpdateStateStore {
    suspend fun getUpdateState(): PreferencesRepository.StoredUpdateState
    suspend fun saveLastUpdateCheckEpochMs(epochMs: Long)
    suspend fun saveSkippedUpdateVersionTag(tagName: String)
    suspend fun saveCachedUpdateReleaseJson(json: String?)
}

class PreferencesUpdateStateStore(
    private val preferencesRepository: PreferencesRepository,
) : UpdateStateStore {
    override suspend fun getUpdateState(): PreferencesRepository.StoredUpdateState =
        preferencesRepository.getUpdateState()

    override suspend fun saveLastUpdateCheckEpochMs(epochMs: Long) =
        preferencesRepository.saveLastUpdateCheckEpochMs(epochMs)

    override suspend fun saveSkippedUpdateVersionTag(tagName: String) =
        preferencesRepository.saveSkippedUpdateVersionTag(tagName)

    override suspend fun saveCachedUpdateReleaseJson(json: String?) =
        preferencesRepository.saveCachedUpdateReleaseJson(json)
}

/**
 * Coordinates once-daily launch update checks and manual checks against `Muneeb1195/Ilay-for-X`.
 */
class AppUpdateCoordinator(
    private val store: UpdateStateStore,
    private val releaseClient: GitHubReleaseClient,
    private val moshi: Moshi,
    val installedVersionName: String = BuildConfig.VERSION_NAME,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    constructor(
        preferencesRepository: PreferencesRepository,
        releaseClient: GitHubReleaseClient,
        moshi: Moshi,
        installedVersionName: String = BuildConfig.VERSION_NAME,
        clockMs: () -> Long = System::currentTimeMillis,
    ) : this(
        store = PreferencesUpdateStateStore(preferencesRepository),
        releaseClient = releaseClient,
        moshi = moshi,
        installedVersionName = installedVersionName,
        clockMs = clockMs,
    )

    private val releaseAdapter = moshi.adapter(AppReleaseInfo::class.java)
    private val checkMutex = Mutex()
    private var launchCheckAttemptedInSession = false

    private val _status = MutableStateFlow<AppUpdateStatus>(AppUpdateStatus.Idle)
    val status: StateFlow<AppUpdateStatus> = _status.asStateFlow()

    private val _availableRelease = MutableStateFlow<AppReleaseInfo?>(null)
    val availableRelease: StateFlow<AppReleaseInfo?> = _availableRelease.asStateFlow()

    private val _lastCheckedEpochMs = MutableStateFlow(0L)
    val lastCheckedEpochMs: StateFlow<Long> = _lastCheckedEpochMs.asStateFlow()

    private val _showLaunchPrompt = MutableStateFlow(false)
    val showLaunchPrompt: StateFlow<Boolean> = _showLaunchPrompt.asStateFlow()

    val repoSlug: String
        get() = GitHubReleaseClient.DEFAULT_REPO_SLUG

    /**
     * Hydrates any previously cached update status and performs a quiet network check at most
     * once every 24 hours on launch.
     */
    suspend fun checkOnLaunchIfDue() {
        checkMutex.withLock {
            if (launchCheckAttemptedInSession) return
            launchCheckAttemptedInSession = true

            val stored = store.getUpdateState()
            _lastCheckedEpochMs.value = stored.lastCheckEpochMs
            hydrateCachedRelease(stored.cachedReleaseJson)

            val now = clockMs()
            val elapsed = now - stored.lastCheckEpochMs
            val isDue = stored.lastCheckEpochMs <= 0L || elapsed >= UPDATE_CHECK_INTERVAL_MS || elapsed < 0L
            if (!isDue) return

            when (val outcome = releaseClient.fetchLatestStableRelease(forceNetwork = true)) {
                is GitHubReleaseFetchResult.Success -> {
                    val checkedAt = clockMs()
                    store.saveLastUpdateCheckEpochMs(checkedAt)
                    _lastCheckedEpochMs.value = checkedAt

                    val release = outcome.release
                    if (SemanticVersion.isRemoteNewer(installedVersionName, release.tagName)) {
                        persistAvailableRelease(release)
                        if (!release.tagName.equals(stored.skippedVersionTag.trim(), ignoreCase = true)) {
                            _showLaunchPrompt.value = true
                        }
                    } else {
                        clearAvailableRelease()
                    }
                }
                is GitHubReleaseFetchResult.NoStableRelease -> {
                    val checkedAt = clockMs()
                    store.saveLastUpdateCheckEpochMs(checkedAt)
                    _lastCheckedEpochMs.value = checkedAt
                    clearAvailableRelease()
                }
                is GitHubReleaseFetchResult.RateLimited -> {
                    val checkedAt = clockMs()
                    store.saveLastUpdateCheckEpochMs(checkedAt)
                    _lastCheckedEpochMs.value = checkedAt
                }
                is GitHubReleaseFetchResult.Failure -> {
                    // Fail silently on launch; preserve cached state and try again next launch.
                }
            }
        }
    }

    /**
     * Hydrates stored timestamp and cached update availability without performing a network request.
     */
    suspend fun refreshStoredState() {
        checkMutex.withLock {
            val stored = store.getUpdateState()
            _lastCheckedEpochMs.value = stored.lastCheckEpochMs
            hydrateCachedRelease(stored.cachedReleaseJson)
        }
    }

    /**
     * Bypasses the 24-hour cooldown and checks GitHub immediately on user request.
     */
    suspend fun checkNowManual(): AppUpdateStatus = checkMutex.withLock {
        val stored = store.getUpdateState()
        _lastCheckedEpochMs.value = stored.lastCheckEpochMs
        _status.value = AppUpdateStatus.Checking

        val nextStatus = when (val outcome = releaseClient.fetchLatestStableRelease(forceNetwork = true)) {
            is GitHubReleaseFetchResult.Success -> {
                val checkedAt = clockMs()
                store.saveLastUpdateCheckEpochMs(checkedAt)
                _lastCheckedEpochMs.value = checkedAt

                val release = outcome.release
                if (SemanticVersion.isRemoteNewer(installedVersionName, release.tagName)) {
                    persistAvailableRelease(release)
                    AppUpdateStatus.UpdateAvailable(release)
                } else {
                    clearAvailableRelease()
                    AppUpdateStatus.UpToDate(installedVersionName)
                }
            }
            is GitHubReleaseFetchResult.NoStableRelease -> {
                val checkedAt = clockMs()
                store.saveLastUpdateCheckEpochMs(checkedAt)
                _lastCheckedEpochMs.value = checkedAt
                clearAvailableRelease()
                AppUpdateStatus.UpToDate(installedVersionName)
            }
            is GitHubReleaseFetchResult.RateLimited -> {
                val checkedAt = clockMs()
                store.saveLastUpdateCheckEpochMs(checkedAt)
                _lastCheckedEpochMs.value = checkedAt
                AppUpdateStatus.Error("GitHub rate limit reached. Try again later.")
            }
            is GitHubReleaseFetchResult.Failure -> {
                AppUpdateStatus.Error(outcome.message)
            }
        }
        _status.value = nextStatus
        nextStatus
    }

    fun dismissLaunchPromptForSession() {
        _showLaunchPrompt.value = false
    }

    suspend fun skipVersionFromPrompt(tagName: String) {
        _showLaunchPrompt.value = false
        store.saveSkippedUpdateVersionTag(tagName)
    }

    private suspend fun hydrateCachedRelease(cachedJson: String?) {
        if (cachedJson.isNullOrBlank()) {
            _availableRelease.value = null
            return
        }
        val parsed = runCatching { releaseAdapter.fromJson(cachedJson) }.getOrNull()
        val safeHtml = ReleaseUrlValidator.sanitizeGitHubReleaseUrl(parsed?.htmlUrl)
        val safeApk = parsed?.apkDownloadUrl?.let { ReleaseUrlValidator.sanitizeGitHubReleaseUrl(it) }
        val validated = if (parsed != null && safeHtml != null) {
            parsed.copy(htmlUrl = safeHtml, apkDownloadUrl = safeApk)
        } else {
            null
        }

        if (validated != null && SemanticVersion.isRemoteNewer(installedVersionName, validated.tagName)) {
            _availableRelease.value = validated
            if (_status.value is AppUpdateStatus.Idle) {
                _status.value = AppUpdateStatus.UpdateAvailable(validated)
            }
        } else {
            store.saveCachedUpdateReleaseJson(null)
            _availableRelease.value = null
        }
    }

    private suspend fun persistAvailableRelease(release: AppReleaseInfo) {
        _availableRelease.value = release
        _status.value = AppUpdateStatus.UpdateAvailable(release)
        store.saveCachedUpdateReleaseJson(releaseAdapter.toJson(release))
    }

    private suspend fun clearAvailableRelease() {
        _availableRelease.value = null
        _status.value = AppUpdateStatus.UpToDate(installedVersionName)
        store.saveCachedUpdateReleaseJson(null)
    }

    companion object {
        const val UPDATE_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    }
}
