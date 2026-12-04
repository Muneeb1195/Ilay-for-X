package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.net.toUri
import com.example.R
import com.example.data.remote.GitHubReleaseClient
import com.example.domain.model.AppReleaseInfo
import com.example.domain.model.AppUpdateStatus
import com.example.domain.model.ReleaseUrlValidator
import com.example.domain.model.SemanticVersion
import com.example.ui.theme.IlayMotion
import java.util.Locale

/**
 * Safely hands off GitHub release and `.apk` download links to the user's system browser.
 * Only HTTPS URLs on allowlisted GitHub hosts are permitted.
 */
object AppUpdateBrowserLauncher {
    private const val NEUTRAL_PROBE_URL = "https://github.com"
    private const val ANDROID_SYSTEM_RESOLVER_PKG = "android"

    fun buildExternalDownloadIntent(
        context: Context,
        rawUrl: String,
        targetBrowserPackage: String? = null,
    ): Intent? {
        val safeUrl = ReleaseUrlValidator.sanitizeGitHubReleaseUrl(rawUrl) ?: return null
        return Intent(Intent.ACTION_VIEW, safeUrl.toUri()).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            val safePkg = targetBrowserPackage?.takeIf {
                it.isNotBlank() && it != context.packageName && it != ANDROID_SYSTEM_RESOLVER_PKG
            }
            if (safePkg != null) setPackage(safePkg)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openUrl(context: Context, rawUrl: String): Boolean {
        val defaultPkg = resolveDefaultBrowserPackage(context.packageManager, context.packageName)
        val targetedIntent = buildExternalDownloadIntent(context, rawUrl, defaultPkg) ?: return false

        val openedTargeted = runCatching {
            context.startActivity(targetedIntent)
            true
        }.getOrDefault(false)
        if (openedTargeted) return true

        val genericIntent = buildExternalDownloadIntent(context, rawUrl, null) ?: return false
        return runCatching {
            context.startActivity(genericIntent)
            true
        }.getOrDefault(false)
    }

    private fun resolveDefaultBrowserPackage(pm: PackageManager, selfPkg: String): String? {
        val probe = Intent(Intent.ACTION_VIEW, NEUTRAL_PROBE_URL.toUri()).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val resolved: ResolveInfo? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(
                    probe,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrNull()
        val pkg = resolved?.activityInfo?.packageName
        return pkg?.takeIf { it.isNotBlank() && it != selfPkg && it != ANDROID_SYSTEM_RESOLVER_PKG }
    }
}

internal fun formatApkSizeLabel(sizeBytes: Long?): String? {
    if (sizeBytes == null || sizeBytes <= 0L) return null
    val mb = sizeBytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        val kb = (sizeBytes / 1024L).coerceAtLeast(1L)
        "$kb KB"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppUpdateLaunchDialog(
    release: AppReleaseInfo,
    installedVersionName: String,
    onUpdateClick: () -> Unit,
    onLaterClick: () -> Unit,
    onSkipVersionClick: () -> Unit,
) {
    val installedLabel = "v${SemanticVersion.normalizeTag(installedVersionName)}"
    val remoteLabel = release.tagName.let { if (it.startsWith("v", ignoreCase = true)) it else "v$it" }
    val apkSizeLabel = formatApkSizeLabel(release.apkAssetSizeBytes)

    Dialog(onDismissRequest = onLaterClick) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("app_update_dialog"),
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.update_dialog_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = release.displayTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = "$installedLabel → $remoteLabel",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    if (!release.apkAssetName.isNullOrBlank()) {
                        val chipText = if (apkSizeLabel != null) {
                            "${release.apkAssetName} · $apkSizeLabel"
                        } else {
                            release.apkAssetName
                        }
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                        ) {
                            Text(
                                text = chipText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val notesText = release.releaseNotes.ifBlank {
                        stringResource(R.string.update_dialog_notes_fallback)
                    }
                    Text(
                        text = notesText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onSkipVersionClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("update_dialog_skip_button"),
                    ) {
                        Text(stringResource(R.string.update_dialog_cta_skip))
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = onLaterClick,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("update_dialog_later_button"),
                        ) {
                            Text(stringResource(R.string.update_dialog_cta_later))
                        }

                        Button(
                            onClick = onUpdateClick,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("update_dialog_download_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.update_dialog_cta_update))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppUpdateSettingsCard(
    installedVersionName: String,
    updateStatus: AppUpdateStatus,
    availableUpdate: AppReleaseInfo?,
    lastCheckedEpochMs: Long,
    onCheckForUpdates: () -> Unit,
    onOpenDownloadUrl: (String) -> Unit,
    repoSlug: String = GitHubReleaseClient.DEFAULT_REPO_SLUG,
) {
    val context = LocalContext.current
    val isChecking = updateStatus is AppUpdateStatus.Checking

    val lastCheckedText = if (lastCheckedEpochMs > 0L) {
        stringResource(
            R.string.update_settings_last_checked,
            FormatUtils.formatDeviceTime(context, lastCheckedEpochMs),
        )
    } else {
        stringResource(R.string.update_settings_never_checked)
    }

    val statusLine = when (updateStatus) {
        is AppUpdateStatus.Checking -> stringResource(R.string.update_settings_checking)
        is AppUpdateStatus.UpToDate -> stringResource(R.string.update_settings_up_to_date)
        is AppUpdateStatus.Error -> updateStatus.message
        is AppUpdateStatus.UpdateAvailable -> "New stable release ${updateStatus.release.tagName} ready"
        AppUpdateStatus.Idle -> if (availableUpdate != null) {
            "New stable release ${availableUpdate.tagName} ready"
        } else {
            lastCheckedText
        }
    }

    val statusColor = when (updateStatus) {
        is AppUpdateStatus.Error -> MaterialTheme.colorScheme.error
        is AppUpdateStatus.UpdateAvailable -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_app_updates_card"),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.update_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        R.string.update_settings_installed_version,
                        SemanticVersion.normalizeTag(installedVersionName),
                        repoSlug,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor,
                    modifier = Modifier.testTag("settings_update_status_text"),
                )
                if (lastCheckedEpochMs > 0L && updateStatus !is AppUpdateStatus.Idle) {
                    Text(
                        text = lastCheckedText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AnimatedVisibility(
                visible = availableUpdate != null,
                enter = fadeIn() + expandVertically(animationSpec = IlayMotion.spatialDefault()),
                exit = fadeOut() + shrinkVertically(),
            ) {
                availableUpdate?.let { release ->
                    val apkSizeLabel = formatApkSizeLabel(release.apkAssetSizeBytes)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_update_available_banner"),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.NewReleases,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = release.displayTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (!release.apkAssetName.isNullOrBlank()) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                    ) {
                                        Text(
                                            text = if (apkSizeLabel != null) {
                                                "${release.apkAssetName} · $apkSizeLabel"
                                            } else {
                                                release.apkAssetName
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }

                            if (release.releaseNotes.isNotBlank()) {
                                Text(
                                    text = release.releaseNotes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 6,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Button(
                                    onClick = { onOpenDownloadUrl(release.preferredDownloadUrl) },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("settings_download_update_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (!release.apkDownloadUrl.isNullOrBlank()) {
                                            stringResource(R.string.update_settings_download_apk_cta)
                                        } else {
                                            stringResource(R.string.update_settings_open_release_cta)
                                        }
                                    )
                                }

                                if (!release.apkDownloadUrl.isNullOrBlank()) {
                                    OutlinedButton(
                                        onClick = { onOpenDownloadUrl(release.htmlUrl) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("settings_open_release_notes_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.update_settings_release_notes_cta))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            FilledTonalButton(
                onClick = onCheckForUpdates,
                enabled = !isChecking,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("settings_check_updates_button"),
            ) {
                if (isChecking) {
                    IlayLoadingIndicator(size = 18.dp, color = MaterialTheme.colorScheme.onSecondaryContainer)
                } else {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.update_settings_check_cta))
            }
        }
    }
}
