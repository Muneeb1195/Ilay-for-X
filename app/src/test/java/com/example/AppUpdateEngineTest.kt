package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PreferencesRepository
import com.example.data.remote.GitHubReleaseClient
import com.example.data.remote.GitHubReleaseFetchResult
import com.example.data.repository.AppUpdateCoordinator
import com.example.data.repository.UpdateStateStore
import com.example.domain.model.AppReleaseInfo
import com.example.domain.model.AppUpdateStatus
import com.example.domain.model.ReleaseUrlValidator
import com.example.domain.model.SemanticVersion
import com.example.ui.components.AppUpdateBrowserLauncher
import com.example.ui.components.AppUpdateLaunchDialog
import com.example.ui.components.AppUpdateSettingsCard
import com.example.ui.screens.SettingsHubSummaryFormatter
import com.example.ui.theme.IlayForXTheme
import com.squareup.moshi.Moshi
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppUpdateEngineTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val appContext: Context
        get() = ApplicationProvider.getApplicationContext()

    private val moshi: Moshi = Moshi.Builder().build()

    private class FakeUpdateStateStore(
        var lastCheckEpochMs: Long = 0L,
        var skippedVersionTag: String = "",
        var cachedReleaseJson: String? = null,
    ) : UpdateStateStore {
        override suspend fun getUpdateState(): PreferencesRepository.StoredUpdateState =
            PreferencesRepository.StoredUpdateState(
                lastCheckEpochMs = lastCheckEpochMs,
                skippedVersionTag = skippedVersionTag,
                cachedReleaseJson = cachedReleaseJson,
            )

        override suspend fun saveLastUpdateCheckEpochMs(epochMs: Long) {
            lastCheckEpochMs = epochMs
        }

        override suspend fun saveSkippedUpdateVersionTag(tagName: String) {
            skippedVersionTag = tagName.trim()
        }

        override suspend fun saveCachedUpdateReleaseJson(json: String?) {
            cachedReleaseJson = json
        }
    }

    @Test
    fun semanticVersion_comparesNumericVersionsAndPreReleasesCorrectly() {
        assertTrue(SemanticVersion.isRemoteNewer("1.0", "v1.0.1"))
        assertTrue(SemanticVersion.isRemoteNewer("1.0", "v1.10.0"))
        assertTrue(SemanticVersion.isRemoteNewer("1.2.0", "v1.10.0"))
        assertTrue(SemanticVersion.isRemoteNewer("1.9.9", "V2.0.0"))

        assertFalse(SemanticVersion.isRemoteNewer("1.0", "v1.0.0"))
        assertFalse(SemanticVersion.isRemoteNewer("1.2.0", "v1.2.0"))
        assertFalse(SemanticVersion.isRemoteNewer("1.2.0", "v0.9.9"))
        assertFalse(SemanticVersion.isRemoteNewer("1.2.0", "v1.2.0-rc.1"))

        assertTrue(SemanticVersion.isRemoteNewer("1.2.0-rc.1", "v1.2.0"))
        assertTrue(SemanticVersion.isRemoteNewer("1.2.0-beta.1", "v1.2.0-beta.2"))
    }

    @Test
    fun releaseUrlValidator_enforcesHttpsAndGitHubHostAllowlist() {
        assertNotNull(
            ReleaseUrlValidator.sanitizeGitHubReleaseUrl(
                "https://github.com/Muneeb1195/Ilay-for-X/releases/download/v1.2.0/ilay-universal.apk"
            )
        )
        assertNotNull(
            ReleaseUrlValidator.sanitizeGitHubReleaseUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-123/app.apk"
            )
        )
        assertNotNull(
            ReleaseUrlValidator.sanitizeGitHubReleaseUrl(
                "https://release-assets.githubusercontent.com/assets/ilay.apk"
            )
        )

        assertNull(ReleaseUrlValidator.sanitizeGitHubReleaseUrl(""))
        assertNull(ReleaseUrlValidator.sanitizeGitHubReleaseUrl("http://github.com/Muneeb1195/Ilay-for-X/releases"))
        assertNull(ReleaseUrlValidator.sanitizeGitHubReleaseUrl("javascript:alert(1)"))
        assertNull(ReleaseUrlValidator.sanitizeGitHubReleaseUrl("file:///sdcard/update.apk"))
        assertNull(ReleaseUrlValidator.sanitizeGitHubReleaseUrl("https://evil.example.com/ilay.apk"))
        assertNull(ReleaseUrlValidator.sanitizeGitHubReleaseUrl("https://user:pass@github.com/Muneeb1195/Ilay-for-X"))
    }

    @Test
    fun gitHubReleaseClient_filtersDraftsAndPrereleasesAndSelectsBestApk() {
        val client = GitHubReleaseClient(OkHttpClient(), moshi)

        val prereleaseJson = """
            {
              "tag_name": "v2.0.0-beta.1",
              "name": "Beta Build",
              "draft": false,
              "prerelease": true,
              "html_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/tag/v2.0.0-beta.1",
              "assets": []
            }
        """.trimIndent()
        assertNull(client.parseLatestStableReleaseJson(prereleaseJson))

        val draftJson = prereleaseJson.replace("\"prerelease\": true", "\"prerelease\": false").replace("\"draft\": false", "\"draft\": true")
        assertNull(client.parseLatestStableReleaseJson(draftJson))

        val arrayJson = """
            [
              {
                "tag_name": "v3.0.0",
                "name": "Draft Release",
                "draft": true,
                "prerelease": false,
                "html_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/tag/v3.0.0",
                "assets": []
              },
              {
                "tag_name": "v2.0.0-rc.1",
                "name": "RC 1",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/tag/v2.0.0-rc.1",
                "assets": []
              },
              {
                "tag_name": "v1.2.0",
                "name": "Ilay v1.2.0",
                "body": "Faster timeline & bug fixes",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-01T10:00:00Z",
                "html_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/tag/v1.2.0",
                "assets": [
                  {
                    "name": "ilay-armeabi-v7a.apk",
                    "size": 12000000,
                    "state": "uploaded",
                    "browser_download_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/download/v1.2.0/ilay-armeabi-v7a.apk"
                  },
                  {
                    "name": "ilay-universal.apk",
                    "size": 18500000,
                    "state": "uploaded",
                    "browser_download_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/download/v1.2.0/ilay-universal.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val selected = client.parseReleasesArrayJson(arrayJson)
        assertNotNull(selected)
        assertEquals("v1.2.0", selected!!.tagName)
        assertEquals("ilay-universal.apk", selected.apkAssetName)
        assertEquals(18500000L, selected.apkAssetSizeBytes)
        assertEquals(
            "https://github.com/Muneeb1195/Ilay-for-X/releases/download/v1.2.0/ilay-universal.apk",
            selected.preferredDownloadUrl,
        )
    }

    @Test
    fun gitHubReleaseClient_handlesHttpFallbackAndRateLimit() = runBlocking {
        var nextStatus = 404
        val stableArrayPayload = """
            [
              {
                "tag_name": "v1.4.0",
                "name": "Release 1.4.0",
                "body": "Stability improvements",
                "draft": false,
                "prerelease": false,
                "html_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/tag/v1.4.0",
                "assets": []
              }
            ]
        """.trimIndent()

        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val (code, body) = when {
                    nextStatus == 429 -> 429 to "{}"
                    url.endsWith("/releases/latest") && nextStatus == 404 -> 404 to "{}"
                    else -> 200 to stableArrayPayload
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Mock")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val client = GitHubReleaseClient(okHttp, moshi)
        val fallbackResult = client.fetchLatestStableRelease(forceNetwork = true)
        assertTrue(fallbackResult is GitHubReleaseFetchResult.Success)
        val release = (fallbackResult as GitHubReleaseFetchResult.Success).release
        assertEquals("v1.4.0", release.tagName)
        assertEquals(release.htmlUrl, release.preferredDownloadUrl)

        nextStatus = 429
        val rateLimited = client.fetchLatestStableRelease(forceNetwork = true)
        assertTrue(rateLimited is GitHubReleaseFetchResult.RateLimited)
    }

    @Test
    fun appUpdateCoordinator_enforces24HourCooldownSkipTagAndManualBypass() = runBlocking {
        var nowMs = 1_000_000_000L
        var networkHits = 0
        val releaseJson = """
            {
              "tag_name": "v1.2.0",
              "name": "Ilay for X v1.2.0",
              "body": "Update notes here",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/tag/v1.2.0",
              "assets": [
                {
                  "name": "ilay-for-x-v1.2.0.apk",
                  "size": 10485760,
                  "state": "uploaded",
                  "browser_download_url": "https://github.com/Muneeb1195/Ilay-for-X/releases/download/v1.2.0/ilay-for-x-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()

        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkHits++
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(releaseJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val client = GitHubReleaseClient(okHttp, moshi)
        val store = FakeUpdateStateStore()

        val firstLaunchCoordinator = AppUpdateCoordinator(
            store = store,
            releaseClient = client,
            moshi = moshi,
            installedVersionName = "1.0",
            clockMs = { nowMs },
        )
        firstLaunchCoordinator.checkOnLaunchIfDue()
        assertEquals(1, networkHits)
        assertTrue(firstLaunchCoordinator.showLaunchPrompt.value)
        assertEquals("v1.2.0", firstLaunchCoordinator.availableRelease.value?.tagName)
        assertEquals(nowMs, store.lastCheckEpochMs)

        // Launch again 2 hours later -> cooldown blocks network check and popup
        nowMs += 2L * 60L * 60L * 1000L
        val secondLaunchCoordinator = AppUpdateCoordinator(
            store = store,
            releaseClient = client,
            moshi = moshi,
            installedVersionName = "1.0",
            clockMs = { nowMs },
        )
        secondLaunchCoordinator.checkOnLaunchIfDue()
        assertEquals(1, networkHits)
        assertFalse(secondLaunchCoordinator.showLaunchPrompt.value)
        assertEquals("v1.2.0", secondLaunchCoordinator.availableRelease.value?.tagName)

        // Manual check bypasses cooldown anytime
        val manualStatus = secondLaunchCoordinator.checkNowManual()
        assertEquals(2, networkHits)
        assertTrue(manualStatus is AppUpdateStatus.UpdateAvailable)

        // Skip version prevents launch prompt even after 24h elapses
        secondLaunchCoordinator.skipVersionFromPrompt("v1.2.0")
        nowMs += AppUpdateCoordinator.UPDATE_CHECK_INTERVAL_MS + 1_000L
        val thirdLaunchCoordinator = AppUpdateCoordinator(
            store = store,
            releaseClient = client,
            moshi = moshi,
            installedVersionName = "1.0",
            clockMs = { nowMs },
        )
        thirdLaunchCoordinator.checkOnLaunchIfDue()
        assertEquals(3, networkHits)
        assertFalse(thirdLaunchCoordinator.showLaunchPrompt.value)
        assertEquals("v1.2.0", thirdLaunchCoordinator.availableRelease.value?.tagName)

        // Once installed app matches v1.2.0, cached update clears automatically
        val updatedCoordinator = AppUpdateCoordinator(
            store = store,
            releaseClient = client,
            moshi = moshi,
            installedVersionName = "1.2.0",
            clockMs = { nowMs },
        )
        updatedCoordinator.refreshStoredState()
        assertNull(updatedCoordinator.availableRelease.value)
    }

    @Test
    fun appUpdateBrowserLauncher_buildsBrowsableIntentForSafeGitHubLinksOnly() {
        val validIntent = AppUpdateBrowserLauncher.buildExternalDownloadIntent(
            context = appContext,
            rawUrl = "https://github.com/Muneeb1195/Ilay-for-X/releases/download/v1.2.0/app.apk",
            targetBrowserPackage = appContext.packageName,
        )
        assertNotNull(validIntent)
        assertEquals(Intent.ACTION_VIEW, validIntent!!.action)
        assertTrue(validIntent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull(validIntent.`package`)

        assertNull(
            AppUpdateBrowserLauncher.buildExternalDownloadIntent(
                context = appContext,
                rawUrl = "https://untrusted.example.com/fake.apk",
            )
        )
    }

    @Test
    fun settingsSummary_andUpdateUiComponents_renderAndInvokeCallbacks() {
        val summaryWithUpdate = SettingsHubSummaryFormatter.advancedSummary(
            activeAccount = null,
            accountCount = 0,
            endpointCount = 10,
            hasCustomProxy = false,
            availableUpdateTag = "v1.2.0",
        )
        assertTrue(summaryWithUpdate.contains("Update v1.2.0 available"))

        val release = AppReleaseInfo(
            tagName = "v1.2.0",
            releaseName = "Ilay for X v1.2.0",
            releaseNotes = "Added GitHub update engine.",
            publishedAtIso = "2026-12-01T10:00:00Z",
            htmlUrl = "https://github.com/Muneeb1195/Ilay-for-X/releases/tag/v1.2.0",
            apkAssetName = "ilay-universal.apk",
            apkAssetSizeBytes = 15L * 1024L * 1024L,
            apkDownloadUrl = "https://github.com/Muneeb1195/Ilay-for-X/releases/download/v1.2.0/ilay-universal.apk",
        )

        var updateTapped = 0
        var laterTapped = 0
        var skipTapped = 0
        var manualCheckTapped = 0
        var openedDownloadUrl: String? = null

        composeRule.setContent {
            IlayForXTheme(amoledDark = true) {
                AppUpdateLaunchDialog(
                    release = release,
                    installedVersionName = "1.0",
                    onUpdateClick = { updateTapped++ },
                    onLaterClick = { laterTapped++ },
                    onSkipVersionClick = { skipTapped++ },
                )
                AppUpdateSettingsCard(
                    installedVersionName = "1.0",
                    updateStatus = AppUpdateStatus.UpdateAvailable(release),
                    availableUpdate = release,
                    lastCheckedEpochMs = 1_700_000_000_000L,
                    onCheckForUpdates = { manualCheckTapped++ },
                    onOpenDownloadUrl = { openedDownloadUrl = it },
                )
            }
        }

        composeRule.onNodeWithTag("app_update_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("update_dialog_download_button").performClick()
        composeRule.onNodeWithTag("update_dialog_later_button").performClick()
        composeRule.onNodeWithTag("update_dialog_skip_button").performClick()

        composeRule.onNodeWithTag("settings_app_updates_card").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_check_updates_button").performClick()
        composeRule.onNodeWithTag("settings_download_update_button").performClick()

        assertEquals(1, updateTapped)
        assertEquals(1, laterTapped)
        assertEquals(1, skipTapped)
        assertEquals(1, manualCheckTapped)
        assertEquals(release.preferredDownloadUrl, openedDownloadUrl)
    }
}
