package com.example.data.remote

import com.example.domain.model.AppReleaseInfo
import com.example.domain.model.ReleaseUrlValidator
import com.example.domain.model.SemanticVersion
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

@JsonClass(generateAdapter = true)
data class GitHubReleaseAssetDto(
    @Json(name = "name") val name: String = "",
    @Json(name = "content_type") val contentType: String? = null,
    @Json(name = "size") val size: Long = 0L,
    @Json(name = "browser_download_url") val browserDownloadUrl: String = "",
    @Json(name = "state") val state: String? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubReleaseDto(
    @Json(name = "tag_name") val tagName: String = "",
    @Json(name = "name") val name: String? = null,
    @Json(name = "body") val body: String? = null,
    @Json(name = "draft") val draft: Boolean = false,
    @Json(name = "prerelease") val prerelease: Boolean = false,
    @Json(name = "published_at") val publishedAt: String? = null,
    @Json(name = "html_url") val htmlUrl: String = "",
    @Json(name = "assets") val assets: List<GitHubReleaseAssetDto> = emptyList(),
)

sealed interface GitHubReleaseFetchResult {
    data class Success(val release: AppReleaseInfo) : GitHubReleaseFetchResult
    data object NoStableRelease : GitHubReleaseFetchResult
    data class RateLimited(val resetEpochSeconds: Long? = null) : GitHubReleaseFetchResult
    data class Failure(val message: String) : GitHubReleaseFetchResult
}

/**
 * Fetches and parses the latest stable GitHub release for `Muneeb1195/Ilay-for-X`.
 */
class GitHubReleaseClient(
    private val okHttpClient: OkHttpClient,
    private val moshi: Moshi,
    private val repoOwner: String = DEFAULT_REPO_OWNER,
    private val repoName: String = DEFAULT_REPO_NAME,
    private val baseApiUrl: String = GITHUB_API_BASE_URL,
) {
    private val singleReleaseAdapter = moshi.adapter(GitHubReleaseDto::class.java)
    private val releaseListAdapter = moshi.adapter<List<GitHubReleaseDto>>(
        Types.newParameterizedType(List::class.java, GitHubReleaseDto::class.java)
    )

    suspend fun fetchLatestStableRelease(forceNetwork: Boolean = true): GitHubReleaseFetchResult {
        val cleanBase = baseApiUrl.trimEnd('/')
        val latestUrl = "$cleanBase/repos/$repoOwner/$repoName/releases/latest"

        return when (val latestResult = executeJsonGet(latestUrl, forceNetwork)) {
            is HttpOutcome.Ok -> {
                val parsed = parseLatestStableReleaseJson(latestResult.body)
                if (parsed != null) {
                    GitHubReleaseFetchResult.Success(parsed)
                } else {
                    // Fallback to releases list if /latest returned a filtered item
                    fetchFromReleasesList(cleanBase, forceNetwork)
                }
            }
            is HttpOutcome.NotFound -> fetchFromReleasesList(cleanBase, forceNetwork)
            is HttpOutcome.RateLimited -> GitHubReleaseFetchResult.RateLimited(latestResult.resetEpochSeconds)
            is HttpOutcome.Error -> GitHubReleaseFetchResult.Failure(latestResult.message)
        }
    }

    private suspend fun fetchFromReleasesList(
        cleanBase: String,
        forceNetwork: Boolean,
    ): GitHubReleaseFetchResult {
        val listUrl = "$cleanBase/repos/$repoOwner/$repoName/releases?per_page=10"
        return when (val listResult = executeJsonGet(listUrl, forceNetwork)) {
            is HttpOutcome.Ok -> {
                val parsed = parseReleasesArrayJson(listResult.body)
                if (parsed != null) {
                    GitHubReleaseFetchResult.Success(parsed)
                } else {
                    GitHubReleaseFetchResult.NoStableRelease
                }
            }
            is HttpOutcome.NotFound -> GitHubReleaseFetchResult.NoStableRelease
            is HttpOutcome.RateLimited -> GitHubReleaseFetchResult.RateLimited(listResult.resetEpochSeconds)
            is HttpOutcome.Error -> GitHubReleaseFetchResult.Failure(listResult.message)
        }
    }

    fun parseLatestStableReleaseJson(json: String): AppReleaseInfo? {
        val dto = runCatching { singleReleaseAdapter.fromJson(json) }.getOrNull() ?: return null
        return toStableReleaseInfo(dto)
    }

    fun parseReleasesArrayJson(json: String): AppReleaseInfo? {
        val dtos = runCatching { releaseListAdapter.fromJson(json) }.getOrNull().orEmpty()
        val stableCandidates = dtos.mapNotNull(::toStableReleaseInfo)
        return stableCandidates.maxWithOrNull { a, b ->
            SemanticVersion.compare(a.tagName, b.tagName)
        }
    }

    private fun toStableReleaseInfo(dto: GitHubReleaseDto): AppReleaseInfo? {
        if (dto.draft || dto.prerelease) return null
        val tag = dto.tagName.trim()
        if (tag.isBlank()) return null

        val safeHtmlUrl = ReleaseUrlValidator.sanitizeGitHubReleaseUrl(dto.htmlUrl) ?: return null
        val selectedApk = selectPreferredApkAsset(dto.assets)

        val cleanedNotes = dto.body
            ?.replace("\r\n", "\n")
            ?.trim()
            .orEmpty()

        return AppReleaseInfo(
            tagName = tag,
            releaseName = dto.name?.trim().orEmpty().ifBlank { tag },
            releaseNotes = cleanedNotes,
            publishedAtIso = dto.publishedAt?.trim().orEmpty(),
            htmlUrl = safeHtmlUrl,
            apkAssetName = selectedApk?.first?.name?.trim()?.takeIf { it.isNotBlank() },
            apkAssetSizeBytes = selectedApk?.first?.size?.takeIf { it > 0L },
            apkDownloadUrl = selectedApk?.second,
        )
    }

    private fun selectPreferredApkAsset(
        assets: List<GitHubReleaseAssetDto>,
    ): Pair<GitHubReleaseAssetDto, String>? {
        val validApkAssets = assets.mapNotNull { asset ->
            val fileName = asset.name.trim()
            val isUploaded = asset.state == null || asset.state.equals("uploaded", ignoreCase = true)
            if (!isUploaded || !fileName.endsWith(".apk", ignoreCase = true)) {
                return@mapNotNull null
            }
            val safeUrl = ReleaseUrlValidator.sanitizeGitHubReleaseUrl(asset.browserDownloadUrl)
                ?: return@mapNotNull null
            asset to safeUrl
        }
        if (validApkAssets.isEmpty()) return null

        // Prefer universal or arm64 APKs when multi-ABI APKs are attached, otherwise first valid APK.
        return validApkAssets.firstOrNull { (asset, _) ->
            asset.name.contains("universal", ignoreCase = true)
        } ?: validApkAssets.firstOrNull { (asset, _) ->
            asset.name.contains("arm64", ignoreCase = true)
        } ?: validApkAssets.first()
    }

    private sealed interface HttpOutcome {
        data class Ok(val body: String) : HttpOutcome
        data object NotFound : HttpOutcome
        data class RateLimited(val resetEpochSeconds: Long?) : HttpOutcome
        data class Error(val message: String) : HttpOutcome
    }

    private suspend fun executeJsonGet(url: String, forceNetwork: Boolean): HttpOutcome {
        val request = Request.Builder()
            .url(url)
            .apply {
                if (forceNetwork) cacheControl(CacheControl.FORCE_NETWORK)
            }
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Ilay-for-X-Android")
            .get()
            .build()

        return try {
            okHttpClient.newCall(request).awaitResponse().use { response ->
                val bodyString = response.body?.string().orEmpty()
                when {
                    response.isSuccessful -> HttpOutcome.Ok(bodyString)
                    response.code == 404 -> HttpOutcome.NotFound
                    response.code == 403 || response.code == 429 -> {
                        val remaining = response.header("X-RateLimit-Remaining")?.toIntOrNull()
                        val reset = response.header("X-RateLimit-Reset")?.toLongOrNull()
                        if (response.code == 429 || remaining == 0) {
                            HttpOutcome.RateLimited(reset)
                        } else {
                            HttpOutcome.Error("GitHub access denied (${response.code})")
                        }
                    }
                    else -> HttpOutcome.Error("GitHub returned HTTP ${response.code}")
                }
            }
        } catch (io: IOException) {
            HttpOutcome.Error(io.message ?: "Network error while checking updates")
        }
    }

    companion object {
        const val DEFAULT_REPO_OWNER = "Muneeb1195"
        const val DEFAULT_REPO_NAME = "Ilay-for-X"
        const val DEFAULT_REPO_SLUG = "$DEFAULT_REPO_OWNER/$DEFAULT_REPO_NAME"
        const val GITHUB_API_BASE_URL = "https://api.github.com"
    }
}
