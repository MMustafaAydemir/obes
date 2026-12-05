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
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

internal const val ACCOUNT_SLOT = "com.obes.app.ACCOUNT_SLOT"
internal const val OPEN_GRADES = "com.obes.app.OPEN_GRADES"

internal fun gradeNotificationsAllowed(context: Context): Boolean =
    notificationsAllowed(context, GRADE_CHANNEL)

internal class GradeNotifications @Inject constructor(@ApplicationContext private val context: Context) {
    fun canNotifyGrades(): Boolean = gradeNotificationsAllowed(context)
    fun canNotifyExpiry(): Boolean = notificationsAllowed(context, EXPIRY_CHANNEL)

    fun gradesUpdated(slot: AccountSlot) {
        notify(
            GRADE_CHANNEL, "Yeni Not Bildirimleri", 1, "Yeni not bildirimi",
            "OBS’de açıklanan veya güncellenen notlarınız var.", OPEN_GRADES, slot,
        )
    }

    fun sessionExpired(slot: AccountSlot) {
        notify(
            EXPIRY_CHANNEL, "OBS Oturum Bildirimleri", 2, "OBS oturumu sona erdi",
            "Bildirimler için yeniden giriş yapın.", OPEN_GRADES, slot,
            silent = true,
        )
    }

    private fun notify(
        channel: String,
        channelName: String,
        id: Int,
        title: String,
        message: String,
        action: String,
        slot: AccountSlot,
        silent: Boolean = false,
    ) {
        if (!notificationsAllowed(context, channel)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val importance = if (silent) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT
        manager.createNotificationChannel(NotificationChannel(channel, channelName, importance).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        val intent = Intent(context, MainActivity::class.java)
            .setAction(action)
            .putExtra(ACCOUNT_SLOT, slot.name)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val slotNotificationId = id + slot.ordinal * 2
        val destination = PendingIntent.getActivity(context, slotNotificationId, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(destination)
            .setAutoCancel(true)
            .setSilent(silent)
            .build()
        try {
            manager.notify(slotNotificationId, notification)
        } catch (_: SecurityException) {
            // Notification permission can be revoked between the check and delivery.
        }
    }
}

private const val GRADE_CHANNEL = "obes.grade-updates"
private const val EXPIRY_CHANNEL = "obes.session-expiry"

private fun notificationsAllowed(context: Context, channel: String): Boolean {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return false
    val manager = context.getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
}
