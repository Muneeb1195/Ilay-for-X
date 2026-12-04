package com.example.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.R
import com.example.ui.screens.SettingsCategory
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

/**
 * Type-safe `@Serializable` Navigation Compose destinations for Ilay for X.
 */
sealed interface IlayRoute {
    @Serializable
    data object Home : IlayRoute

    @Serializable
    data object Explore : IlayRoute

    @Serializable
    data object Activity : IlayRoute

    @Serializable
    data object Bookmarks : IlayRoute

    @Serializable
    data object ProfileSelf : IlayRoute

    @Serializable
    data object Settings : IlayRoute

    @Serializable
    data class SettingsCategoryRoute(val categoryArg: String) : IlayRoute

    @Serializable
    data object InterestInspector : IlayRoute

    @Serializable
    data class Thread(
        val tweetId: String,
        val handle: String = "i",
    ) : IlayRoute

    @Serializable
    data class Article(
        val tweetId: String = "",
        val handle: String = "",
        val articleId: String = "",
        val url: String = "",
    ) : IlayRoute

    @Serializable
    data class UserProfile(val handle: String) : IlayRoute

    @Serializable
    data class Composer(
        val replyId: String? = null,
        val replyHandle: String? = null,
        val quoteId: String? = null,
        val quoteAuthor: String? = null,
        val quoteSnippet: String? = null,
        val prefillText: String? = null,
    ) : IlayRoute
}

internal enum class TopDestination(
    val route: IlayRoute,
    val routeClass: KClass<out IlayRoute>,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    HOME(IlayRoute.Home, IlayRoute.Home::class, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home),
    ACTIVITY(IlayRoute.Activity, IlayRoute.Activity::class, R.string.nav_activity, Icons.Filled.Notifications, Icons.Outlined.Notifications),
    BOOKMARKS(IlayRoute.Bookmarks, IlayRoute.Bookmarks::class, R.string.nav_bookmarks, Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder),
}

internal fun settingsCategoryRoute(category: SettingsCategory): IlayRoute.SettingsCategoryRoute =
    IlayRoute.SettingsCategoryRoute(categoryArg = category.routeArg)

internal fun threadRoute(tweetId: String, handle: String): IlayRoute.Thread =
    IlayRoute.Thread(
        tweetId = tweetId,
        handle = handle.trim().removePrefix("@").ifBlank { "i" },
    )

internal fun articleRoute(
    tweetId: String,
    handle: String,
    articleId: String = "",
    rawUrl: String = "",
): IlayRoute.Article = IlayRoute.Article(
    tweetId = tweetId.trim(),
    handle = handle.trim().removePrefix("@"),
    articleId = articleId.trim(),
    url = rawUrl.trim(),
)

internal fun userProfileRoute(handle: String): IlayRoute.UserProfile =
    IlayRoute.UserProfile(handle = handle.trim().removePrefix("@"))

internal fun composerRoute(
    replyId: String? = null,
    replyHandle: String? = null,
    quoteId: String? = null,
    quoteAuthor: String? = null,
    quoteSnippet: String? = null,
    prefillText: String? = null,
): IlayRoute.Composer = IlayRoute.Composer(
    replyId = replyId,
    replyHandle = replyHandle,
    quoteId = quoteId,
    quoteAuthor = quoteAuthor,
    quoteSnippet = quoteSnippet?.take(140),
    prefillText = prefillText?.take(280),
)
