package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.RecentSearchEntity
import com.example.data.remote.NitterVerificationRequest
import com.example.data.remote.findNitterChallengeException
import com.example.data.remote.toVerificationRequest
import com.example.data.repository.XRepository
import com.example.domain.model.SearchTab
import com.example.domain.model.TrendItem
import com.example.domain.model.TrendsResult
import com.example.domain.model.Tweet
import com.example.domain.model.XUser
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExploreUiState(
    val query: String = "",
    val activeTab: SearchTab = SearchTab.TOP,
    val trends: List<TrendItem> = emptyList(),
    val trendsSource: String = "",
    val trendsUpdatedAtEpochMs: Long = 0L,
    val trendsError: String? = null,
    val relatedHashtags: List<String> = emptyList(),
    val relatedTopics: List<String> = emptyList(),
    val tweetResults: List<Tweet> = emptyList(),
    val peopleResults: List<XUser> = emptyList(),
    val nextCursor: String? = null,
    val sourceInfo: String = "",
    val isLoading: Boolean = false,
    val isUserRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isDebouncing: Boolean = false,
    val hasSearched: Boolean = false,
    val errorMessage: String? = null,
    val challengeRequest: NitterVerificationRequest? = null,
)

@OptIn(FlowPreview::class)
class ExploreViewModel(private val repository: XRepository) : ViewModel() {
    private data class SearchRequest(
        val query: String,
        val tab: SearchTab,
        val explicitSubmitId: Long,
    )

    private val _uiState = MutableStateFlow(ExploreUiState())
    val uiState: StateFlow<ExploreUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    val recentSearches: StateFlow<List<RecentSearchEntity>> = repository.recentSearchesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val queryInputFlow = MutableStateFlow("")
    private val tabInputFlow = MutableStateFlow(SearchTab.TOP)
    private val explicitSubmitFlow = MutableStateFlow(0L)
    private var lastHandledSubmitId = 0L
    private var trendsJob: Job? = null
    private var refreshJob: Job? = null

    init {
        viewModelScope.launch {
            combine(
                queryInputFlow,
                tabInputFlow,
                explicitSubmitFlow,
            ) { rawQuery, tab, submitId ->
                SearchRequest(rawQuery.trim(), tab, submitId)
            }
                .distinctUntilChanged()
                .debounce { req ->
                    val isExplicit = req.explicitSubmitId > lastHandledSubmitId
                    when {
                        req.query.isBlank() -> 0L
                        isExplicit -> 0L
                        else -> SEARCH_DEBOUNCE_MS
                    }
                }
                .collectLatest { req ->
                    val isExplicit = req.explicitSubmitId > lastHandledSubmitId
                    if (isExplicit) {
                        lastHandledSubmitId = req.explicitSubmitId
                    }

                    if (req.query.isBlank()) {
                        _uiState.update {
                            it.copy(
                                isDebouncing = false,
                                isLoading = false,
                                hasSearched = false,
                                relatedHashtags = emptyList(),
                                relatedTopics = emptyList(),
                                tweetResults = emptyList(),
                                peopleResults = emptyList(),
                                nextCursor = null,
                                sourceInfo = "",
                                errorMessage = null,
                            )
                        }
                        return@collectLatest
                    }

                    // Avoid burning network calls on a single typed character unless explicitly submitted
                    if (!isExplicit && req.query.length < MIN_AUTO_SEARCH_LENGTH) {
                        _uiState.update { it.copy(isDebouncing = false) }
                        return@collectLatest
                    }

                    executeSearch(
                        query = req.query,
                        tab = req.tab,
                        recordHistory = isExplicit,
                    )
                }
        }
        viewModelScope.launch {
            repository.pollUpdates.collect { update ->
                _uiState.update { cur ->
                    if (cur.tweetResults.none { it.matchesTweetOrQuote(update.tweetId) }) {
                        cur
                    } else {
                        cur.copy(
                            tweetResults = cur.tweetResults.map { it.withUpdatedPoll(update.tweetId, update.poll) }
                        )
                    }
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

    fun ensureLoaded() {
        val state = _uiState.value
        val now = System.currentTimeMillis()
        val ageMs = now - state.trendsUpdatedAtEpochMs
        val stale = state.trendsUpdatedAtEpochMs <= 0L || ageMs < 0L || ageMs >= TRENDS_STALE_AFTER_MS
        if (state.trends.isEmpty() || stale) {
            loadTrends(forceRefresh = stale && state.trends.isNotEmpty(), userInitiated = false)
        }
    }

    fun loadTrends(forceRefresh: Boolean = false, userInitiated: Boolean = false) {
        trendsJob?.cancel()
        trendsJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUserRefreshing = userInitiated,
                    isLoading = !userInitiated && it.trends.isEmpty() && !it.hasSearched,
                    trendsError = null,
                )
            }
            repository.fetchTrends(forceRefresh)
                .onSuccess { result ->
                    _uiState.update {
                        it.copy(
                            trends = result.items,
                            trendsSource = result.sourceLabel,
                            trendsUpdatedAtEpochMs = result.fetchedAtEpochMs,
                            trendsError = null,
                            isLoading = false,
                            isUserRefreshing = false,
                        )
                    }
                    if (userInitiated) {
                        _events.tryEmit("Trends updated (${result.sourceLabel})")
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            trendsError = err.message ?: "Unable to load live trends",
                            isLoading = false,
                            isUserRefreshing = false,
                        )
                    }
                    if (userInitiated) {
                        _events.tryEmit(err.message ?: "Unable to refresh trends")
                    }
                }
        }
    }

    fun refresh() {
        val state = _uiState.value
        if (state.hasSearched && state.query.trim().isNotBlank()) {
            refreshJob?.cancel()
            refreshJob = viewModelScope.launch {
                executeSearch(
                    query = state.query.trim(),
                    tab = state.activeTab,
                    recordHistory = false,
                    forceRefresh = true,
                    userInitiated = true,
                )
            }
        } else {
            loadTrends(forceRefresh = true, userInitiated = true)
        }
    }

    fun updateQuery(q: String) {
        val trimmed = q.trim()
        _uiState.update {
            it.copy(
                query = q,
                hasSearched = if (trimmed.isBlank()) false else it.hasSearched,
                isDebouncing = trimmed.length >= MIN_AUTO_SEARCH_LENGTH,
                errorMessage = if (trimmed.isBlank()) null else it.errorMessage,
            )
        }
        queryInputFlow.value = q
    }

    fun selectTab(tab: SearchTab) {
        _uiState.update { it.copy(activeTab = tab) }
        tabInputFlow.value = tab
        if (_uiState.value.query.trim().isNotBlank()) {
            explicitSubmitFlow.value += 1L
        }
    }

    fun submitSearch(queryOverride: String? = null, tabOverride: SearchTab? = null) {
        val q = (queryOverride ?: _uiState.value.query).trim()
        val tab = tabOverride ?: _uiState.value.activeTab
        if (q.isBlank()) return
        _uiState.update {
            it.copy(
                query = q,
                activeTab = tab,
                isDebouncing = false,
                hasSearched = true,
                errorMessage = null,
            )
        }
        queryInputFlow.value = q
        tabInputFlow.value = tab
        explicitSubmitFlow.value += 1L
    }

    private suspend fun executeSearch(
        query: String,
        tab: SearchTab,
        recordHistory: Boolean,
        forceRefresh: Boolean = false,
        userInitiated: Boolean = false,
    ) = coroutineScope {
        // Instant zero-spinner render when the exact query/tab is already warm in cache
        val cachedPage = if (!forceRefresh && tab != SearchTab.PEOPLE) repository.peekCachedSearch(query, tab) else null
        val cachedPeople = if (!forceRefresh && tab == SearchTab.PEOPLE) repository.peekCachedPeople(query) else null

        _uiState.update {
            it.copy(
                isDebouncing = false,
                isLoading = !userInitiated && cachedPage == null && cachedPeople == null,
                isUserRefreshing = userInitiated,
                isLoadingMore = false,
                hasSearched = true,
                tweetResults = if (cachedPage != null) {
                    if (tab == SearchTab.MEDIA) cachedPage.tweets.filter { t -> t.media.isNotEmpty() } else cachedPage.tweets
                } else it.tweetResults,
                peopleResults = cachedPeople ?: it.peopleResults,
                sourceInfo = cachedPage?.sourceInfo ?: it.sourceInfo,
                errorMessage = null,
            )
        }

        // Launch universal typeahead concurrently so hashtag & topic chips appear immediately
        val suggestionsDeferred = async {
            repository.searchUniversalSuggestions(query).also { early ->
                if (early.hashtags.isNotEmpty() || early.topics.isNotEmpty()) {
                    _uiState.update { cur ->
                        cur.copy(
                            relatedHashtags = early.hashtags,
                            relatedTopics = early.topics,
                        )
                    }
                }
            }
        }

        if (tab == SearchTab.PEOPLE) {
            val peopleDeferred = async {
                repository.searchPeople(query, recordHistory = recordHistory, forceRefresh = forceRefresh)
            }
            val peopleResult = peopleDeferred.await()
            val suggestions = suggestionsDeferred.await()

            peopleResult
                .onSuccess { people ->
                    _uiState.update {
                        it.copy(
                            peopleResults = people,
                            relatedHashtags = suggestions.hashtags,
                            relatedTopics = suggestions.topics,
                            nextCursor = null,
                            sourceInfo = "X People Search",
                            isLoading = false,
                            isUserRefreshing = false,
                            errorMessage = null,
                            challengeRequest = null,
                        )
                    }
                }
                .onFailure { err ->
                    val challengeReq = err.findNitterChallengeException()?.toVerificationRequest()
                    _uiState.update {
                        it.copy(
                            peopleResults = if (userInitiated) it.peopleResults else emptyList(),
                            relatedHashtags = suggestions.hashtags,
                            relatedTopics = suggestions.topics,
                            nextCursor = null,
                            sourceInfo = if (userInitiated) it.sourceInfo else "",
                            isLoading = false,
                            isUserRefreshing = false,
                            errorMessage = err.message,
                            challengeRequest = challengeReq,
                        )
                    }
                    if (userInitiated) {
                        _events.tryEmit(err.message ?: "Unable to refresh people results")
                    }
                }
        } else {
            val postsDeferred = async {
                repository.searchPosts(
                    query = query,
                    tab = tab,
                    cursor = null,
                    recordHistory = recordHistory,
                    forceRefresh = forceRefresh,
                )
            }
            val postsResult = postsDeferred.await()
            val baseSuggestions = suggestionsDeferred.await()

            postsResult
                .onSuccess { page ->
                    val filtered = if (tab == SearchTab.MEDIA) {
                        page.tweets.filter { it.media.isNotEmpty() }
                    } else {
                        page.tweets
                    }
                    // Pure in-memory hashtag merge (zero extra network/DB call)
                    val mergedSuggestions = repository.mergeTweetHashtags(query, baseSuggestions, filtered)
                    _uiState.update {
                        it.copy(
                            tweetResults = filtered,
                            relatedHashtags = mergedSuggestions.hashtags,
                            relatedTopics = mergedSuggestions.topics,
                            nextCursor = page.nextCursor,
                            sourceInfo = page.sourceInfo,
                            isLoading = false,
                            isUserRefreshing = false,
                            errorMessage = null,
                            challengeRequest = null,
                        )
                    }
                }
                .onFailure { err ->
                    val challengeReq = err.findNitterChallengeException()?.toVerificationRequest()
                    _uiState.update {
                        it.copy(
                            tweetResults = if (userInitiated) it.tweetResults else emptyList(),
                            relatedHashtags = baseSuggestions.hashtags,
                            relatedTopics = baseSuggestions.topics,
                            nextCursor = if (userInitiated) it.nextCursor else null,
                            sourceInfo = if (userInitiated) it.sourceInfo else "",
                            isLoading = false,
                            isUserRefreshing = false,
                            errorMessage = err.message,
                            challengeRequest = challengeReq,
                        )
                    }
                    if (userInitiated) {
                        _events.tryEmit(err.message ?: "Unable to refresh search results")
                    }
                }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        val cursor = state.nextCursor ?: return
        val q = state.query.trim()
        if (q.isBlank() || state.isLoading || state.isLoadingMore || state.activeTab == SearchTab.PEOPLE) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            repository.searchPosts(q, state.activeTab, cursor = cursor, recordHistory = false)
                .onSuccess { page ->
                    val incoming = if (state.activeTab == SearchTab.MEDIA) {
                        page.tweets.filter { it.media.isNotEmpty() }
                    } else {
                        page.tweets
                    }
                    _uiState.update { cur ->
                        cur.copy(
                            tweetResults = (cur.tweetResults + incoming).distinctBy { it.id },
                            nextCursor = page.nextCursor,
                            isLoadingMore = false,
                        )
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoadingMore = false) }
                }
        }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch { repository.deleteRecentSearch(query) }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { repository.clearRecentSearches() }
    }

    fun toggleLike(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleLike(tweet)
                .onSuccess(::replaceTweet)
                .onFailure { err -> _events.tryEmit(err.message ?: "Sign in to like posts") }
        }
    }

    fun toggleRepost(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleRepost(tweet)
                .onSuccess(::replaceTweet)
                .onFailure { err -> _events.tryEmit(err.message ?: "Sign in to repost") }
        }
    }

    fun toggleBookmark(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleBookmark(tweet)
                .onSuccess { updated ->
                    replaceTweet(updated)
                    _events.tryEmit(
                        if (updated.viewerState.isBookmarked) "Saved to Bookmarks" else "Removed from Bookmarks"
                    )
                }
                .onFailure { err -> _events.tryEmit(err.message ?: "Unable to update bookmark") }
        }
    }

    private fun replaceTweet(updated: Tweet) {
        _uiState.update { cur ->
            cur.copy(tweetResults = cur.tweetResults.map { if (it.id == updated.id) updated else it })
        }
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 250L
        private const val MIN_AUTO_SEARCH_LENGTH = 2
        private const val TRENDS_STALE_AFTER_MS = TrendsResult.MAX_CACHE_AGE_MS

        fun factory(repository: XRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ExploreViewModel(repository) as T
        }
    }
}
