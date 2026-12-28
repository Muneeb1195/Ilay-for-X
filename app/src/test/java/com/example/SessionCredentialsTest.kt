package com.example

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AccountEntity
import com.example.data.local.AppPreferences
import com.example.ui.components.SessionCredentialsDialog
import com.example.ui.components.SessionCredentialsHelper
import com.example.ui.screens.SettingsCategory
import com.example.ui.screens.SettingsCategoryScreen
import com.example.ui.theme.IlayForXTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp")
class SessionCredentialsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val appContext: Context
        get() = ApplicationProvider.getApplicationContext()

    private val sampleAccount = AccountEntity(
        userId = "1001",
        handle = "ilaytester",
        displayName = "Ilay Tester",
        avatarUrl = "",
        bannerUrl = "",
        authToken = "sample_auth_token_1234567890",
        ct0 = "sample_csrf_ct0_abcdef123456",
        isActive = true,
    )

    @Test
    fun helper_formatsCookieHeaderAndMarksClipboardSensitive() {
        val header = SessionCredentialsHelper.buildCookieHeader(
            authToken = "  tok_abc  ",
            ct0 = "  csrf_xyz  ",
        )
        assertEquals("auth_token=tok_abc; ct0=csrf_xyz", header)
        assertEquals("", SessionCredentialsHelper.buildCookieHeader("", "csrf_xyz"))
        assertEquals("", SessionCredentialsHelper.buildCookieHeader("tok_abc", " "))

        assertTrue(SessionCredentialsHelper.hasValidCredentials(sampleAccount))
        assertFalse(SessionCredentialsHelper.hasValidCredentials(null))
        assertFalse(SessionCredentialsHelper.hasValidCredentials(sampleAccount.copy(authToken = "")))

        val clip = SessionCredentialsHelper.buildSensitiveClipData("Cookie Header", header)
        assertEquals(header, clip.getItemAt(0).text.toString())
        val extras = clip.description.extras
        assertNotNull(extras)
        assertTrue(extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false))
    }

    @Test
    fun dialog_masksByDefault_revealsOnToggle_andCopiesExactCredentials() {
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        composeRule.setContent {
            IlayForXTheme(amoledDark = true) {
                SessionCredentialsDialog(
                    account = sampleAccount,
                    onDismiss = {},
                )
            }
        }

        // Masked by default
        composeRule.onNodeWithTag("session_credentials_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("session_cookie_header_value")
            .assertTextEquals(SessionCredentialsHelper.MASKED_PLACEHOLDER)
        composeRule.onNodeWithTag("session_auth_token_value")
            .assertTextEquals(SessionCredentialsHelper.MASKED_PLACEHOLDER)
        composeRule.onNodeWithTag("session_csrf_token_value")
            .assertTextEquals(SessionCredentialsHelper.MASKED_PLACEHOLDER)

        // Copy Cookie Header
        composeRule.onNodeWithTag("copy_cookie_header_button").performClick()
        assertEquals(
            "auth_token=sample_auth_token_1234567890; ct0=sample_csrf_ct0_abcdef123456",
            clipboard.primaryClip?.getItemAt(0)?.text?.toString(),
        )
        assertTrue(
            clipboard.primaryClip?.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        )

        // Copy Auth Token
        composeRule.onNodeWithTag("copy_auth_token_button").performClick()
        assertEquals(
            "sample_auth_token_1234567890",
            clipboard.primaryClip?.getItemAt(0)?.text?.toString(),
        )

        // Copy CSRF Token
        composeRule.onNodeWithTag("copy_csrf_token_button").performClick()
        assertEquals(
            "sample_csrf_ct0_abcdef123456",
            clipboard.primaryClip?.getItemAt(0)?.text?.toString(),
        )

        // Reveal values and confirm exact plaintext renders
        composeRule.onNodeWithTag("session_credentials_toggle_visibility").performClick()
        composeRule.onNodeWithTag("session_cookie_header_value")
            .assertTextEquals("auth_token=sample_auth_token_1234567890; ct0=sample_csrf_ct0_abcdef123456")
        composeRule.onNodeWithTag("session_auth_token_value")
            .assertTextEquals("sample_auth_token_1234567890")
        composeRule.onNodeWithTag("session_csrf_token_value")
            .assertTextEquals("sample_csrf_ct0_abcdef123456")
    }

    @Test
    fun settingsAdvanced_showsSessionCredentialsButtonOnlyWhenSignedIn() {
        composeRule.setContent {
            IlayForXTheme(amoledDark = true) {
                SettingsCategoryScreen(
                    category = SettingsCategory.ADVANCED,
                    preferences = AppPreferences(),
                    activeAccount = sampleAccount,
                    accountCount = 1,
                    mutedRules = emptyList(),
                    userModerations = emptyList(),
                    affinities = emptyList(),
                    endpointDiagnostics = emptyList(),
                    isRefreshingRegistry = false,
                    onBack = {},
                    onSetThemeMode = {},
                    onSetAmoledDark = {},
                    onSetDynamicColor = {},
                    onSetAccentPreset = {},
                    onSetFeedDensity = {},
                    onSetImageQualityMode = {},
                    onSetSwipeRight = {},
                    onSetSwipeLeft = {},
                    onSetRecencyWeight = {},
                    onSetAffinityWeight = {},
                    onSetBlurSensitive = {},
                    onSetExcludeRiskyAndNsfw = {},
                    onSetShowRankBadges = {},
                    onAddMutedRule = { _, _ -> },
                    onRemoveMutedRule = {},
                    onUnmuteUser = {},
                    onUnblockUser = {},
                    onResetForYou = {},
                    onSaveProxyUrl = {},
                    onSavePublicHandles = {},
                    onRefreshRegistry = {},
                    onOpenAccountSwitcher = {},
                    onOpenInterestInspector = {},
                )
            }
        }

        composeRule.onNodeWithTag("settings_session_credentials_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithTag("session_credentials_dialog").assertIsDisplayed()
    }
}
