package com.obes.app.data.background

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.obes.app.MainActivity
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.AcademicSnapshot
import com.obes.app.domain.academic.GradeChange
import com.obes.app.domain.academic.PublishedExam
import java.math.BigDecimal
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

internal const val ACCOUNT_SLOT = "com.obes.app.ACCOUNT_SLOT"
internal const val OPEN_GRADES = "com.obes.app.OPEN_GRADES"

internal fun gradeNotificationsAllowed(context: Context): Boolean =
    notificationsAllowed(context, GRADE_CHANNEL)

internal class GradeNotifications @Inject constructor(@ApplicationContext private val context: Context) {
    fun canNotifyGrades(): Boolean = gradeNotificationsAllowed(context)

    fun gradesUpdated(slot: AccountSlot, notices: List<GradeNotice>) {
        if (notices.isEmpty()) return
        val channel = GRADE_CHANNEL
        val single = notices.singleOrNull()
        val title = single?.title ?: "${notices.size} not güncellemesi"
        val message = single?.message ?: notices.first().line
        val expanded = single?.message ?: notices.joinToString("\n") { it.line }
        if (!notificationsAllowed(context, channel)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel, "Yeni Not Bildirimleri", NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        val intent = Intent(context, MainActivity::class.java)
            .setAction(OPEN_GRADES)
            .putExtra(ACCOUNT_SLOT, slot.name)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val slotNotificationId = 1 + slot.ordinal * 2
        val destination = PendingIntent.getActivity(context, slotNotificationId, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(destination)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(slotNotificationId, notification)
        } catch (_: SecurityException) {
            // Notification permission can be revoked between the check and delivery.
        }
    }
}

internal class GradeNotice(val title: String, val message: String) {
    val line get() = "$title · $message"
}

private fun Double.gradeText() = BigDecimal.valueOf(this).stripTrailingZeros().toPlainString().replace('.', ',')

// Compare exam scores after the statistics pass. A newly cached average alone is not a new grade.
internal fun gradeNotices(
    before: AcademicSnapshot, after: AcademicSnapshot, changes: List<GradeChange>,
): List<GradeNotice> = buildList {
    val prior = before.courses.associateBy { it.id }
    val current = after.courses.associateBy { it.id }
    val changed = changes.associateBy { it.course }
    for (id in current.keys + changed.keys) {
        val course = current[id]
        val name = course?.name?.takeIf { it.isNotBlank() } ?: id.code.ifBlank { "Ders" }
        val change = changed[id]
        val old = prior[id]?.exams.orEmpty().associateBy { it.id }
        val exams = course?.exams.orEmpty().associateBy { it.id }
        val start = size
        fun exam(key: String, label: String, score: Double?, previous: Double?) {
            if (score == null || score == previous) return
            val average = exams[key]?.classAverage
            val action = if (previous == null) "açıklandı" else "güncellendi"
            val message = "Notun ${score.gradeText()}" +
                (average?.let { " · Sınıf ortalaması ${it.gradeText()}" } ?: "")
            add(GradeNotice("$name · $label $action", message))
        }
        if (change != null) {
            exam(PublishedExam.MIDTERM, "Vize", change.after.midterm, change.before?.midterm)
            exam(PublishedExam.FINAL, "Final", change.after.finalExam, change.before?.finalExam)
            exam(PublishedExam.MAKEUP, "Bütünleme", change.after.makeup, change.before?.makeup)
        }
        for ((key, item) in exams) {
            if (key == PublishedExam.MIDTERM || key == PublishedExam.FINAL || key == PublishedExam.MAKEUP) continue
            exam(key, item.label, item.score, old[key]?.score)
        }
        if (change != null && size == start) {
            val details = listOfNotNull(
                change.after.letter?.takeIf { it.isNotBlank() && it != change.before?.letter }?.let { "Harf notu $it" },
                change.after.average?.takeIf { it != change.before?.average }?.let { "Ders ortalaması ${it.gradeText()}" },
            )
            if (details.isNotEmpty()) add(GradeNotice(name, details.joinToString(" · ")))
        }
    }
}

private const val GRADE_CHANNEL = "obes.grade-updates"

internal fun notificationsAllowed(context: Context, channel: String): Boolean {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return false
    val manager = context.getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
}
