package com.obes.app

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.obes.app.data.background.GradeSyncSchedule
import com.obes.app.data.background.ExamReminderSchedule
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.data.profile.LocalPreferencesStore
import dagger.hilt.android.HiltAndroidApp
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@HiltAndroidApp
class ObesApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var preferences: LocalPreferencesStore
    @Inject lateinit var gradeSchedule: GradeSyncSchedule
    @Inject internal lateinit var examSchedule: ExamReminderSchedule

    override fun onCreate() {
        super.onCreate()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        for (slot in AccountSlot.entries) scope.launch { examSchedule.observe(slot) }
        scope.launch {
            preferences.data.map { it.gradeCheckInterval }
                .distinctUntilChanged()
                .catch { if (it !is IOException) throw it }
                .collect(gradeSchedule::update)
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(Log.ASSERT)
            .build()
}
