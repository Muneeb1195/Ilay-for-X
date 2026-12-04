package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.remote.NitterVerificationRequest
import com.example.data.remote.findNitterChallengeException
import com.example.data.remote.toVerificationRequest
import com.example.data.repository.XRepository
import com.example.domain.model.ThreadConversation
import com.example.domain.model.Tweet
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ThreadTab(val label: String) {
    REPLIES("Replies"),
    QUOTES("Quotes"),
}

data class ThreadUiState(
    val conversation: ThreadConversation? = null,
    val selectedTab: ThreadTab = ThreadTab.REPLIES,
    val quotes: List<Tweet> = emptyList(),
    val quotesCursor: String? = null,
    val isLoading: Boolean = true,
    val isLoadingReplies: Boolean = false,
    val isLoadingQuotes: Boolean = false,
    val isLoadingMoreQuotes: Boolean = false,
    val quotesLoadedOnce: Boolean = false,
    val quotesError: String? = null,
    val errorMessage: String? = null,
    val challengeRequest: NitterVerificationRequest? = null,
)

class ThreadViewModel(private val repository: XRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(ThreadUiState())
    val uiState: StateFlow<ThreadUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var loadJob: Job? = null
    private var quotesJob: Job? = null
    private var lastTweetId: String = ""
    private var lastAuthorHandle: String = ""

    init {
        viewModelScope.launch {
            repository.pollUpdates.collect { update ->
                _uiState.update { cur ->
                    val conv = cur.conversation
                    val convChanged = conv != null && (
                        conv.focalTweet.matchesTweetOrQuote(update.tweetId) ||
                            conv.ancestors.any { it.matchesTweetOrQuote(update.tweetId) } ||
                            conv.replies.any { it.matchesTweetOrQuote(update.tweetId) }
                        )
                    val quotesChanged = cur.quotes.any { it.matchesTweetOrQuote(update.tweetId) }
                    if (!convChanged && !quotesChanged) {
                        cur
                    } else {
                        cur.copy(
                            conversation = conv?.copy(
                                ancestors = conv.ancestors.map { it.withUpdatedPoll(update.tweetId, update.poll) },
                                focalTweet = conv.focalTweet.withUpdatedPoll(update.tweetId, update.poll),
                                replies = conv.replies.map { it.withUpdatedPoll(update.tweetId, update.poll) },
                            ),
                            quotes = cur.quotes.map { it.withUpdatedPoll(update.tweetId, update.poll) },
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            repository.nitterVerificationCoordinator.verifiedHostEvents.collect {
                if (_uiState.value.challengeRequest != null && lastTweetId.isNotBlank()) {
                    load(lastTweetId, lastAuthorHandle, forceRefresh = true)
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

    fun retry() {
        if (lastTweetId.isNotBlank()) {
            load(lastTweetId, lastAuthorHandle, forceRefresh = true)
        }
    }

    fun load(tweetId: String, authorHandle: String = "", forceRefresh: Boolean = false) {
        lastTweetId = tweetId
        lastAuthorHandle = authorHandle
        quotesJob?.cancel()
        loadJob?.cancel()

        // Synchronous instant check so frame 0 renders the focal tweet with zero loading flash
        val cachedConv = repository.peekCachedThread(tweetId)
        val seededTweet = repository.peekSeededThreadTweet(tweetId)

        if (cachedConv != null) {
            _uiState.update {
                it.copy(
                    conversation = cachedConv,
                    isLoading = false,
                    isLoadingReplies = false,
                    errorMessage = null,
                    selectedTab = ThreadTab.REPLIES,
                    quotes = emptyList(),
                    quotesCursor = null,
                    quotesLoadedOnce = false,
                    quotesError = null,
                )
            }
            return
        }

        val initialConversation = seededTweet?.let {
            ThreadConversation(ancestors = emptyList(), focalTweet = it, replies = emptyList())
        }
        _uiState.update {
            it.copy(
                conversation = initialConversation,
                isLoading = initialConversation == null,
                isLoadingReplies = initialConversation != null,
                errorMessage = null,
                selectedTab = ThreadTab.REPLIES,
                quotes = emptyList(),
                quotesCursor = null,
                quotesLoadedOnce = false,
                quotesError = null,
            )
        }

        loadJob = viewModelScope.launch {
            if (initialConversation == null) {
                val localTweet = repository.findCachedTweet(tweetId)
                if (localTweet != null) {
                    _uiState.update {
                        it.copy(
                            conversation = ThreadConversation(
                                ancestors = emptyList(),
                                focalTweet = localTweet,
                                replies = emptyList(),
                            ),
                            isLoading = false,
                            isLoadingReplies = true,
                        )
                    }
                }
            }

            repository.loadThread(tweetId, authorHandle, forceRefresh = forceRefresh)
                .onSuccess { conv ->
                    _uiState.update { cur ->
                        val existingFocal = cur.conversation?.focalTweet
                        // Preserve any local state (e.g. optimistic vote/bookmark) if server returns sparser node
                        val mergedFocal = if (existingFocal != null && existingFocal.id == conv.focalTweet.id) {
                            conv.focalTweet.copy(
                                poll = conv.focalTweet.poll ?: existingFocal.poll,
                                quotedTweet = conv.focalTweet.quotedTweet ?: existingFocal.quotedTweet,
                            )
                        } else {
                            conv.focalTweet
                        }
                        cur.copy(
                            conversation = conv.copy(focalTweet = mergedFocal),
                            isLoading = false,
                            isLoadingReplies = false,
                            errorMessage = null,
                            challengeRequest = null,
                        )
                    }
                }
                .onFailure { err ->
                    val challengeReq = err.findNitterChallengeException()?.toVerificationRequest()
                    _uiState.update { cur ->
                        // Keep seeded focal tweet visible if reply fetch fails instead of blanking the screen
                        cur.copy(
                            isLoading = false,
                            isLoadingReplies = false,
                            errorMessage = if (cur.conversation == null) {
                                err.message ?: "Unable to load thread"
                            } else null,
                            challengeRequest = challengeReq,
                        )
                    }
                }
        }
    }

    fun selectTab(tab: ThreadTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == ThreadTab.QUOTES && !_uiState.value.quotesLoadedOnce && !_uiState.value.isLoadingQuotes) {
            loadQuotes(reset = true)
        }
    }

    fun loadQuotes(reset: Boolean = true) {
        val focalId = _uiState.value.conversation?.focalTweet?.id ?: return
        if (_uiState.value.isLoadingQuotes || _uiState.value.isLoadingMoreQuotes) return
        val cursor = if (reset) null else _uiState.value.quotesCursor
        if (!reset && cursor == null) return

        quotesJob?.cancel()
        quotesJob = viewModelScope.launch {
            _uiState.update {
                if (reset) it.copy(isLoadingQuotes = true, quotesError = null)
                else it.copy(isLoadingMoreQuotes = true, quotesError = null)
            }
            repository.loadTweetQuotes(focalId, cursor = cursor)
                .onSuccess { page ->
                    _uiState.update { cur ->
                        val merged = if (reset) page.tweets else (cur.quotes + page.tweets).distinctBy { it.id }
                        cur.copy(
                            quotes = merged,
                            quotesCursor = page.nextCursor,
                            isLoadingQuotes = false,
                            isLoadingMoreQuotes = false,
                            quotesLoadedOnce = true,
                            quotesError = null,
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingQuotes = false,
                            isLoadingMoreQuotes = false,
                            quotesLoadedOnce = true,
                            quotesError = err.message ?: "Unable to load quote posts",
                        )
                    }
                }
        }
    }

    fun loadMoreQuotes() = loadQuotes(reset = false)

    fun toggleLike(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleLike(tweet)
                .onSuccess { updateTweetInConversation(it) }
                .onFailure { _events.tryEmit(it.message ?: "Sign in to like") }
        }
    }

    fun toggleRepost(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleRepost(tweet)
                .onSuccess { updateTweetInConversation(it) }
                .onFailure { _events.tryEmit(it.message ?: "Sign in to repost") }
        }
    }

    fun toggleBookmark(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleBookmark(tweet).onSuccess {
                updateTweetInConversation(it)
                _events.tryEmit(if (it.viewerState.isBookmarked) "Bookmarked" else "Bookmark removed")
            }
        }
    }

    private fun updateTweetInConversation(updated: Tweet) {
        _uiState.update { cur ->
            val conv = cur.conversation
            cur.copy(
                conversation = conv?.copy(
                    ancestors = conv.ancestors.map { if (it.id == updated.id) updated else it },
                    focalTweet = if (conv.focalTweet.id == updated.id) updated else conv.focalTweet,
                    replies = conv.replies.map { if (it.id == updated.id) updated else it },
                ),
                quotes = cur.quotes.map { if (it.id == updated.id) updated else it },
            )
        }
    }

    companion object {
        fun factory(repository: XRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ThreadViewModel(repository) as T
        }
    }
}
