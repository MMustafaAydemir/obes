package com.obes.app.data.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.obes.app.MainActivity
import com.obes.app.data.local.StudentDataDao
import com.obes.app.data.profile.LocalPreferencesStore
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.ExamCalendar
import com.obes.app.domain.profile.ExamReminder
import com.obes.app.domain.profile.LocalPreferences
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json

internal const val OPEN_EXAMS = "com.obes.app.OPEN_EXAMS"
internal const val EXAM_CHANNEL = "obes.exam-reminders"
private const val EXAM_AT = "examAt"
private const val LEAD = "lead"

internal fun ExamCalendar.startTimes() = exams.mapNotNull { it.startsAt(zone) }.toSet()

internal data class ReminderPlan(val slot: AccountSlot, val at: Long, val minutes: Int) {
    val due get() = at - minutes * 60_000L
    val name get() = "$slot.$at.$minutes"

    fun valid(settings: LocalPreferences, calendar: ExamCalendar?, now: Long): Boolean =
        settings.demoProfile == null && settings.account(slot) != null &&
            settings.reminder(slot).minutes == minutes && now in due until at &&
            calendar != null && at in calendar.startTimes()
}

internal class ExamReminderSchedule @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: LocalPreferencesStore,
    private val dao: StudentDataDao,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun observe(slot: AccountSlot) {
        store.data.map { it.account(slot) to it.reminder(slot) }.distinctUntilChanged()
            .flatMapLatest { (account, reminder) ->
                if (account == null || reminder == ExamReminder.OFF) flowOf(emptySet())
                else dao.observeAccount(account.localId).map { row ->
                    val calendar = row?.examCalendarJson?.let { Json.decodeFromString<ExamCalendar>(it) }
                    calendar?.takeIf { it.departmentId != null }?.startTimes().orEmpty().mapTo(mutableSetOf()) { ReminderPlan(slot, it, reminder.minutes) }
                }
            }.distinctUntilChanged()
            .catch { if (it !is IOException) throw it }
            .collect { plans -> reconcileExamWork(WorkManager.getInstance(context), "obes.exam.$slot", plans) }
    }
}

// Called on Dispatchers.IO. Work already due may be waiting for Android to wake the device.
internal fun reconcileExamWork(manager: WorkManager, tag: String, plans: Set<ReminderPlan>) {
    val names = plans.mapTo(hashSetOf()) { "$tag.${it.name}" }
    for (work in manager.getWorkInfosByTag(tag).get()) {
        if (!work.state.isFinished && work.tags.none(names::contains)) manager.cancelWorkById(work.id)
    }
    val now = System.currentTimeMillis()
    for (plan in plans) {
        if (plan.due <= now) continue
        val name = "$tag.${plan.name}"
        val request = OneTimeWorkRequestBuilder<ExamReminderWorker>()
            .setInitialDelay(plan.due - now, TimeUnit.MILLISECONDS)
            .addTag(tag).addTag(name)
            .setInputData(workDataOf(ACCOUNT_SLOT to plan.slot.name, EXAM_AT to plan.at, LEAD to plan.minutes))
            .build()
        manager.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
    }
}

@HiltWorker
internal class ExamReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val store: LocalPreferencesStore,
    private val dao: StudentDataDao,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val slot = AccountSlot.entries.find { it.name == inputData.getString(ACCOUNT_SLOT) } ?: return Result.success()
        val plan = ReminderPlan(slot, inputData.getLong(EXAM_AT, 0), inputData.getInt(LEAD, 0))
        val settings = try { store.data.first() } catch (_: IOException) { return Result.retry() }
        val account = settings.account(slot) ?: return Result.success()
        val json = dao.readAccount(account.localId)?.examCalendarJson ?: return Result.success()
        val calendar = Json.decodeFromString<ExamCalendar>(json)
        if (calendar.departmentId == null || !plan.valid(settings, calendar, System.currentTimeMillis())) return Result.success()
        val context = applicationContext
        if (!notificationsAllowed(context, EXAM_CHANNEL)) return Result.success()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(EXAM_CHANNEL, "Sınav hatırlatıcıları",
            NotificationManager.IMPORTANCE_DEFAULT).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
        val intent = Intent(context, MainActivity::class.java).setAction(OPEN_EXAMS)
            .putExtra(ACCOUNT_SLOT, slot.name).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val id = 100 + slot.ordinal
        val pending = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE)
        val date = Instant.ofEpochMilli(plan.at).atZone(calendar.zone)
        val message = NotificationCompat.Builder(context, EXAM_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Yaklaşan sınav")
            .setContentText("Sınavınız ${date.dayOfMonth}.${date.monthValue} günü saat ${date.toLocalTime()}.")
            .setContentIntent(pending).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        try {
            manager.notify(plan.name, id, message)
        } catch (_: SecurityException) {
            // Notification permission was revoked during delivery.
        }
        return Result.success()
    }
}
