package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AccountEntity
import com.example.data.local.BookmarkEntity
import com.example.data.remote.NitterVerificationRequest
import com.example.data.remote.findNitterChallengeException
import com.example.data.remote.toVerificationRequest
import com.example.data.repository.XRepository
import com.example.domain.model.ProfileTab
import com.example.domain.model.SearchTab
import com.example.domain.model.Tweet
import com.example.domain.model.XUser
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileUiState(
    val user: XUser? = null,
    val selectedTab: ProfileTab = ProfileTab.POSTS,
    val tweets: List<Tweet> = emptyList(),
    val articles: List<Tweet> = emptyList(),
    val isPinnedBoost: Boolean = false,
    val isMuted: Boolean = false,
    val isBlocked: Boolean = false,
    val isLoading: Boolean = true,
    val isUserRefreshing: Boolean = false,
    val isTabLoading: Boolean = false,
    val errorMessage: String? = null,
    val isSearchOpen: Boolean = false,
    val searchQuery: String = "",
    val searchTab: SearchTab = SearchTab.LATEST,
    val searchResults: List<Tweet> = emptyList(),
    val searchNextCursor: String? = null,
    val isSearching: Boolean = false,
    val isLoadingMoreSearch: Boolean = false,
    val hasSearchedProfile: Boolean = false,
    val searchError: String? = null,
    val challengeRequest: NitterVerificationRequest? = null,
)

internal fun buildProfileSearchQuery(handle: String, query: String): String {
    val cleanHandle = handle.trim().removePrefix("@")
    val cleanQuery = query.trim()
    if (cleanHandle.isBlank()) return cleanQuery
    if (cleanQuery.isBlank()) return ""
    val alreadyScoped = Regex("(?i)(?:^|\\s)from:@?${Regex.escape(cleanHandle)}(?:\\s|$)")
        .containsMatchIn(cleanQuery)
    return if (alreadyScoped) cleanQuery else "from:$cleanHandle $cleanQuery"
}

internal fun filterProfileLocalTweets(
    tweets: List<Tweet>,
    query: String,
    tab: SearchTab,
): List<Tweet> {
    val tokens = query.trim().lowercase()
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() && !it.startsWith("from:") && !it.startsWith("filter:") }
    if (tokens.isEmpty()) return emptyList()
    return tweets
        .distinctBy { it.id }
        .filter { tweet ->
            val searchable = buildString {
                append(tweet.text)
                tweet.quotedTweet?.let {
                    append(' ')
                    append(it.text)
                }
                tweet.linkPreview?.let {
                    append(' ')
                    append(it.title)
                    append(' ')
                    append(it.description)
                    append(' ')
                    append(it.domain)
                }
                tweet.article?.let {
                    append(' ')
                    append(it.title)
                    append(' ')
                    append(it.previewText)
                }
            }.lowercase()
            tokens.all { token ->
                val bare = token.removePrefix("#")
                searchable.contains(token) ||
                    (bare.isNotBlank() && (searchable.contains("#$bare") || searchable.contains(bare)))
            }
        }
        .let { list -> if (tab == SearchTab.MEDIA) list.filter { it.media.isNotEmpty() } else list }
        .let { list ->
            if (tab == SearchTab.TOP) {
                list.sortedByDescending { it.metrics.likes + it.metrics.reposts * 2L }
            } else {
                list.sortedByDescending { it.createdAtEpochMs }
            }
        }
}

class ProfileViewModel(private val repository: XRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(ProfileUiState())
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val bookmarkDelegate = BookmarkCollectionDelegate(
        repository = repository,
        scope = viewModelScope,
        emitEvent = { _events.tryEmit(it) },
    )

    val bookmarkFilter: StateFlow<String> = bookmarkDelegate.searchQuery
    val selectedBookmarkFolder: StateFlow<String?> = bookmarkDelegate.selectedFolder
    val isSyncingBookmarks: StateFlow<Boolean> = bookmarkDelegate.isSyncing
    val isLoadingMoreBookmarks: StateFlow<Boolean> = bookmarkDelegate.isLoadingMore
    val hasMoreRemoteBookmarks: StateFlow<Boolean> = bookmarkDelegate.hasMoreRemote
    val totalBookmarksCount: StateFlow<Int> = bookmarkDelegate.totalCount
    val bookmarkFolders: StateFlow<List<Pair<String, Int>>> = bookmarkDelegate.folders
    val savedBookmarks: StateFlow<List<Pair<BookmarkEntity, Tweet>>> = bookmarkDelegate.bookmarks

    private var viewingOwnProfile = false
    private var tabLoadJob: Job? = null
    private var refreshJob: Job? = null
    private var profileSearchJob: Job? = null
    private var moderationObserveJob: Job? = null
    private var lastLoadedHandle: String? = null

    init {
        viewModelScope.launch {
            repository.pollUpdates.collect { update ->
                _uiState.update { cur ->
                    val changed = cur.tweets.any { it.matchesTweetOrQuote(update.tweetId) } ||
                        cur.articles.any { it.matchesTweetOrQuote(update.tweetId) } ||
                        cur.searchResults.any { it.matchesTweetOrQuote(update.tweetId) }
                    if (!changed) cur else cur.copy(
                        tweets = cur.tweets.map { it.withUpdatedPoll(update.tweetId, update.poll) },
                        articles = cur.articles.map { it.withUpdatedPoll(update.tweetId, update.poll) },
                        searchResults = cur.searchResults.map { it.withUpdatedPoll(update.tweetId, update.poll) },
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.nitterVerificationCoordinator.verifiedHostEvents.collect {
                if (_uiState.value.challengeRequest != null) {
                    refresh()
                }
            }
        }
    }

    fun verifyBlockedMirror() {
        val req = _uiState.value.challengeRequest ?: return
        repository.nitterVerificationCoordinator.requestVerification(
            mirrorBaseUrl = req.mirrorBaseUrl,
            targetUrl = req.targetUrl,
            reason = req.reason,
            userInitiated = true,
        )
    }

    fun updateBookmarkFilter(query: String) = bookmarkDelegate.updateSearch(query)

    fun selectBookmarkFolder(folder: String?) = bookmarkDelegate.selectFolder(folder)

    fun moveBookmarkToFolder(tweetId: String, folderTag: String) =
        bookmarkDelegate.moveToFolder(tweetId, folderTag)

    fun syncBookmarksFromX() = bookmarkDelegate.syncFromX(
        successMessage = { count -> "Synced $count newest bookmarks" },
        failureFallback = "Sign in to sync X bookmarks",
    )

    fun loadMoreBookmarks() = bookmarkDelegate.loadMoreBookmarks()

    fun loadSelfProfile(account: AccountEntity) {
        viewingOwnProfile = true
        viewModelScope.launch {
            val isPlaceholder = account.handle.isBlank() || account.handle == "x_user" || account.handle == "x_account"
            val currentTab = _uiState.value.selectedTab

            // 1. Instant Room cache hydration (< 20ms) so profile NEVER reloads from an empty page on startup
            val cachedUser = repository.getCachedUserProfile(handle = account.handle, userId = account.userId)
            val displayUser = cachedUser ?: if (!isPlaceholder) {
                XUser(
                    id = account.userId,
                    handle = account.handle,
                    displayName = account.displayName.ifBlank { account.handle },
                    avatarUrl = account.avatarUrl,
                    bannerUrl = account.bannerUrl,
                )
            } else {
                null
            }

            if (displayUser != null) {
                val cachedTabItems = if (currentTab != ProfileTab.BOOKMARKS) {
                    repository.getCachedProfileTabTweets(displayUser.handle, currentTab)
                } else {
                    emptyList()
                }
                _uiState.update { cur ->
                    cur.copy(
                        user = displayUser,
                        tweets = if (currentTab != ProfileTab.ARTICLES && currentTab != ProfileTab.BOOKMARKS && cachedTabItems.isNotEmpty()) {
                            cachedTabItems
                        } else cur.tweets,
                        articles = if (currentTab == ProfileTab.ARTICLES && cachedTabItems.isNotEmpty()) {
                            cachedTabItems
                        } else cur.articles,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
                // Kick off tab content refresh immediately in parallel if we already have a real user id
                if (displayUser.id.all(Char::isDigit) && displayUser.id.isNotBlank()) {
                    loadTabContent(displayUser, currentTab)
                }
            } else {
                _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            }

            // 2. Refresh latest profile stats/bio in background without wiping visible cached UI
            repository.refreshActiveAccountProfile()
                .onSuccess { freshUser ->
                    val pinned = repository.isCreatorPinned(freshUser.handle)
                    val tabAlreadyStarted = displayUser != null &&
                        displayUser.id == freshUser.id &&
                        displayUser.id.all(Char::isDigit) &&
                        displayUser.id.isNotBlank()
                    _uiState.update {
                        it.copy(
                            user = freshUser,
                            isPinnedBoost = pinned,
                            isLoading = false,
                            errorMessage = null,
                        )
                    }
                    if (!tabAlreadyStarted) {
                        loadTabContent(freshUser, _uiState.value.selectedTab)
                    }
                }
                .onFailure { err ->
                    _uiState.update { cur ->
                        cur.copy(
                            isLoading = false,
                            errorMessage = if (cur.user == null) err.message ?: "Unable to load your X profile" else null,
                        )
                    }
                }
        }
    }

    fun loadProfile(handle: String, activeAccountHandle: String? = null) {
        val cleanHandle = handle.trim().removePrefix("@")
        if (!lastLoadedHandle.equals(cleanHandle, ignoreCase = true)) {
            closeSearch()
        }
        lastLoadedHandle = cleanHandle
        viewingOwnProfile = !activeAccountHandle.isNullOrBlank() &&
            activeAccountHandle.equals(cleanHandle, ignoreCase = true)
        if (!viewingOwnProfile && cleanHandle.isNotBlank()) {
            observeModerationForHandle(cleanHandle)
        } else {
            moderationObserveJob?.cancel()
            _uiState.update { it.copy(isMuted = false, isBlocked = false) }
        }
        viewModelScope.launch {
            val safeTab = if (!viewingOwnProfile && (_uiState.value.selectedTab == ProfileTab.LIKES || _uiState.value.selectedTab == ProfileTab.BOOKMARKS)) {
                ProfileTab.POSTS
            } else {
                _uiState.value.selectedTab
            }

            // 1. Hydrate from Room/RAM cache first for sub-50ms display
            val cachedUser = repository.getCachedUserProfile(handle = handle)
            val cachedTabItems = if (cachedUser != null && safeTab != ProfileTab.BOOKMARKS) {
                repository.getCachedProfileTabTweets(cachedUser.handle, safeTab)
            } else {
                emptyList()
            }
            val pinned = repository.isCreatorPinned(handle)

            if (cachedUser != null) {
                _uiState.update {
                    it.copy(
                        user = cachedUser,
                        selectedTab = safeTab,
                        tweets = if (safeTab != ProfileTab.ARTICLES && safeTab != ProfileTab.BOOKMARKS) cachedTabItems else it.tweets,
                        articles = if (safeTab == ProfileTab.ARTICLES) cachedTabItems else it.articles,
                        isPinnedBoost = pinned && !cachedUser.isBlocked,
                        isMuted = cachedUser.isMuted,
                        isBlocked = cachedUser.isBlocked,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
                if (cachedUser.id.all(Char::isDigit) && cachedUser.id.isNotBlank()) {
                    loadTabContent(cachedUser, safeTab)
                }
            } else {
                _uiState.update { cur ->
                    cur.copy(isLoading = true, errorMessage = null, selectedTab = safeTab, isPinnedBoost = pinned)
                }
            }

            // 2. Refresh from network
            repository.loadUserProfile(handle, forceRefresh = cachedUser != null)
                .onSuccess { freshUser ->
                    val tabAlreadyStarted = cachedUser != null &&
                        cachedUser.id == freshUser.id &&
                        cachedUser.id.all(Char::isDigit) &&
                        cachedUser.id.isNotBlank()
                    _uiState.update {
                        it.copy(
                            user = freshUser,
                            isPinnedBoost = pinned && !freshUser.isBlocked,
                            isMuted = freshUser.isMuted,
                            isBlocked = freshUser.isBlocked,
                            isLoading = false,
                            errorMessage = null,
                            challengeRequest = null,
                        )
                    }
                    if (!tabAlreadyStarted) {
                        loadTabContent(freshUser, _uiState.value.selectedTab)
                    }
                }
                .onFailure { err ->
                    val challengeReq = err.findNitterChallengeException()?.toVerificationRequest()
                    _uiState.update { cur ->
                        cur.copy(
                            isLoading = false,
                            errorMessage = if (cur.user == null) err.message ?: "Profile unavailable" else null,
                            challengeRequest = challengeReq ?: cur.challengeRequest,
                        )
                    }
                }
        }
    }

    private fun observeModerationForHandle(handle: String) {
        moderationObserveJob?.cancel()
        moderationObserveJob = viewModelScope.launch {
            repository.observeUserModeration(handle).collect { mod ->
                val muted = mod?.isMuted ?: false
                val blocked = mod?.isBlocked ?: false
                _uiState.update { cur ->
                    cur.copy(
                        isMuted = muted,
                        isBlocked = blocked,
                        isPinnedBoost = if (blocked) false else cur.isPinnedBoost,
                        user = cur.user?.copy(
                            isMuted = muted,
                            isBlocked = blocked,
                            isFollowing = if (blocked) false else cur.user.isFollowing,
                        ),
                    )
                }
            }
        }
    }

    fun refresh() {
        val currentUser = _uiState.value.user
        val handle = currentUser?.handle?.takeIf { it.isNotBlank() } ?: lastLoadedHandle
        val tab = _uiState.value.selectedTab

        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isUserRefreshing = true, errorMessage = null) }

            val profileResult = if (viewingOwnProfile) {
                repository.refreshActiveAccountProfile()
            } else if (!handle.isNullOrBlank()) {
                repository.loadUserProfile(handle, forceRefresh = true)
            } else {
                Result.failure(IllegalStateException("Profile unavailable"))
            }

            val resolvedUser = profileResult.getOrNull() ?: currentUser
            if (resolvedUser != null) {
                val pinned = repository.isCreatorPinned(resolvedUser.handle)
                _uiState.update {
                    it.copy(
                        user = resolvedUser,
                        isPinnedBoost = pinned,
                        isLoading = false,
                        errorMessage = null,
                        challengeRequest = null,
                    )
                }
                refreshTabForce(resolvedUser, tab)
            } else {
                val err = profileResult.exceptionOrNull()
                val msg = err?.message ?: "Unable to refresh profile"
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isUserRefreshing = false,
                        errorMessage = msg,
                        challengeRequest = err?.findNitterChallengeException()?.toVerificationRequest(),
                    )
                }
                _events.tryEmit(msg)
            }
        }
    }

    private suspend fun refreshTabForce(user: XUser, tab: ProfileTab) {
        when (tab) {
            ProfileTab.BOOKMARKS -> {
                if (viewingOwnProfile) {
                    bookmarkDelegate.syncNowSuspend(
                        successMessage = null,
                        failureFallback = "Unable to sync bookmarks",
                    )
                }
                _uiState.update { it.copy(isUserRefreshing = false, isTabLoading = false) }
            }
            ProfileTab.ARTICLES -> {
                repository.loadUserArticles(user, forceRefresh = true)
                    .onSuccess { articles ->
                        _uiState.update {
                            it.copy(
                                articles = articles,
                                isUserRefreshing = false,
                                isTabLoading = false,
                            )
                        }
                    }
                    .onFailure { err ->
                        _uiState.update { it.copy(isUserRefreshing = false, isTabLoading = false) }
                        _events.tryEmit(err.message ?: "Unable to refresh Articles")
                    }
            }
            else -> {
                val op = tab.graphqlOperationName()
                repository.loadUserTweets(user, op, cacheTab = tab, forceRefresh = true)
                    .onSuccess { list ->
                        val filtered = if (tab == ProfileTab.MEDIA) list.filter { it.media.isNotEmpty() } else list
                        _uiState.update {
                            it.copy(
                                tweets = filtered,
                                isUserRefreshing = false,
                                isTabLoading = false,
                                errorMessage = null,
                                challengeRequest = null,
                            )
                        }
                    }
                    .onFailure { err ->
                        val challengeReq = err.findNitterChallengeException()?.toVerificationRequest()
                        _uiState.update { cur ->
                            cur.copy(
                                isUserRefreshing = false,
                                isTabLoading = false,
                                errorMessage = if (cur.tweets.isEmpty()) err.message else cur.errorMessage,
                                challengeRequest = challengeReq,
                            )
                        }
                        _events.tryEmit(err.message ?: "Unable to refresh posts")
                    }
            }
        }
    }

    fun selectTab(tab: ProfileTab) {
        // X hides Likes & Bookmarks on other users' profiles
        if (!viewingOwnProfile && (tab == ProfileTab.LIKES || tab == ProfileTab.BOOKMARKS)) {
            return
        }
        _uiState.update { it.copy(selectedTab = tab) }
        _uiState.value.user?.let { loadTabContent(it, tab) }
    }

    private fun loadTabContent(user: XUser, tab: ProfileTab, forceRefresh: Boolean = false) {
        if (tab == ProfileTab.BOOKMARKS) {
            // Driven reactively from local Room BookmarkRepository; sync newest page once per session
            if (viewingOwnProfile && !bookmarkDelegate.isSyncing.value &&
                (forceRefresh || !bookmarkDelegate.hasAutoSynced || savedBookmarks.value.isEmpty())
            ) {
                syncBookmarksFromX()
            }
            return
        }
        tabLoadJob?.cancel()
        tabLoadJob = viewModelScope.launch {
            val cached = repository.getCachedProfileTabTweets(user.handle, tab)
            if (tab == ProfileTab.ARTICLES) {
                _uiState.update { cur ->
                    cur.copy(
                        articles = if (cached.isNotEmpty()) cached else cur.articles,
                        isTabLoading = cached.isEmpty(),
                        errorMessage = null,
                    )
                }
                repository.loadUserArticles(user, forceRefresh = forceRefresh)
                    .onSuccess { articles ->
                        _uiState.update { it.copy(articles = articles, isTabLoading = false, errorMessage = null) }
                    }
                    .onFailure { err ->
                        _uiState.update { cur ->
                            cur.copy(
                                isTabLoading = false,
                                errorMessage = if (cur.articles.isEmpty()) (err.message ?: "Unable to load Articles") else null,
                            )
                        }
                        _events.tryEmit(err.message ?: "Unable to load Articles")
                    }
                return@launch
            }

            _uiState.update { cur ->
                cur.copy(
                    tweets = if (cached.isNotEmpty()) cached else emptyList(),
                    isTabLoading = cached.isEmpty(),
                    errorMessage = null,
                )
            }
            val op = tab.graphqlOperationName()
            repository.loadUserTweets(user, op, cacheTab = tab, forceRefresh = forceRefresh)
                .onSuccess { list ->
                    val filtered = if (tab == ProfileTab.MEDIA) list.filter { it.media.isNotEmpty() } else list
                    _uiState.update {
                        it.copy(
                            tweets = filtered,
                            isTabLoading = false,
                            errorMessage = null,
                            challengeRequest = null,
                        )
                    }
                }
                .onFailure { err ->
                    val challengeReq = err.findNitterChallengeException()?.toVerificationRequest()
                    _uiState.update { cur ->
                        cur.copy(
                            isTabLoading = false,
                            errorMessage = if (cur.tweets.isEmpty()) (err.message ?: "Unable to load ${tab.label}") else null,
                            challengeRequest = challengeReq,
                        )
                    }
                }
        }
    }

    private fun ProfileTab.graphqlOperationName(): String = when (this) {
        ProfileTab.POSTS -> "UserTweets"
        ProfileTab.REPLIES -> "UserTweetsAndReplies"
        ProfileTab.MEDIA -> "UserMedia"
        ProfileTab.LIKES -> "Likes"
        ProfileTab.ARTICLES, ProfileTab.BOOKMARKS -> "UserTweets"
    }

    fun toggleFollow() {
        val u = _uiState.value.user ?: return
        val next = !u.isFollowing
        _uiState.update { it.copy(user = u.copy(isFollowing = next)) }
        viewModelScope.launch {
            repository.setFollow(u, next).onFailure { err ->
                _uiState.update { it.copy(user = u) }
                _events.tryEmit(err.message ?: "Sign in to follow")
            }.onSuccess {
                _events.tryEmit(if (next) "Following @${u.handle}" else "Unfollowed @${u.handle}")
            }
        }
    }

    fun togglePinBoost() {
        val u = _uiState.value.user ?: return
        viewModelScope.launch {
            repository.togglePinCreatorBoost(u.handle, u.displayName)
            val nowPinned = repository.isCreatorPinned(u.handle)
            _uiState.update { it.copy(isPinnedBoost = nowPinned) }
            _events.tryEmit(
                if (nowPinned) "Boosted @${u.handle} in For You"
                else "Removed @${u.handle} boost"
            )
        }
    }

    fun toggleMuteUser() {
        val u = _uiState.value.user ?: return
        val nextMute = !_uiState.value.isMuted
        _uiState.update {
            it.copy(
                isMuted = nextMute,
                user = u.copy(isMuted = nextMute),
            )
        }
        viewModelScope.launch {
            repository.setMuteUser(u, nextMute)
                .onSuccess { syncedWithX ->
                    val suffix = if (syncedWithX) "" else " (local filter)"
                    _events.tryEmit(
                        if (nextMute) "Muted @${u.handle} · Hidden from feeds$suffix"
                        else "Unmuted @${u.handle}$suffix"
                    )
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isMuted = !nextMute, user = u) }
                    _events.tryEmit(err.message ?: "Unable to update mute setting")
                }
        }
    }

    fun setBlockUser(block: Boolean) {
        val u = _uiState.value.user ?: return
        _uiState.update {
            it.copy(
                isBlocked = block,
                isPinnedBoost = if (block) false else it.isPinnedBoost,
                user = u.copy(isBlocked = block, isFollowing = if (block) false else u.isFollowing),
            )
        }
        viewModelScope.launch {
            repository.setBlockUser(u, block)
                .onSuccess { syncedWithX ->
                    val suffix = if (syncedWithX) "" else " (local filter)"
                    _events.tryEmit(
                        if (block) "Blocked @${u.handle} · Excluded from feeds$suffix"
                        else "Unblocked @${u.handle}$suffix"
                    )
                    if (!block) {
                        loadTabContent(u.copy(isBlocked = false), _uiState.value.selectedTab, forceRefresh = true)
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isBlocked = !block, user = u) }
                    _events.tryEmit(err.message ?: "Unable to update block setting")
                }
        }
    }

    fun toggleLike(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleLike(tweet)
                .onSuccess(::replaceProfileTweet)
                .onFailure { err -> _events.tryEmit(err.message ?: "Sign in to like posts") }
        }
    }

    fun toggleRepost(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleRepost(tweet)
                .onSuccess(::replaceProfileTweet)
                .onFailure { err -> _events.tryEmit(err.message ?: "Sign in to repost") }
        }
    }

    fun toggleBookmark(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleBookmark(tweet)
                .onSuccess { updated ->
                    replaceProfileTweet(updated)
                    _events.tryEmit(
                        if (updated.viewerState.isBookmarked) "Saved for offline reading"
                        else "Removed from Bookmarks"
                    )
                }
                .onFailure { err -> _events.tryEmit(err.message ?: "Unable to update bookmark") }
        }
    }

    fun openSearch() {
        _uiState.update { it.copy(isSearchOpen = true) }
    }

    fun closeSearch() {
        profileSearchJob?.cancel()
        _uiState.update {
            it.copy(
                isSearchOpen = false,
                searchQuery = "",
                searchResults = emptyList(),
                searchNextCursor = null,
                isSearching = false,
                isLoadingMoreSearch = false,
                hasSearchedProfile = false,
                searchError = null,
            )
        }
    }

    fun updateSearchQuery(query: String) {
        val trimmed = query.trim()
        val state = _uiState.value
        val localMatches = if (trimmed.isNotBlank()) {
            filterProfileLocalTweets(state.tweets + state.articles, trimmed, state.searchTab)
        } else {
            emptyList()
        }
        profileSearchJob?.cancel()
        _uiState.update {
            it.copy(
                searchQuery = query,
                searchResults = if (trimmed.isBlank()) emptyList() else localMatches,
                searchNextCursor = null,
                isSearching = trimmed.length >= PROFILE_MIN_AUTO_SEARCH_LEN,
                hasSearchedProfile = if (trimmed.isBlank()) false else localMatches.isNotEmpty(),
                searchError = null,
            )
        }
        if (trimmed.length >= PROFILE_MIN_AUTO_SEARCH_LEN) {
            profileSearchJob = viewModelScope.launch {
                delay(PROFILE_SEARCH_DEBOUNCE_MS)
                executeProfileSearch(trimmed, _uiState.value.searchTab)
            }
        }
    }

    fun selectSearchTab(tab: SearchTab) {
        if (tab == SearchTab.PEOPLE) return
        val trimmed = _uiState.value.searchQuery.trim()
        val localMatches = if (trimmed.isNotBlank()) {
            filterProfileLocalTweets(_uiState.value.tweets + _uiState.value.articles, trimmed, tab)
        } else {
            emptyList()
        }
        _uiState.update {
            it.copy(
                searchTab = tab,
                searchResults = if (trimmed.isBlank()) emptyList() else localMatches,
                searchNextCursor = null,
                searchError = null,
            )
        }
        if (trimmed.isNotBlank()) {
            submitProfileSearch()
        }
    }

    fun submitProfileSearch() {
        val trimmed = _uiState.value.searchQuery.trim()
        if (trimmed.isBlank()) return
        profileSearchJob?.cancel()
        profileSearchJob = viewModelScope.launch {
            executeProfileSearch(trimmed, _uiState.value.searchTab)
        }
    }

    private suspend fun executeProfileSearch(query: String, tab: SearchTab) {
        val handle = _uiState.value.user?.handle?.takeIf { it.isNotBlank() } ?: lastLoadedHandle.orEmpty()
        val scopedQuery = buildProfileSearchQuery(handle, query)
        if (scopedQuery.isBlank()) return

        val localMatches = filterProfileLocalTweets(_uiState.value.tweets + _uiState.value.articles, query, tab)
        val cachedPage = repository.peekCachedSearch(scopedQuery, tab)
        if (cachedPage != null) {
            val merged = mergeProfileSearchResults(cachedPage.tweets, localMatches, tab)
            _uiState.update {
                it.copy(
                    searchResults = merged,
                    searchNextCursor = cachedPage.nextCursor,
                    isSearching = false,
                    hasSearchedProfile = true,
                    searchError = null,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    searchResults = localMatches,
                    isSearching = true,
                    hasSearchedProfile = true,
                    searchError = null,
                )
            }
        }

        repository.searchPosts(
            query = scopedQuery,
            tab = tab,
            cursor = null,
            recordHistory = false,
        ).onSuccess { page ->
            val merged = mergeProfileSearchResults(page.tweets, localMatches, tab)
            _uiState.update {
                it.copy(
                    searchResults = merged,
                    searchNextCursor = page.nextCursor,
                    isSearching = false,
                    hasSearchedProfile = true,
                    searchError = null,
                )
            }
        }.onFailure { err ->
            _uiState.update { cur ->
                cur.copy(
                    searchResults = localMatches,
                    searchNextCursor = null,
                    isSearching = false,
                    hasSearchedProfile = true,
                    searchError = if (localMatches.isEmpty()) err.message else null,
                )
            }
        }
    }

    fun loadMoreProfileSearch() {
        val state = _uiState.value
        val cursor = state.searchNextCursor ?: return
        val query = state.searchQuery.trim()
        if (query.isBlank() || state.isSearching || state.isLoadingMoreSearch) return
        val handle = state.user?.handle?.takeIf { it.isNotBlank() } ?: lastLoadedHandle.orEmpty()
        val scopedQuery = buildProfileSearchQuery(handle, query)
        if (scopedQuery.isBlank()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreSearch = true) }
            repository.searchPosts(
                query = scopedQuery,
                tab = state.searchTab,
                cursor = cursor,
                recordHistory = false,
            ).onSuccess { page ->
                val incoming = if (state.searchTab == SearchTab.MEDIA) {
                    page.tweets.filter { it.media.isNotEmpty() }
                } else {
                    page.tweets
                }
                _uiState.update { cur ->
                    cur.copy(
                        searchResults = (cur.searchResults + incoming).distinctBy { it.id },
                        searchNextCursor = page.nextCursor,
                        isLoadingMoreSearch = false,
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingMoreSearch = false) }
            }
        }
    }

    private fun mergeProfileSearchResults(
        remote: List<Tweet>,
        local: List<Tweet>,
        tab: SearchTab,
    ): List<Tweet> {
        val filteredRemote = if (tab == SearchTab.MEDIA) remote.filter { it.media.isNotEmpty() } else remote
        return (filteredRemote + local).distinctBy { it.id }
    }

    private fun replaceProfileTweet(updated: Tweet) {
        _uiState.update { cur ->
            cur.copy(
                tweets = cur.tweets.map { if (it.id == updated.id) updated else it },
                articles = cur.articles.map { if (it.id == updated.id) updated else it },
                searchResults = cur.searchResults.map { if (it.id == updated.id) updated else it },
            )
        }
    }

    companion object {
        private const val PROFILE_SEARCH_DEBOUNCE_MS = 300L
        private const val PROFILE_MIN_AUTO_SEARCH_LEN = 2

        fun factory(repository: XRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ProfileViewModel(repository) as T
        }
    }
}
