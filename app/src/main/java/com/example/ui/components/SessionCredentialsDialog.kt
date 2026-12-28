package com.example.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.data.local.AccountEntity
import kotlinx.coroutines.delay

/**
 * Formats active X session credentials (`Cookie` header, `auth_token`, `ct0`) and copies them
 * to Android's clipboard flagged as sensitive so system previews remain hidden on Android 13+.
 */
object SessionCredentialsHelper {
    private const val COMPAT_EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    const val MASKED_PLACEHOLDER = "••••••••••••••••••••••••"

    fun buildCookieHeader(authToken: String, ct0: String): String {
        val cleanAuth = authToken.trim()
        val cleanCt0 = ct0.trim()
        if (cleanAuth.isBlank() || cleanCt0.isBlank()) return ""
        return "auth_token=$cleanAuth; ct0=$cleanCt0"
    }

    fun buildCookieHeader(account: AccountEntity): String =
        buildCookieHeader(account.authToken, account.ct0)

    fun hasValidCredentials(account: AccountEntity?): Boolean =
        account != null && account.authToken.isNotBlank() && account.ct0.isNotBlank()

    fun buildSensitiveClipData(label: String, secretValue: String): ClipData {
        val clip = ClipData.newPlainText(label, secretValue)
        val extras = PersistableBundle().apply {
            val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ClipDescription.EXTRA_IS_SENSITIVE
            } else {
                COMPAT_EXTRA_IS_SENSITIVE
            }
            putBoolean(key, true)
        }
        clip.description.extras = extras
        return clip
    }

    fun copySensitiveToClipboard(
        context: Context,
        label: String,
        secretValue: String,
    ): Boolean {
        if (secretValue.isBlank()) return false
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        return runCatching {
            clipboard.setPrimaryClip(buildSensitiveClipData(label, secretValue))
            true
        }.getOrDefault(false)
    }
}

private enum class CopiedCredentialField {
    COOKIE_HEADER,
    AUTH_TOKEN,
    CSRF_TOKEN,
}

/**
 * Material 3 dialog displaying the active signed-in account's `Cookie` header, `auth_token`,
 * and `ct0` CSRF token (masked by default) with one-tap sensitive clipboard copy actions.
 */
@Composable
fun SessionCredentialsDialog(
    account: AccountEntity,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val cleanAuthToken = remember(account.authToken) { account.authToken.trim() }
    val cleanCsrfToken = remember(account.ct0) { account.ct0.trim() }
    val cookieHeader = remember(cleanAuthToken, cleanCsrfToken) {
        SessionCredentialsHelper.buildCookieHeader(cleanAuthToken, cleanCsrfToken)
    }

    var revealValues by remember { mutableStateOf(false) }
    var copiedField by remember { mutableStateOf<CopiedCredentialField?>(null) }

    LaunchedEffect(copiedField) {
        if (copiedField != null) {
            delay(2_200L)
            copiedField = null
        }
    }

    val cookieLabel = stringResource(R.string.session_credentials_cookie_header_label)
    val authLabel = stringResource(R.string.session_credentials_auth_token_label)
    val csrfLabel = stringResource(R.string.session_credentials_csrf_token_label)

    val copiedBannerLabel = when (copiedField) {
        CopiedCredentialField.COOKIE_HEADER -> cookieLabel
        CopiedCredentialField.AUTH_TOKEN -> authLabel
        CopiedCredentialField.CSRF_TOKEN -> csrfLabel
        null -> null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .widthIn(max = 520.dp)
                .testTag("session_credentials_dialog"),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                                imageVector = Icons.Outlined.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.session_credentials_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (copiedBannerLabel != null) {
                                stringResource(R.string.session_credentials_copied_notice, copiedBannerLabel)
                            } else {
                                "@${account.handle}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (copiedBannerLabel != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("session_credentials_subtitle"),
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("session_credentials_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close_session_credentials),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.session_credentials_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }

                    CredentialCopyRow(
                        label = cookieLabel,
                        value = cookieHeader,
                        revealed = revealValues,
                        isCopied = copiedField == CopiedCredentialField.COOKIE_HEADER,
                        copyContentDescription = stringResource(R.string.cd_copy_cookie_header),
                        valueTestTag = "session_cookie_header_value",
                        copyButtonTestTag = "copy_cookie_header_button",
                        onCopy = {
                            if (SessionCredentialsHelper.copySensitiveToClipboard(context, cookieLabel, cookieHeader)) {
                                copiedField = CopiedCredentialField.COOKIE_HEADER
                            }
                        },
                    )

                    CredentialCopyRow(
                        label = authLabel,
                        value = cleanAuthToken,
                        revealed = revealValues,
                        isCopied = copiedField == CopiedCredentialField.AUTH_TOKEN,
                        copyContentDescription = stringResource(R.string.cd_copy_auth_token),
                        valueTestTag = "session_auth_token_value",
                        copyButtonTestTag = "copy_auth_token_button",
                        onCopy = {
                            if (SessionCredentialsHelper.copySensitiveToClipboard(context, authLabel, cleanAuthToken)) {
                                copiedField = CopiedCredentialField.AUTH_TOKEN
                            }
                        },
                    )

                    CredentialCopyRow(
                        label = csrfLabel,
                        value = cleanCsrfToken,
                        revealed = revealValues,
                        isCopied = copiedField == CopiedCredentialField.CSRF_TOKEN,
                        copyContentDescription = stringResource(R.string.cd_copy_csrf_token),
                        valueTestTag = "session_csrf_token_value",
                        copyButtonTestTag = "copy_csrf_token_button",
                        onCopy = {
                            if (SessionCredentialsHelper.copySensitiveToClipboard(context, csrfLabel, cleanCsrfToken)) {
                                copiedField = CopiedCredentialField.CSRF_TOKEN
                            }
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { revealValues = !revealValues },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("session_credentials_toggle_visibility"),
                    ) {
                        Icon(
                            imageVector = if (revealValues) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (revealValues) {
                                stringResource(R.string.session_credentials_hide)
                            } else {
                                stringResource(R.string.session_credentials_reveal)
                            }
                        )
                    }

                    Button(
                        onClick = onDismiss,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("session_credentials_done_button"),
                    ) {
                        Text(stringResource(R.string.session_credentials_done))
                    }
                }
            }
        }
    }
}

@Composable
private fun CredentialCopyRow(
    label: String,
    value: String,
    revealed: Boolean,
    isCopied: Boolean,
    copyContentDescription: String,
    valueTestTag: String,
    copyButtonTestTag: String,
    onCopy: () -> Unit,
) {
    val displayedText = if (revealed) value else SessionCredentialsHelper.MASKED_PLACEHOLDER
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (isCopied) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                if (revealed) {
                    SelectionContainer {
                        Text(
                            text = displayedText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag(valueTestTag),
                        )
                    }
                } else {
                    Text(
                        text = displayedText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(valueTestTag),
                    )
                }
            }

            FilledTonalIconButton(
                onClick = onCopy,
                enabled = value.isNotBlank(),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (isCopied) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (isCopied) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                ),
                modifier = Modifier.testTag(copyButtonTestTag),
            ) {
                Icon(
                    imageVector = if (isCopied) Icons.Filled.Check else Icons.Outlined.ContentCopy,
                    contentDescription = copyContentDescription,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
