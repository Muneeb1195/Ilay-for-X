package com.example.ui.viewmodel

import com.example.data.local.BookmarkEntity
import com.example.data.repository.XRepository
import com.example.domain.model.Tweet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal fun computeBookmarkFolders(items: List<Pair<BookmarkEntity, Tweet>>): List<Pair<String, Int>> {
    if (items.isEmpty()) return emptyList()
    val counts = LinkedHashMap<String, Int>()
    for ((entity, _) in items) {
        val tag = entity.folderTag.trim().ifBlank { "Saved" }
        counts[tag] = (counts[tag] ?: 0) + 1
    }
    return counts.entries
        .sortedWith(
            compareBy<Map.Entry<String, Int>>(
                {
                    when (it.key) {
                        "Synced from X" -> 0
                        "Saved" -> 1
                        else -> 2
                    }
                },
                { it.key.lowercase() }
            )
        )
        .map { it.key to it.value }
}

/**
 * Shared state holder for searching, folder filtering, syncing, and paginating saved bookmarks.
 * Used by both [BookmarksViewModel] and [ProfileViewModel].
 */
internal class BookmarkCollectionDelegate(
    private val repository: XRepository,
    private val scope: CoroutineScope,
    private val emitEvent: (String) -> Unit,
) {
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFolder = MutableStateFlow<String?>(null)
    val selectedFolder: StateFlow<String?> = _selectedFolder.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _isLoadingMore = MutableStateFlow(false)
    val isLoadingMore: StateFlow<Boolean> = _isLoadingMore.asStateFlow()

    private val _hasMoreRemote = MutableStateFlow(true)
    val hasMoreRemote: StateFlow<Boolean> = _hasMoreRemote.asStateFlow()

    var hasAutoSynced: Boolean = false
        private set

    private val allBookmarksFlow = repository.observeBookmarks("")

    val totalCount: StateFlow<Int> = combine(allBookmarksFlow, _searchQuery) { all, _ -> all.size }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), 0)

    val folders: StateFlow<List<Pair<String, Int>>> = combine(allBookmarksFlow, _selectedFolder) { all, _ ->
        computeBookmarkFolders(all)
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val bookmarks: StateFlow<List<Pair<BookmarkEntity, Tweet>>> = combine(
        _searchQuery.flatMapLatest { query -> repository.observeBookmarks(query) },
        _selectedFolder,
    ) { items, folder ->
        val filtered = if (folder.isNullOrBlank()) {
            items
        } else {
            items.filter { it.first.folderTag.equals(folder, ignoreCase = true) }
        }
        filtered.sortedWith(
            compareByDescending<Pair<BookmarkEntity, Tweet>> { it.first.savedAtEpochMs }
                .thenByDescending { it.first.tweetId }
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        scope.launch {
            _hasMoreRemote.value = repository.refreshBookmarkPaginationState()
        }
    }

    fun updateSearch(query: String) {
        _searchQuery.value = query
    }

    fun selectFolder(folder: String?) {
        _selectedFolder.value = folder?.takeIf { it.isNotBlank() }
    }

    fun moveToFolder(tweetId: String, folderTag: String) {
        val clean = folderTag.trim().ifBlank { "Saved" }
        scope.launch {
            repository.updateBookmarkFolder(tweetId, clean)
            emitEvent("Moved to $clean")
        }
    }

    fun ensureInitialSync(isSignedIn: Boolean) {
        if (!isSignedIn || hasAutoSynced || _isSyncing.value) return
        hasAutoSynced = true
        scope.launch {
            _isSyncing.value = true
            repository.syncRemoteBookmarks(loadMore = false)
                .onSuccess { page -> _hasMoreRemote.value = page.hasMore }
            _isSyncing.value = false
        }
    }

    fun syncFromX(
        successMessage: (Int) -> String,
        failureFallback: String,
    ) {
        if (_isSyncing.value) return
        hasAutoSynced = true
        scope.launch {
            syncNowSuspend(successMessage = successMessage, failureFallback = failureFallback)
        }
    }

    suspend fun syncNowSuspend(
        successMessage: ((Int) -> String)?,
        failureFallback: String,
    ) {
        _isSyncing.value = true
        repository.syncRemoteBookmarks(loadMore = false)
            .onSuccess { page ->
                _hasMoreRemote.value = page.hasMore
                if (successMessage != null) {
                    emitEvent(successMessage(page.syncedCount))
                }
            }
            .onFailure { err ->
                emitEvent(err.message ?: failureFallback)
            }
        _isSyncing.value = false
    }

    fun loadMoreBookmarks() {
        if (_isSyncing.value || _isLoadingMore.value || !_hasMoreRemote.value) return
        scope.launch {
            _isLoadingMore.value = true
            repository.refreshBookmarkPaginationState()
            val result = if (repository.hasMoreRemoteBookmarks()) {
                repository.syncRemoteBookmarks(loadMore = true)
            } else {
                // Establish initial cursor first, then fetch page 2 if available
                val firstPage = repository.syncRemoteBookmarks(loadMore = false)
                if (firstPage.isSuccess && repository.hasMoreRemoteBookmarks()) {
                    repository.syncRemoteBookmarks(loadMore = true)
                } else {
                    firstPage
                }
            }
            result.onSuccess { page ->
                _hasMoreRemote.value = page.hasMore
            }.onFailure { err ->
                emitEvent(err.message ?: "Unable to load older bookmarks")
            }
            _isLoadingMore.value = false
        }
    }
}
