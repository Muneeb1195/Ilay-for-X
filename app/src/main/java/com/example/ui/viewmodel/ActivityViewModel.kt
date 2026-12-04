package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AccountEntity
import com.example.data.repository.XRepository
import com.example.domain.model.NotificationItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ActivityUiState(
    val mentionsOnly: Boolean = false,
    val items: List<NotificationItem> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

class ActivityViewModel(private val repository: XRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(ActivityUiState())
    val uiState: StateFlow<ActivityUiState> = _uiState.asStateFlow()

    val activeAccount: StateFlow<AccountEntity?> = repository.activeAccountFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private var lastLoadedAccountId: String? = "__NONE__"
    private var refreshJob: Job? = null

    fun ensureLoaded() {
        val currentId = activeAccount.value?.userId
        if (lastLoadedAccountId != currentId || (_uiState.value.items.isEmpty() && !_uiState.value.isLoading)) {
            lastLoadedAccountId = currentId
            refresh()
        }
    }

    fun setFilter(mentionsOnly: Boolean) {
        if (_uiState.value.mentionsOnly == mentionsOnly && _uiState.value.items.isNotEmpty()) return
        _uiState.update { it.copy(mentionsOnly = mentionsOnly) }
        refresh(forceRefresh = false)
    }

    fun refresh(forceRefresh: Boolean = false) {
        val targetMentionsOnly = _uiState.value.mentionsOnly
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = it.items.isEmpty() || forceRefresh, errorMessage = null) }
            repository.fetchNotifications(targetMentionsOnly, forceRefresh = forceRefresh)
                .onSuccess { list ->
                    if (_uiState.value.mentionsOnly == targetMentionsOnly) {
                        _uiState.update { it.copy(items = list, isLoading = false) }
                    }
                }
                .onFailure { err ->
                    if (_uiState.value.mentionsOnly == targetMentionsOnly) {
                        _uiState.update { it.copy(isLoading = false, errorMessage = err.message) }
                    }
                }
        }
    }

    companion object {
        fun factory(repository: XRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ActivityViewModel(repository) as T
        }
    }
}
