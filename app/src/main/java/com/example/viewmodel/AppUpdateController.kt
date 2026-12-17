package com.example.viewmodel

import com.example.data.repository.AppUpdateRepository
import com.example.model.AppUpdateStatus
import com.example.model.AppUpdateUiState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates throttled and user-initiated GitHub release update checks and changelog banner state.
 */
class AppUpdateController(
    private val scope: CoroutineScope,
    private val repository: AppUpdateRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val _state = MutableStateFlow(repository.loadInitialState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    private var checkJob: Job? = null

    fun checkForUpdates(force: Boolean = false) {
        if (!force && !repository.shouldRunAutomaticCheck()) {
            return
        }
        if (checkJob?.isActive == true && !force) {
            return
        }
        checkJob?.cancel()
        checkJob = scope.launch(ioDispatcher) {
            if (force) {
                _state.update { it.copy(status = AppUpdateStatus.Checking) }
            }
            val updated = repository.checkForUpdates(force = force)
            _state.update { current ->
                updated.copy(isChangelogSheetVisible = current.isChangelogSheetVisible)
            }
        }
    }

    fun openChangelog() {
        if (_state.value.availableRelease != null) {
            _state.update { it.copy(isChangelogSheetVisible = true) }
        }
    }

    fun dismissChangelog() {
        _state.update { it.copy(isChangelogSheetVisible = false) }
    }

    fun dismissBannerForCurrentVersion() {
        val tag = _state.value.availableRelease?.tagName ?: return
        repository.dismissBannerForVersion(tag)
        _state.update {
            it.copy(
                dismissedVersionTag = tag,
                isChangelogSheetVisible = false
            )
        }
    }
}
