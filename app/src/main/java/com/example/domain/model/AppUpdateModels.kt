package com.example.domain.model

import com.squareup.moshi.JsonClass
import java.net.URI

/**
 * Immutable snapshot of an eligible stable GitHub release for Ilay for X.
 */
@JsonClass(generateAdapter = true)
data class AppReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val releaseNotes: String,
    val publishedAtIso: String,
    val htmlUrl: String,
    val apkAssetName: String? = null,
    val apkAssetSizeBytes: Long? = null,
    val apkDownloadUrl: String? = null,
) {
    /** Direct APK asset link when present, otherwise the validated GitHub release page. */
    val preferredDownloadUrl: String
        get() = apkDownloadUrl ?: htmlUrl

    val displayTitle: String
        get() = releaseName.ifBlank { tagName }
}

/**
 * Reactive update check status shared between the launch prompt and Settings.
 */
sealed interface AppUpdateStatus {
    data object Idle : AppUpdateStatus
    data object Checking : AppUpdateStatus
    data class UpToDate(val checkedVersion: String) : AppUpdateStatus
    data class UpdateAvailable(val release: AppReleaseInfo) : AppUpdateStatus
    data class Error(val message: String) : AppUpdateStatus
}

/**
 * Pure Kotlin semantic version parser & comparator supporting tags like:
 * `1.0`, `v1.2.0`, `V2.10.3`, and pre-release suffixes like `1.2.0-rc.1`.
 */
object SemanticVersion {

    private data class ParsedVersion(
        val numericParts: List<Int>,
        val preReleaseParts: List<String>,
    )

    fun normalizeTag(raw: String): String {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("+")
            .trim()
    }

    /**
     * Returns true strictly when [remoteTag] represents a higher semantic version than [installedVersion].
     */
    fun isRemoteNewer(installedVersion: String, remoteTag: String): Boolean {
        val installed = parse(installedVersion) ?: return false
        val remote = parse(remoteTag) ?: return false
        return compareParsed(remote, installed) > 0
    }

    fun compare(left: String, right: String): Int {
        val parsedLeft = parse(left)
        val parsedRight = parse(right)
        return when {
            parsedLeft != null && parsedRight != null -> compareParsed(parsedLeft, parsedRight)
            else -> normalizeTag(left).compareTo(normalizeTag(right), ignoreCase = true)
        }
    }

    private fun parse(raw: String): ParsedVersion? {
        val clean = normalizeTag(raw)
        if (clean.isBlank()) return null

        val dashIndex = clean.indexOf('-')
        val coreSection = if (dashIndex >= 0) clean.substring(0, dashIndex) else clean
        val preReleaseSection = if (dashIndex >= 0) clean.substring(dashIndex + 1) else ""

        val coreTokens = coreSection.split('.')
        if (coreTokens.isEmpty()) return null
        val numericParts = coreTokens.map { token ->
            token.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        }

        val preReleaseParts = if (preReleaseSection.isBlank()) {
            emptyList()
        } else {
            preReleaseSection.split('.').filter { it.isNotBlank() }
        }

        return ParsedVersion(numericParts = numericParts, preReleaseParts = preReleaseParts)
    }

    private fun compareParsed(a: ParsedVersion, b: ParsedVersion): Int {
        val maxLen = maxOf(a.numericParts.size, b.numericParts.size)
        for (i in 0 until maxLen) {
            val leftPart = a.numericParts.getOrElse(i) { 0 }
            val rightPart = b.numericParts.getOrElse(i) { 0 }
            if (leftPart != rightPart) return leftPart.compareTo(rightPart)
        }

        // Core versions are equal: stable release (no pre-release) outranks pre-release.
        if (a.preReleaseParts.isEmpty() && b.preReleaseParts.isEmpty()) return 0
        if (a.preReleaseParts.isEmpty()) return 1
        if (b.preReleaseParts.isEmpty()) return -1

        val preLen = maxOf(a.preReleaseParts.size, b.preReleaseParts.size)
        for (i in 0 until preLen) {
            val leftPre = a.preReleaseParts.getOrNull(i) ?: return -1
            val rightPre = b.preReleaseParts.getOrNull(i) ?: return 1
            val leftNum = leftPre.toIntOrNull()
            val rightNum = rightPre.toIntOrNull()
            val cmp = when {
                leftNum != null && rightNum != null -> leftNum.compareTo(rightNum)
                leftNum != null -> -1 // Numeric identifiers always have lower precedence than non-numeric
                rightNum != null -> 1
                else -> leftPre.compareTo(rightPre, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }
}

/**
 * Validates untrusted GitHub release and asset download URLs before opening in an external browser.
 * Enforces HTTPS scheme and an explicit GitHub host allowlist.
 */
object ReleaseUrlValidator {
    private val ALLOWED_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    fun sanitizeGitHubReleaseUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https") return null
        if (!uri.userInfo.isNullOrBlank()) return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in ALLOWED_HOSTS) return null
        return uri.toASCIIString()
    }
}
