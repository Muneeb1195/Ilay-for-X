package com.example.ui.viewmodel

import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.DraftTweetEntity
import com.example.data.repository.XRepository
import com.example.domain.model.Tweet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ComposerUiState(
    val text: String = "",
    val replyToTweetId: String? = null,
    val replyToHandle: String? = null,
    val quoteTweetId: String? = null,
    val quoteTweetAuthor: String? = null,
    val quoteTweetSnippet: String? = null,
    val selectedMediaUris: List<Uri> = emptyList(),
    val isPosting: Boolean = false,
    val errorMessage: String? = null,
)

class ComposerViewModel(private val repository: XRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(ComposerUiState())
    val uiState: StateFlow<ComposerUiState> = _uiState.asStateFlow()

    val drafts: StateFlow<List<DraftTweetEntity>> = repository.draftsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun configure(
        replyToId: String? = null,
        replyToHandle: String? = null,
        quoteId: String? = null,
        quoteAuthor: String? = null,
        quoteSnippet: String? = null,
        prefillText: String? = null,
    ) {
        _uiState.update {
            it.copy(
                text = if (!prefillText.isNullOrBlank() && it.text.isBlank()) prefillText else it.text,
                replyToTweetId = replyToId,
                replyToHandle = replyToHandle,
                quoteTweetId = quoteId,
                quoteTweetAuthor = quoteAuthor,
                quoteTweetSnippet = quoteSnippet,
                errorMessage = null,
            )
        }
    }

    fun updateText(value: String) {
        _uiState.update { it.copy(text = value, errorMessage = null) }
    }

    fun addMediaUris(uris: List<Uri>) {
        _uiState.update { cur ->
            cur.copy(selectedMediaUris = (cur.selectedMediaUris + uris).distinct().take(4))
        }
    }

    fun removeMediaUri(uri: Uri) {
        _uiState.update { cur ->
            cur.copy(selectedMediaUris = cur.selectedMediaUris.filterNot { it == uri })
        }
    }

    fun loadDraft(draft: DraftTweetEntity) {
        _uiState.update {
            it.copy(
                text = draft.text,
                replyToTweetId = draft.replyToTweetId,
                replyToHandle = draft.replyToHandle,
                quoteTweetId = draft.quoteTweetId,
                selectedMediaUris = draft.mediaUrisCsv.split(",")
                    .filter { s -> s.isNotBlank() }
                    .mapNotNull { s -> runCatching { s.toUri() }.getOrNull() },
            )
        }
    }

    fun saveDraft(onSaved: () -> Unit) {
        val state = _uiState.value
        if (state.text.isBlank() && state.selectedMediaUris.isEmpty()) return
        viewModelScope.launch {
            repository.saveDraft(
                DraftTweetEntity(
                    text = state.text,
                    replyToTweetId = state.replyToTweetId,
                    replyToHandle = state.replyToHandle,
                    quoteTweetId = state.quoteTweetId,
                    quoteTweetUrl = state.quoteTweetId?.let { "https://x.com/${state.quoteTweetAuthor ?: "i"}/status/$it" },
                    mediaUrisCsv = state.selectedMediaUris.joinToString(",") { it.toString() },
                )
            )
            onSaved()
        }
    }

    fun deleteDraft(id: Long) {
        viewModelScope.launch { repository.deleteDraft(id) }
    }

    fun publish(onPublished: (Tweet?) -> Unit) {
        val state = _uiState.value
        if (state.text.isBlank() && state.selectedMediaUris.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Write a post or attach an image first.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isPosting = true, errorMessage = null) }
            val quoteUrl = state.quoteTweetId?.let {
                "https://x.com/${state.quoteTweetAuthor?.removePrefix("@") ?: "i"}/status/$it"
            }
            repository.publishTweet(
                text = state.text.trim(),
                replyToTweetId = state.replyToTweetId,
                replyToHandle = state.replyToHandle,
                quoteTweetUrl = quoteUrl,
                mediaUris = state.selectedMediaUris,
            ).onSuccess { created ->
                _uiState.value = ComposerUiState()
                onPublished(created)
            }.onFailure { err ->
                _uiState.update { it.copy(isPosting = false, errorMessage = err.message ?: "Failed to publish post") }
            }
        }
    }

    companion object {
        fun factory(repository: XRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ComposerViewModel(repository) as T
        }
    }
}
