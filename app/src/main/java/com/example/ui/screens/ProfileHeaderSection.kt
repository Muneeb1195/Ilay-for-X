package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwitchAccount
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.example.R
import com.example.data.remote.IlayImageCache
import com.example.data.remote.LocalImageQualityMode
import com.example.domain.model.ProfileTab
import com.example.domain.model.XUser
import com.example.ui.components.FormatUtils
import com.example.ui.components.IlayExpressiveTabPill
import com.example.ui.components.IlayLinkMovementText
import com.example.ui.components.LocalTweetCardHost
import com.example.ui.components.LowPolyBannerArt
import com.example.ui.components.UserAvatar
import com.example.ui.theme.BookmarkAmber
import com.example.ui.theme.VerifiedBlue
import com.example.ui.viewmodel.ProfileUiState

internal fun fullResProfileImageUrl(url: String): String =
    url.replace(Regex("_(normal|bigger|mini|200x200|400x400)(?=\\.[A-Za-z0-9]+($|\\?))"), "")

@Composable
internal fun ProfileHeaderSection(
    user: XUser,
    uiState: ProfileUiState,
    isSelfTab: Boolean,
    isOwnProfile: Boolean,
    visibleTabs: List<ProfileTab>,
    totalBookmarksCount: Int,
    previewAvatarCd: String,
    previewBannerCd: String,
    showOverflow: Boolean,
    onShowOverflowChange: (Boolean) -> Unit,
    onRequestBlockConfirm: () -> Unit,
    onBack: (() -> Unit)?,
    onOpenAvatarPreview: () -> Unit,
    onOpenBannerPreview: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAccountSwitcher: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onSelectTab: (ProfileTab) -> Unit,
    onToggleFollow: () -> Unit,
    onTogglePinBoost: () -> Unit,
    onToggleMute: () -> Unit,
    onSetBlock: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(162.dp)
                    .align(Alignment.TopCenter)
                    .then(
                        if (user.bannerUrl.isNotBlank()) {
                            Modifier.clickable(
                                onClickLabel = previewBannerCd,
                                onClick = onOpenBannerPreview,
                            )
                        } else {
                            Modifier
                        }
                    )
                    .testTag("profile_banner_image"),
            ) {
                LowPolyBannerArt(
                    contentDescriptionText = "Default low-poly geometric profile banner",
                    modifier = Modifier.fillMaxSize(),
                )
                if (user.bannerUrl.isNotBlank()) {
                    val bannerContext = LocalContext.current
                    val imageQualityMode = LocalImageQualityMode.current
                    var useRawBannerFallback by remember(user.id, user.bannerUrl) {
                        mutableStateOf(false)
                    }
                    val bannerRequest = remember(
                        user.id,
                        user.bannerUrl,
                        bannerContext,
                        imageQualityMode,
                        useRawBannerFallback,
                    ) {
                        IlayImageCache.bannerRequest(
                            context = bannerContext,
                            rawUrl = user.bannerUrl,
                            mode = imageQualityMode,
                            useRawUrl = useRawBannerFallback,
                        )
                    }
                    key(user.id, user.bannerUrl, useRawBannerFallback) {
                        AsyncImage(
                            model = bannerRequest,
                            contentDescription = "${user.displayName} banner",
                            contentScale = ContentScale.Crop,
                            onError = {
                                if (!useRawBannerFallback) useRawBannerFallback = true
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                ProfileHeaderTopOverlay(
                    user = user,
                    uiState = uiState,
                    isSelfTab = isSelfTab,
                    isOwnProfile = isOwnProfile,
                    showOverflow = showOverflow,
                    onShowOverflowChange = onShowOverflowChange,
                    onRequestBlockConfirm = onRequestBlockConfirm,
                    onBack = onBack,
                    onOpenSearch = onOpenSearch,
                    onOpenAccountSwitcher = onOpenAccountSwitcher,
                    onOpenSettings = onOpenSettings,
                    onToggleMute = onToggleMute,
                    onSetBlock = onSetBlock,
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, bottom = 4.dp)
                    .zIndex(2f)
                    .border(3.5.dp, MaterialTheme.colorScheme.background, CircleShape)
                    .clip(CircleShape)
                    .clickable(
                        enabled = user.avatarUrl.isNotBlank(),
                        onClickLabel = previewAvatarCd,
                        onClick = onOpenAvatarPreview,
                    )
                    .testTag("profile_hero_avatar"),
            ) {
                UserAvatar(user.avatarUrl, user.displayName, size = 84.dp)
            }

            ProfileHeaderActionButtons(
                isOwnProfile = isOwnProfile,
                isBlocked = uiState.isBlocked,
                isPinnedBoost = uiState.isPinnedBoost,
                isFollowing = user.isFollowing,
                onToggleFollow = onToggleFollow,
                onTogglePinBoost = onTogglePinBoost,
                onSetBlock = onSetBlock,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 2.dp),
            )
        }

        ProfileBioAndStatsColumn(
            user = user,
            isOwnProfile = isOwnProfile,
            isMuted = uiState.isMuted,
            isBlocked = uiState.isBlocked,
            onToggleMute = onToggleMute,
            onOpenProfile = onOpenProfile,
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(visibleTabs) { tab ->
                val selected = uiState.selectedTab == tab
                val labelText = if (tab == ProfileTab.BOOKMARKS && totalBookmarksCount > 0) {
                    "${tab.label} ($totalBookmarksCount)"
                } else {
                    tab.label
                }
                IlayExpressiveTabPill(
                    label = labelText,
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    leadingIcon = when (tab) {
                        ProfileTab.BOOKMARKS -> {
                            {
                                Icon(
                                    Icons.Outlined.BookmarkBorder,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else BookmarkAmber,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        ProfileTab.ARTICLES -> {
                            {
                                Icon(
                                    Icons.AutoMirrored.Outlined.Article,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        else -> null
                    },
                    testTag = "profile_tab_${tab.name.lowercase()}",
                )
            }
        }
    }
}

@Composable
private fun ProfileHeaderTopOverlay(
    user: XUser,
    uiState: ProfileUiState,
    isSelfTab: Boolean,
    isOwnProfile: Boolean,
    showOverflow: Boolean,
    onShowOverflowChange: (Boolean) -> Unit,
    onRequestBlockConfirm: () -> Unit,
    onBack: (() -> Unit)?,
    onOpenSearch: () -> Unit,
    onOpenAccountSwitcher: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleMute: () -> Unit,
    onSetBlock: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("profile_back_button"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
            }
        } else {
            Spacer(Modifier.width(1.dp))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)) {
                IconButton(
                    onClick = onOpenSearch,
                    modifier = Modifier.testTag("profile_search_button"),
                ) {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = stringResource(R.string.cd_profile_search),
                        tint = Color.White,
                    )
                }
            }
            if (isSelfTab) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)) {
                    IconButton(
                        onClick = onOpenAccountSwitcher,
                        modifier = Modifier.testTag("profile_switch_account_btn"),
                    ) {
                        Icon(Icons.Outlined.SwitchAccount, contentDescription = "Switch account", tint = Color.White)
                    }
                }
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)) {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("profile_open_settings_btn"),
                    ) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = Color.White)
                    }
                }
            } else if (!isOwnProfile) {
                Box {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)) {
                        IconButton(
                            onClick = { onShowOverflowChange(true) },
                            modifier = Modifier.testTag("profile_more_options_btn"),
                        ) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "More user options", tint = Color.White)
                        }
                    }
                    DropdownMenu(expanded = showOverflow, onDismissRequest = { onShowOverflowChange(false) }) {
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = if (uiState.isMuted) {
                                        Icons.AutoMirrored.Outlined.VolumeUp
                                    } else {
                                        Icons.AutoMirrored.Outlined.VolumeOff
                                    },
                                    contentDescription = null,
                                )
                            },
                            text = {
                                Text(if (uiState.isMuted) "Unmute @${user.handle}" else "Mute @${user.handle}")
                            },
                            onClick = {
                                onShowOverflowChange(false)
                                onToggleMute()
                            },
                            modifier = Modifier.testTag("profile_mute_menu_item"),
                        )
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = if (uiState.isBlocked) Icons.Outlined.CheckCircle else Icons.Outlined.Block,
                                    contentDescription = null,
                                    tint = if (uiState.isBlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                            },
                            text = {
                                Text(
                                    text = if (uiState.isBlocked) "Unblock @${user.handle}" else "Block @${user.handle}",
                                    color = if (uiState.isBlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                onShowOverflowChange(false)
                                if (uiState.isBlocked) onSetBlock(false) else onRequestBlockConfirm()
                            },
                            modifier = Modifier.testTag("profile_block_menu_item"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileHeaderActionButtons(
    isOwnProfile: Boolean,
    isBlocked: Boolean,
    isPinnedBoost: Boolean,
    isFollowing: Boolean,
    onToggleFollow: () -> Unit,
    onTogglePinBoost: () -> Unit,
    onSetBlock: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!isOwnProfile) {
            if (isBlocked) {
                Button(
                    onClick = { onSetBlock(false) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.testTag("profile_blocked_button"),
                ) {
                    Icon(Icons.Outlined.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Blocked")
                }
            } else {
                val actionPillModifier = Modifier.width(112.dp).height(40.dp)
                val actionPillPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)

                FilledTonalButton(
                    onClick = onTogglePinBoost,
                    shape = CircleShape,
                    colors = if (isPinnedBoost) {
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    } else {
                        ButtonDefaults.filledTonalButtonColors()
                    },
                    contentPadding = actionPillPadding,
                    modifier = actionPillModifier.testTag("boost_creator_button"),
                ) {
                    Icon(
                        if (isPinnedBoost) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome,
                        contentDescription = "Boost in For You",
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (isPinnedBoost) "Boosted" else "Boost",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (isFollowing) {
                    OutlinedButton(
                        onClick = onToggleFollow,
                        shape = CircleShape,
                        contentPadding = actionPillPadding,
                        modifier = actionPillModifier.testTag("follow_button"),
                    ) {
                        Text(
                            text = "Following",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Button(
                        onClick = onToggleFollow,
                        shape = CircleShape,
                        contentPadding = actionPillPadding,
                        modifier = actionPillModifier.testTag("follow_button"),
                    ) {
                        Text(
                            text = "Follow",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileBioAndStatsColumn(
    user: XUser,
    isOwnProfile: Boolean,
    isMuted: Boolean,
    isBlocked: Boolean,
    onToggleMute: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = user.displayName.ifBlank { "@${user.handle}" },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (user.isVerified) {
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Filled.Verified, contentDescription = "Verified", tint = VerifiedBlue, modifier = Modifier.size(20.dp))
            }
        }
        Text(
            text = "@${user.handle}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!isOwnProfile && isMuted && !isBlocked) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("profile_muted_banner"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            Icons.AutoMirrored.Outlined.VolumeOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Muted · Excluded from For You & Following",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = onToggleMute,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.testTag("profile_unmute_banner_button"),
                    ) {
                        Text("Unmute")
                    }
                }
            }
        }
        val cardHost = LocalTweetCardHost.current
        val bioAccent = MaterialTheme.colorScheme.primary
        if (user.bio.isNotBlank()) {
            IlayLinkMovementText(
                text = user.bio,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                accentColor = bioAccent,
                onMentionClick = onOpenProfile,
                onHashtagClick = cardHost.openHashtag,
                onUrlClick = cardHost.openUrl,
                modifier = Modifier.testTag("profile_bio_text"),
            )
        }
        if (user.websiteUrl.isNotBlank()) {
            val displayWebsite = remember(user.websiteUrl) { FormatUtils.formatDisplayUrl(user.websiteUrl) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { cardHost.openUrl(user.websiteUrl) }
                    .padding(vertical = 4.dp, horizontal = 2.dp)
                    .testTag("profile_website_link"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Link,
                    contentDescription = stringResource(R.string.cd_profile_website_link),
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = displayWebsite,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val formattedJoined = remember(user.joinedAtEpochMs, user.joinedLabel) {
            FormatUtils.formatJoinedDate(user.joinedAtEpochMs, user.joinedLabel)
        }
        if (user.location.isNotBlank() || formattedJoined.isNotBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (user.location.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(3.dp))
                        Text(user.location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (formattedJoined.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CalendarMonth, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(3.dp))
                        Text(formattedJoined, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("profile_follow_stats_row"),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProfileFollowCountChip(count = user.followingCount, label = "Following")
            ProfileFollowCountChip(count = user.followersCount, label = "Followers")
        }
    }
}

@Composable
private fun ProfileFollowCountChip(count: Long, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = FormatUtils.compactCount(count).ifBlank { "0" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
