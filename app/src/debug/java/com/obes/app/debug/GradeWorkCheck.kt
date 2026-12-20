package com.obes.app.debug

import android.content.Context
import androidx.room.Room
import com.obes.app.data.academic.AcademicSyncRepository
import com.obes.app.data.academic.DemoAcademicSource
import com.obes.app.data.academic.ProlizObsAcademicSource
import com.obes.app.data.academic.ObsAcademicSource
import com.obes.app.data.remote.ObsRequestTrace
import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.profile.UniversityProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import okhttp3.HttpUrl.Companion.toHttpUrl
import com.obes.app.data.academic.RoomAcademicCache
import com.obes.app.data.local.ObesDatabase
import com.obes.app.domain.academic.SessionStatus
import com.obes.app.domain.academic.SyncResult
import com.obes.app.domain.academic.SyncTrigger
import com.obes.app.domain.profile.UniversityProfiles
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.obes.app.ObesApp
import com.obes.app.data.background.GradeSyncWorker
import com.obes.app.data.background.gradeNotificationsAllowed
import com.obes.app.domain.academic.AcademicRepository
import com.obes.app.domain.academic.AccountSlot
import dagger.hilt.EntryPoint
import dagger.hilt.EntryPoints
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface GradeWorkEntryPoint {
    fun repository(): AcademicRepository
    fun profiles(): UniversityProfiles
    fun source(): ProlizObsAcademicSource
}

// USB only. No activity, preference changes or replacement of the regular periodic request.
internal fun checkGradeWork(context: Context, flow: String?): String = runBlocking {
    val app = context.applicationContext as ObesApp
    val settings = app.preferences.data.first()
    val dependencies = EntryPoints.get(app, GradeWorkEntryPoint::class.java)
    val repository = dependencies.repository()
    val manager = WorkManager.getInstance(app)
    val allowed = gradeNotificationsAllowed(app)
    val accounts = AccountSlot.entries.mapNotNull(settings::account)
    suspend fun counts() = accounts.map { account ->
        val cache = repository.observe(account).first()
        val exams = cache.data.courses.flatMap { it.exams }
        val missing = exams.count { it.hasDetail && it.classAverage == null }
        "${account.slot}=${cache.sync.session} exams=${exams.size} averages=${exams.count { it.classAverage != null }} missing=$missing"
    }.joinToString(" ")
    val before = counts()
    val periodic = manager.getWorkInfosForUniqueWork("obes.periodic-grade-check")
        .get(10, TimeUnit.SECONDS).singleOrNull { !it.state.isFinished }
    val testName = "obes.test.delayed-grade-check"
    val delayed = manager.getWorkInfosForUniqueWork(testName).get(10, TimeUnit.SECONDS).singleOrNull()
    val nextInSeconds = periodic?.let { (it.nextScheduleTimeMillis - System.currentTimeMillis()) / 1000 }
    val status = "interval=${settings.gradeCheckInterval} full=${settings.fullBackgroundSync} permission=$allowed demo=${settings.demoProfile != null} " +
        "periodic=${periodic?.state} nextInSeconds=$nextInSeconds delayed=${delayed?.state} before=$before"
    if (flow == "session-probe" && settings.demoProfile == null && periodic?.state != WorkInfo.State.RUNNING) {
        check(app.packageName == "com.obes.app.debug")
        val account = settings.real ?: return@runBlocking "$status noAccount"
        val profiles = dependencies.profiles()
        val profile = profiles.load().single { it.id == account.profileId }
        val db = Room.inMemoryDatabaseBuilder(context, ObesDatabase::class.java).build()
        try {
            val cache = RoomAcademicCache(db, profiles)
            cache.commit(account, repository.observe(account).first().data, System.currentTimeMillis(), profile.grading)
            cache.setSession(account, SessionStatus.EXPIRED)
            val live = dependencies.source()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var probes = 0
            val counting = object : ObsAcademicSource by live {
                override suspend fun hasProtectedAccess(account: StudyAccount.Real, profile: UniversityProfile): Boolean {
                    probes++
                    started.complete(Unit)
                    release.await()
                    return live.hasProtectedAccess(account, profile)
                }
            }
            val isolated = AcademicSyncRepository(cache, counting, DemoAcademicSource { error("Demo") })
            val first = async { isolated.canResumeSession(account, profile) }
            withTimeout(10_000) { started.await() }
            val others = List(4) { async(start = CoroutineStart.UNDISPATCHED) {
                isolated.canResumeSession(account, profile)
            } }
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                isolated.refresh(account, profile, SyncTrigger.BACKGROUND)
            }
            first.cancelAndJoin()
            check(!pending.isCompleted)
            release.complete(Unit)
            val replies = others.map { it.await() }
            val result = pending.await()
            check(probes == 1 && replies.distinct().size == 1)
            val state = cache.status(account).session

            // Run secondary-page failures on the in-memory snapshot only. No traffic or real logout.
            val snapshot = cache.observe(account).first().data
            var checks = 0
            var reads = 0
            var accepted = true
            val fake = object : ObsAcademicSource {
                override suspend fun hasProtectedAccess(account: StudyAccount.Real, profile: UniversityProfile): Boolean {
                    checks++
                    return accepted
                }
                override suspend fun fetch(account: StudyAccount.Real, profile: UniversityProfile) =
                    if (++reads == 2) snapshot else throw SessionExpiredException(
                        ObsRequestTrace(checkNotNull(profile.pageUrl("schedule")).toHttpUrl(), status = 302))
            }
            val simulated = AcademicSyncRepository(cache, fake, DemoAcademicSource { error("Demo") })
            simulated.markSignedIn(account)
            check(simulated.refresh(account, profile, SyncTrigger.BACKGROUND) is SyncResult.Updated)
            check(reads == 2 && checks == 1)
            accepted = false
            repeat(2) { check(simulated.refresh(account, profile, SyncTrigger.BACKGROUND) == SyncResult.SessionExpired) }
            check(reads == 3 && checks == 2 && cache.status(account).session == SessionStatus.EXPIRED)
            check(cache.observe(account).first().data.courses.size == snapshot.courses.size)
            return@runBlocking "$status started=5 cancelled=1 probes=$probes replies=${replies.size} " +
                "protectedAccess=${replies.first()} updated=${result is SyncResult.Updated} isolated=$state " +
                "simulatedRetry=true simulatedStop=true unchanged=${before == counts()}"
        } finally {
            db.close()
        }
    }
    if (flow == "grade-probe" && settings.demoProfile == null && periodic?.state != WorkInfo.State.RUNNING) {
        // Model a cache miss in a private, short-lived Room copy. Never clear a real grade or average.
        val account = accounts.asReversed().firstOrNull {
            repository.observe(it).first().sync.session == SessionStatus.ACTIVE
        } ?: return@runBlocking "$status noActiveAccount"
        val data = repository.observe(account).first().data
        val course = data.courses.first { c -> c.exams.any { it.classAverage != null && it.hasDetail } }
        val exam = course.exams.first { it.classAverage != null && it.hasDetail }
        val copy = data.copy(courses = data.courses.map { c ->
            if (c != course) c else c.copy(exams = c.exams.map { if (it == exam) it.copy(classAverage = null) else it })
        })
        val profiles = dependencies.profiles()
        val profile = profiles.load().first { it.id == account.profileId }
        val db = Room.inMemoryDatabaseBuilder(context, ObesDatabase::class.java).build()
        try {
            val cache = RoomAcademicCache(db, profiles)
            cache.commit(account, copy, System.currentTimeMillis(), profile.grading)
            check(cache.readExam(account, course.id, exam.id)?.let { it.classAverage == null } == true)
            val isolated = AcademicSyncRepository(cache, dependencies.source(), DemoAcademicSource { error("Demo") })
            val result = isolated.refresh(account, profile, SyncTrigger.GRADE_CHECK)
            val restored = cache.readExam(account, course.id, exam.id)?.classAverage
            return@runBlocking "$status probe=${account.slot} updated=${result is SyncResult.Updated} " +
                "restored=${restored != null} matches=${restored == exam.classAverage} after=${counts()}"
        } finally {
            db.close()
        }
    }
    if (flow !in setOf("grade-work", "grade-delayed") || !settings.gradeCheckInterval.enabled || settings.demoProfile != null ||
        periodic?.state != WorkInfo.State.ENQUEUED) return@runBlocking status
    val request = OneTimeWorkRequestBuilder<GradeSyncWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
    if (flow == "grade-delayed") {
        val job = request.setInitialDelay(30, TimeUnit.SECONDS).build()
        manager.enqueueUniqueWork(testName, ExistingWorkPolicy.KEEP, job).result.get(10, TimeUnit.SECONDS)
        val enqueued = manager.getWorkInfoById(job.id).get(10, TimeUnit.SECONDS)
        return@runBlocking "$status scheduled=${enqueued?.state} pid=${android.os.Process.myPid()}"
    }
    val immediate = request.build()
    manager.enqueue(immediate).result.get(10, TimeUnit.SECONDS)
    try {
        val info = withTimeout(240_000L) {
            manager.getWorkInfoByIdFlow(immediate.id).first { it != null && (it.state.isFinished ||
                (it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0)) }
        }
        "$status worker=${info?.state} after=${counts()}"
    } finally {
        manager.cancelWorkById(immediate.id).result.get(10, TimeUnit.SECONDS)
    }
}
