package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.BookmarkEntity
import com.example.data.repository.XRepository
import com.example.domain.model.Tweet
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

class BookmarksViewModel(private val repository: XRepository) : ViewModel() {
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private val delegate = BookmarkCollectionDelegate(
        repository = repository,
        scope = viewModelScope,
        emitEvent = { _events.tryEmit(it) },
    )

    val searchQuery: StateFlow<String> = delegate.searchQuery
    val selectedFolder: StateFlow<String?> = delegate.selectedFolder
    val isSyncing: StateFlow<Boolean> = delegate.isSyncing
    val isLoadingMore: StateFlow<Boolean> = delegate.isLoadingMore
    val hasMoreRemote: StateFlow<Boolean> = delegate.hasMoreRemote
    val totalBookmarkCount: StateFlow<Int> = delegate.totalCount
    val folders: StateFlow<List<Pair<String, Int>>> = delegate.folders
    val bookmarks: StateFlow<List<Pair<BookmarkEntity, Tweet>>> = delegate.bookmarks

    fun updateSearch(q: String) = delegate.updateSearch(q)

    fun selectFolder(folder: String?) = delegate.selectFolder(folder)

    fun moveToFolder(tweetId: String, folderTag: String) = delegate.moveToFolder(tweetId, folderTag)

    fun ensureInitialSync(isSignedIn: Boolean) = delegate.ensureInitialSync(isSignedIn)

    fun syncFromX() = delegate.syncFromX(
        successMessage = { count -> "Synced $count newest bookmarks from X" },
        failureFallback = "Sync requires X sign-in",
    )

    fun loadMoreBookmarks() = delegate.loadMoreBookmarks()

    fun removeBookmark(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleBookmark(tweet)
            _events.tryEmit("Removed from Bookmarks")
        }
    }

    fun toggleLike(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleLike(tweet)
                .onFailure { err -> _events.tryEmit(err.message ?: "Sign in to like posts") }
        }
    }

    fun toggleRepost(tweet: Tweet) {
        viewModelScope.launch {
            repository.toggleRepost(tweet)
                .onFailure { err -> _events.tryEmit(err.message ?: "Sign in to repost") }
        }
    }

    companion object {
        fun factory(repository: XRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = BookmarksViewModel(repository) as T
        }
    }
}
