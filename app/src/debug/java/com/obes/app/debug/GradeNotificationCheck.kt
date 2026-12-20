package com.obes.app.debug

import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.work.ListenableWorker
import com.obes.app.ObesApp
import com.obes.app.data.academic.AcademicSyncRepository
import com.obes.app.data.academic.DemoAcademicSource
import com.obes.app.data.academic.ObsAcademicSource
import com.obes.app.data.academic.RoomAcademicCache
import com.obes.app.data.background.GradeNotifications
import com.obes.app.data.background.GradeSyncCheck
import com.obes.app.data.local.ObesDatabase
import com.obes.app.domain.academic.AcademicSnapshot
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.Course
import com.obes.app.domain.academic.CourseId
import com.obes.app.domain.academic.PublishedGrade
import com.obes.app.domain.academic.PublishedExam
import dagger.hilt.EntryPoints
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// Use only package-local notification identifiers and timestamps. Never inspect message content.
internal suspend fun simulateGradeNotification(context: Context): String {
    val app = context.applicationContext as ObesApp
    check(app.packageName == "com.obes.app.debug")
    val settings = app.preferences.data.first()
    val notifications = GradeNotifications(app)
    if (!settings.gradeCheckInterval.enabled || settings.demoProfile != null || !notifications.canNotifyGrades()) {
        return "notification-check blocked by preferences or permission"
    }
    val manager = app.getSystemService(NotificationManager::class.java)
    fun postedAt(slot: AccountSlot) = manager.activeNotifications.firstOrNull {
        it.id == 1 + slot.ordinal * 2 && it.tag == null && it.packageName == app.packageName
    }?.postTime
    val account = AccountSlot.entries.mapNotNull(settings::account).firstOrNull { postedAt(it.slot) == null }
        ?: return "no free grade notification slot"
    val profiles = EntryPoints.get(app, GradeWorkEntryPoint::class.java).profiles()
    val profile = profiles.load().single { it.id == account.profileId }
    val db = Room.inMemoryDatabaseBuilder(app, ObesDatabase::class.java).build()
    try {
        val cache = RoomAcademicCache(db, profiles)
        val course = Course(CourseId("20261", "TEST101", "1"), "Sentetik ders", grade = PublishedGrade())
        val before = AcademicSnapshot(courses = listOf(course), termLabels = mapOf("20261" to "Güz"))
        cache.commit(account, before, System.currentTimeMillis(), profile.grading)
        val vize = PublishedExam(PublishedExam.MIDTERM, "Vize", 80.0)
        val final = PublishedExam(PublishedExam.FINAL, "Final", 92.0, classAverage = 68.75)
        var after = before.copy(courses = listOf(course.copy(
            grade = PublishedGrade(midterm = vize.score), exams = listOf(vize),
        )), gradesOnly = true)
        var calls = 0
        val repo = AcademicSyncRepository(cache, ObsAcademicSource { target, _ ->
            check(target == account)
            calls++
            after
        }, DemoAcademicSource { error("Unexpected demo") })
        val sync = GradeSyncCheck(app.preferences, profiles, repo, notifications)
        check(sync.run() == ListenableWorker.Result.success() && calls == 1)
        check(repo.observe(account).first().data.courses.single().grade?.midterm == 80.0)
        val posted = withTimeoutOrNull(5000) {
            while (postedAt(account.slot) == null) delay(50)
            postedAt(account.slot)
        } ?: return "published=true active=false"
        delay(2000)
        after = before.copy(courses = listOf(course.copy(
            grade = PublishedGrade(midterm = vize.score, finalExam = final.score), exams = listOf(vize, final),
        )), gradesOnly = true)
        check(sync.run() == ListenableWorker.Result.success() && calls == 2)
        check(cache.readExam(account, course.id, final.id)?.classAverage == final.classAverage)
        val second = withTimeoutOrNull(5000) {
            while ((postedAt(account.slot) ?: 0L) <= posted) delay(50)
            postedAt(account.slot)
        } ?: return "noAveragePosted=true withAveragePosted=false"
        check(sync.run() == ListenableWorker.Result.success() && calls == 3)
        delay(600)
        val unchanged = postedAt(account.slot) == second
        return "slot=${account.slot} noAveragePosted=true withAveragePosted=true samePostAfterRepeat=$unchanged checks=$calls"
    } finally {
        db.close()
    }
}
