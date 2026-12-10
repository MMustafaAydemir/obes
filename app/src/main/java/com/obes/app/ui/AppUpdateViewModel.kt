package com.obes.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.obes.app.data.update.AppUpdate
import com.obes.app.data.update.AppUpdateError
import com.obes.app.data.update.AppUpdateException
import com.obes.app.data.update.GitHubAppUpdates
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

internal sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data object Checking : AppUpdateState
    data object Current : AppUpdateState
    data class Available(val update: AppUpdate) : AppUpdateState
    data object Downloading : AppUpdateState
    data class Ready(val apk: File) : AppUpdateState
    data class Failed(val reason: AppUpdateError) : AppUpdateState
}

@HiltViewModel
internal class AppUpdateViewModel @Inject constructor(private val updates: GitHubAppUpdates) : ViewModel() {
    private val mutableState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state = mutableState.asStateFlow()

    fun check() {
        when (mutableState.value) {
            AppUpdateState.Checking, AppUpdateState.Downloading, is AppUpdateState.Available -> return
            else -> Unit
        }
        mutableState.value = AppUpdateState.Checking
        viewModelScope.launch {
            mutableState.value = try {
                updates.check()?.let(AppUpdateState::Available) ?: AppUpdateState.Current
            } catch (failure: AppUpdateException) {
                AppUpdateState.Failed(failure.reason)
            } catch (_: IOException) {
                AppUpdateState.Failed(AppUpdateError.RELEASE_UNAVAILABLE)
            } catch (_: SerializationException) {
                AppUpdateState.Failed(AppUpdateError.INVALID_RELEASE)
            }
        }
    }

    fun dismiss() {
        if (mutableState.value is AppUpdateState.Available) mutableState.value = AppUpdateState.Idle
    }

    fun download() {
        val available = mutableState.value as? AppUpdateState.Available ?: return
        mutableState.value = AppUpdateState.Downloading
        viewModelScope.launch {
            mutableState.value = try {
                AppUpdateState.Ready(updates.download(available.update))
            } catch (failure: AppUpdateException) {
                AppUpdateState.Failed(failure.reason)
            } catch (_: IOException) {
                AppUpdateState.Failed(AppUpdateError.DOWNLOAD_FAILED)
            }
        }
    }
}
