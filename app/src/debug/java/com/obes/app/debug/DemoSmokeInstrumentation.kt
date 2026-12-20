package com.obes.app.debug

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.room.Room
import androidx.lifecycle.ViewModelProvider
import com.obes.app.data.academic.AcademicSyncRepository
import com.obes.app.data.academic.DemoAcademicSource
import com.obes.app.data.academic.ObsAcademicSource
import com.obes.app.data.academic.RoomAcademicCache
import com.obes.app.data.local.ObesDatabase
import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.remote.SessionExpiredException
import com.obes.app.domain.academic.AcademicSnapshot
import com.obes.app.domain.academic.CachedAcademics
import com.obes.app.domain.academic.Course
import com.obes.app.domain.academic.CourseId
import com.obes.app.domain.academic.SyncErrorCode
import com.obes.app.domain.academic.SyncTrigger
import com.obes.app.ui.SessionBanner
import com.obes.app.ui.theme.ObesTheme
import com.obes.app.MainActivity
import com.obes.app.domain.academic.AcademicPeriod
import com.obes.app.data.remote.ProlizDirectLoginClient
import com.obes.app.domain.academic.AnnouncementSourceType
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.PublishedExam
import com.obes.app.domain.academic.SessionStatus
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.domain.profile.ThemeMode
import com.obes.app.domain.profile.UniversityProfiles
import com.obes.app.ui.ObesEvent
import com.obes.app.ui.ObesTab
import com.obes.app.ui.ObesViewModel
import com.obes.app.ui.nativeLoginBlockReason
import dagger.hilt.EntryPoint
import dagger.hilt.EntryPoints
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** USB smoke test. Uses the real Compose accessibility tree and only the OBES window. */
class DemoSmokeInstrumentation : Instrumentation() {
    private lateinit var activity: Activity
    private lateinit var automation: UiAutomation
    private var flow: String? = null
    private var expectedAgno: Double? = null
    private var expectedYear: String? = null
    private var expectedDno: Double? = null
    private var expectedTerm: String? = null
    private var expectedUpdateVersion: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        flow = arguments?.getString("flow")
        expectedAgno = arguments?.getString("expectedAgno")?.toDoubleOrNull()
        expectedYear = arguments?.getString("expectedYear")
        expectedDno = arguments?.getString("expectedDno")?.toDoubleOrNull()
        expectedTerm = arguments?.getString("expectedTerm")
        expectedUpdateVersion = arguments?.getString("expectedUpdateVersion")
        start()
    }

    override fun onStart() {
        val result = Bundle()
        result.putInt("obesPid", android.os.Process.myPid())
        val status = try {
            if (flow in setOf("grade-work", "session-probe", "grade-status", "grade-probe", "grade-delayed", "grade-notification")) {
                waitForIdleSync()
                val report = runCatching {
                    if (flow == "grade-notification") runBlocking { simulateGradeNotification(targetContext) }
                    else checkGradeWork(targetContext, flow)
                }
                result.putString("stream", report.getOrNull() ?: report.exceptionOrNull()?.javaClass?.simpleName)
                finish(if (report.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
                return
            }
            // Mobile MCP owns UiAutomation during the interactive recovery check.
            if (flow !in setOf("session-recovery", "session-method", "startup", "calendar-work", "public-calendar", "public-announcements", "news-cache", "news-reopen")) {
                automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            }
            if (flow in setOf("exam-averages", "live-exam-averages", "announcements", "live-announcements", "workspace", "secondary-login", "publication-images")) {
                automation.serviceInfo = automation.serviceInfo.apply {
                    flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                }
            }
            activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val report = when (flow) {
                "native-login" -> {
                    exerciseNativeLogin()
                    "Native giriş ekranı, parola kontrolü, varsayılan kapalı onay, canlı güvenlik görseli ve WebView ile Demo seçenekleri doğrulandı."
                }
                "live-agno" -> exerciseLiveAgno()
                "verify-official-agno" -> verifyOfficialAgno()
                "verify-official-dno" -> verifyOfficialDno()
                "exam-averages" -> exerciseExamAverages()
                "live-exam-averages" -> exerciseLiveExamAverages()
                "announcements" -> exerciseDemoAnnouncements()
                "live-announcements" -> exerciseLiveAnnouncements()
                "check-update" -> exerciseUpdateCheck()
                "verify-update-archive" -> verifyUpdateArchive()
                "workspace" -> exerciseWorkspace()
                "publication-images" -> exercisePublicationImages()
                "secondary-login" -> exerciseWorkspace(checkLogin = true)
                "secondary-captcha" -> exerciseSecondaryCaptcha()
                "news-cache", "news-reopen" -> exercisePublicFeeds(flow == "news-reopen")
                "public-announcements" -> runBlocking {
                    val json = targetContext.assets.open("profiles/samsun-universitesi.json").bufferedReader().use { it.readText() }
                    val profile = kotlinx.serialization.json.Json.decodeFromString<com.obes.app.domain.profile.UniversityProfile>(json)
                    val source = com.obes.app.data.academic.UniversityAnnouncementSource()
                    val directory = checkNotNull(profile.calendar)
                    val sites = directory.departments.distinctBy { it.site }
                    (listOf(null) + sites).map { department ->
                        val type = if (department == null) com.obes.app.domain.academic.AnnouncementSourceType.UNIVERSITY
                            else com.obes.app.domain.academic.AnnouncementSourceType.DEPARTMENT
                        val site = department?.site ?: profile.webAnnouncements!!.universityArchive
                        val name = java.net.URI(site).host.substringBefore('.')
                        try {
                            val first = source.fetch(profile, type, department?.id, 1, null)
                            val second = first.nextUrl?.let { source.fetch(profile, type, department?.id, 2, it) }
                            val all = first.items + second?.items.orEmpty()
                            val links = all.map { java.net.URI(checkNotNull(it.url)) }
                            check(links.all { it.scheme == "https" && it.path != "/" &&
                                (it.host == directory.domain || it.host.endsWith("." + directory.domain)) })
                            check(all.none { it.title.isBlank() })
                            val count = second?.items?.size ?: 0
                            val summaries = all.count { it.summary != null }
                            "$name " + first.items.size + " $count $summaries " + links.distinct().size
                        } catch (_: java.io.IOException) {
                            "$name error"
                        }
                    }.joinToString("\n")
                }
                "public-calendar" -> runBlocking {
                    val json = targetContext.assets.open("profiles/samsun-universitesi.json").bufferedReader().use { it.readText() }
                    val config = kotlinx.serialization.json.Json.decodeFromString<com.obes.app.domain.profile.UniversityProfile>(json).calendar!!
                    val source = com.obes.app.data.academic.PublicCalendar(targetContext)
                    val term = checkNotNull(expectedTerm)
                    val cases = mapOf(
                        "cografya" to "COG101", "denizcilikisletmeleri" to "DİY105", "ekonomivefinans" to "EF107",
                        "endustrimuhendisligi" to "ENM303", "iletisimtasarim" to "İTY102", "meteoroloji" to "MET321",
                        "psikoloji" to "PSİ103", "saglikyonetimi" to "SYÖ115", "siyasetbilimi" to "SBK111",
                        "sosyoloji" to "SOS109", "tarih" to "TRH101", "tde" to "YDİ101", "uti" to "UTİB107",
                        "yapayzekamuhendisligi" to "YZVM103", "ucakbakimveonarim" to "UB107",
                        "hum" to "HUM381", "biyomedikalmuhendisligi" to "BMM461",
                        "teknikbilimlermyo-33" to "AYG255", "teknikbilimlermyo-39" to "OYG257",
                        "teknikbilimlermyo-34" to "MRK107", "teknikbilimlermyo-36" to "KHZ109",
                        "kavakmyo-26" to "ATI101,ELK211,ELK203", "kavakmyo-31" to "İTP253",
                        "kavakmyo-30" to "YDP205", "kavakmyo-28" to "TEST1:Arazi Yönetimi",
                        "kavakmyo-29" to "TEST2:İnce Yapı I", "kavakmyo-32" to "TEST3:Motor Teknolojisi",
                        "kavakmyo-25" to "TEST4:Arazi Yönetimi ve Coğrafi Bilgi Sistemleri",
                        "makinemuhendisligi" to "MKM101",
                        "mutercim-tercumanlik" to "ATİ101", "elektrikelektronikmuhendisligi" to "OMAT101",
                        "yazilimmuhendisligi" to "YZM105", "felsefe" to "", "ilahiyat" to "", "tip" to "", "mtf" to "",
                    )
                    cases.filterKeys { expectedYear == null || it in expectedYear.orEmpty().split(",") }.map { (id, codes) ->
                        val calendar = com.obes.app.domain.academic.ExamCalendar(term, term, config.zoneId, emptyList(), 0, id)
                        val courses = codes.split(",").map { code -> com.obes.app.domain.academic.Course(
                            com.obes.app.domain.academic.CourseId(term, code.substringBefore(":"), "1"), code.substringAfter(":", "Test")) }
                        val request = try {
                            source.fetch(config, calendar, courses)
                        } catch (_: java.io.IOException) {
                            return@map "$id error"
                        }
                        check(request.exams.all { exam -> courses.any { it.id.code == exam.code } })
                        check(request.exams.none { it.code == "ELK203" })
                        val kind = if (id.startsWith("kavak")) "Vize" else "Final"
                        val times = request.exams.filter { it.exam == kind && it.startMinute != null }
                            .joinToString { it.code + "=" + it.date + " " + it.time }
                        val status = when {
                            request.sources.isEmpty() -> "NO_NOTICE"
                            request.incomplete -> "PARTIAL"
                            else -> "OK"
                        }
                        "$id $status " + request.sources.keys.joinToString("/") + " " + times
                    }.joinToString("\n")
                }
                "calendar-work" -> exerciseCalendarWork()
                "session-method" -> exerciseSessionMethod()
                "session-recovery" -> exerciseSessionRecovery()
                "startup" -> runBlocking {
                    lateinit var model: ObesViewModel
                    runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
                    check(withTimeoutOrNull(10_000) { model.state.first { it.ready } } != null) { "OBES yüklenemedi." }
                    "OBES cihazda açıldı ve tercih durumu yüklendi."
                }
                else -> {
                    exerciseDemo()
                    "OBES Demo E2E: Özet, Notlar, Program, Devamsızlık, Ayarlar; AGNO değişimi/sıfırlama ve AMOLED doğrulandı."
                }
            }
            result.putString("stream", "$report\n")
            Activity.RESULT_OK
        } catch (failure: Exception) {
            val detail = if (flow == "live-announcements") failure.javaClass.simpleName else failure.message
            result.putString("stream", "OBES cihaz testi başarısız: $detail\n")
            Activity.RESULT_CANCELED
        }
        finish(status, result)
    }

    private fun exerciseCalendarWork(): String {
        val manager = androidx.work.WorkManager.getInstance(targetContext)
        val tag = "obes.test.calendar"
        val first = com.obes.app.data.background.ReminderPlan(
            AccountSlot.PRIMARY, System.currentTimeMillis() + TimeUnit.DAYS.toMillis(30), 60,
        )
        fun active() = manager.getWorkInfosByTag(tag).get(5, TimeUnit.SECONDS).filterNot { it.state.isFinished }
        fun update(vararg plans: com.obes.app.data.background.ReminderPlan) =
            com.obes.app.data.background.reconcileExamWork(manager, tag, plans.toSet())
        try {
            update(first)
            val id = await("planlama") { active().singleOrNull() }.id
            update(first)
            check(active().single().id == id)
            update(first.copy(at = first.at + 3600000L))
            await("tarih değişikliği") { active().singleOrNull()?.takeIf { it.id != id } }
            update()
            await("iptal") { true.takeIf { active().isEmpty() } }
            return "Sınav hatırlatıcısı planlama, tekilleştirme, taşıma ve iptal doğrulandı."
        } finally {
            manager.cancelAllWorkByTag(tag).result.get(5, TimeUnit.SECONDS)
        }
    }

    // Exercise the choice only. This harness never opens an identity provider or touches user accounts.
    private fun exerciseSessionMethod(): String {
        check(targetContext.packageName == "com.obes.app.debug")
        val selected = java.util.concurrent.ArrayBlockingQueue<String>(1)
        val main = activity as MainActivity
        try {
            runOnMainSync {
                main.setContent {
                    ObesTheme(ThemeMode.SYSTEM, false) {
                        com.obes.app.ui.QuickReAuthBottomSheet(
                            state = com.obes.app.ui.QuickReAuthUi(com.obes.app.ui.QuickReAuthPhase.CHOOSE_METHOD),
                            chooseMethod = { selected.offer(if (it) "eDevlet" else "OBS") },
                            reload = { selected.offer("reload") },
                            verify = { selected.offer("verify") },
                            dismiss = { selected.offer("dismiss") },
                        )
                    }
                }
            }
            val method = selected.poll(90, TimeUnit.SECONDS)
            check(method == "eDevlet") { "Unexpected method: $method" }
            return "method=$method"
        } finally {
            runOnMainSync { main.setContent {} }
            waitForIdleSync()
        }
    }

    // Exercise the production repository and banner with no writes to the installed user's database.
    private fun exerciseSessionRecovery(): String = runBlocking {
        val profiles = EntryPoints.get(targetContext.applicationContext, SecondaryCaptchaTestEntryPoint::class.java).profiles()
        val profile = profiles.load().first()
        val account = StudyAccount.Real(profile.id, "synthetic-recovery")
        val course = Course(CourseId("20261", "DEMO101", "1"), "Sentetik ders")
        val snapshot = AcademicSnapshot(courses = listOf(course), termLabels = mapOf("20261" to "Güz"))
        val db = Room.inMemoryDatabaseBuilder(targetContext, ObesDatabase::class.java).build()
        try {
            val cache = RoomAcademicCache(db, profiles)
            val lastSuccess = System.currentTimeMillis()
            cache.commit(account, snapshot, lastSuccess, profile.grading)
            var calls = 0
            val repository = AcademicSyncRepository(cache, ObsAcademicSource { _, _ ->
                if (++calls == 1) throw ObsAccessException(SyncErrorCode.COOKIE_MISSING)
                throw SessionExpiredException()
            }, DemoAcademicSource { snapshot })
            val observed = repository.observe(account)
            val taps = mapOf(SessionStatus.COOKIE_MISSING to CountDownLatch(1), SessionStatus.EXPIRED to CountDownLatch(1))
            val main = activity as MainActivity
            runOnMainSync {
                main.setContent {
                    val cached = observed.collectAsState(CachedAcademics()).value
                    ObesTheme(ThemeMode.SYSTEM, false) {
                        Column(Modifier.safeDrawingPadding()) {
                            SessionBanner(cached.sync, busy = false) { taps.getValue(cached.sync.session).countDown() }
                            cached.data.courses.forEach { Text(it.name) }
                        }
                    }
                }
            }
            for ((expected, tap) in taps) {
                repository.refresh(account, profile, SyncTrigger.GRADE_CHECK)
                val cached = observed.first()
                check(cached.sync.session == expected && cached.sync.lastSuccessAt == lastSuccess)
                check(cached.data.courses.single().id == course.id)
                check(tap.await(90, TimeUnit.SECONDS)) { "Yeniden giriş düğmesine dokunulmadı ($expected)." }
                repository.markSignedIn(account)
                check(observed.first().sync.session == SessionStatus.ACTIVE)
            }
            check(calls == 2)
            "Room önbelleği, çerez eksikliği, oturum sonu ve yeniden giriş düğmesi sentetik verilerle doğrulandı."
        } finally {
            runOnMainSync { (activity as MainActivity).setContent {} }
            waitForIdleSync()
            db.close()
        }
    }

    private fun exerciseDemoAnnouncements(): String = runBlocking {
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val starting = checkNotNull(withTimeoutOrNull(10_000) { model.state.first { it.ready } })
        val wasDemo = starting.preferences.active is StudyAccount.Demo
        if (!wasDemo) runOnMainSync { model.enterDemo() }
        try {
            check(withTimeoutOrNull(12_000) {
                model.state.first { it.preferences.active is StudyAccount.Demo && it.cached.announcements.items.size == 3 }
            } != null) { "Sentetik duyurular yüklenemedi." }
            runOnMainSync { model.setTheme(ThemeMode.AMOLED) }
            check(withTimeoutOrNull(8_000) { model.state.first { it.preferences.theme == ThemeMode.AMOLED } } != null)
            checkAcademicTabs()
            check(findPrefix("Bölüm değiştir") == null)
            check(find("Ayarlar") != null && find("Ayarlar sekmesi") == null)
            click("Duyurular sekmesi")
            val list = checkNotNull(withTimeoutOrNull(8_000) { model.state.first { it.controls.tab == ObesTab.ANNOUNCEMENTS } })
            val items = list.cached.announcements.items
            val item = items.firstOrNull { !it.isRead } ?: items.first()
            check(capture("announcements-amoled") > 0.20) { "AMOLED duyuru ekranında siyah arka plan doğrulanamadı." }
            click(scrollTo(item.title), "sentetik duyuru")
            await("duyuru ayrıntısı") { find("Kapat")?.takeIf { find(checkNotNull(item.content)) != null } }
            check(withTimeoutOrNull(8_000) {
                model.state.first { it.cached.announcements.items.any { it.externalKey == item.externalKey && it.isRead } }
            } != null) { "Duyurunun okundu bilgisi Room'a yazılmadı." }
            click("Kapat")
            click("Ayarlar")
            await("dişliden açılan Ayarlar") { find("Görünüm") }
            "USB Demo Duyurular: beş sekme, Ayarlar dişlisi, AMOLED, ayrıntı ve Room okundu durumu doğrulandı."
        } finally {
            runOnMainSync {
                model.closeAnnouncement()
                model.setTheme(starting.preferences.theme)
                model.selectTab(starting.controls.tab)
                if (!wasDemo) model.exitDemo()
            }
            if (!wasDemo) withTimeoutOrNull(10_000) { model.state.first { it.preferences.active !is StudyAccount.Demo } }
        }
    }

    private fun exercisePublicFeeds(reopen: Boolean): String = runBlocking {
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val initial = withTimeoutOrNull(15_000) {
            model.state.first { it.ready && !it.busy && it.preferences.active is StudyAccount.Real &&
                it.cached.examCalendar?.departmentId != null }
        } ?: error("Confirmed department required")
        if (reopen) {
            check(initial.cached.webAnnouncements.size == 2)
            check(initial.cached.webAnnouncements.values.all { it.page == 2 && it.items.isNotEmpty() })
            return@runBlocking "Both feeds restored from Room."
        }
        val reports = mutableListOf<String>()
        check(initial.controls.announcementSource == AnnouncementSourceType.OBS)
        for (source in listOf(AnnouncementSourceType.DEPARTMENT, AnnouncementSourceType.UNIVERSITY)) {
            runOnMainSync {
                model.selectAnnouncementSource(source)
                model.selectTab(ObesTab.ANNOUNCEMENTS)
            }
            val selected = model.state.first { it.controls.announcementSource == source &&
                it.controls.tab == ObesTab.ANNOUNCEMENTS }
            for (page in 1..2) {
                val old = selected.cached.webAnnouncements[source]?.lastSuccessAt
                runOnMainSync { model.refreshPublic(append = page == 2) }
                val current = withTimeoutOrNull(35_000) {
                    model.state.first { state ->
                        val feed = state.cached.webAnnouncements[source]
                        !state.busy && feed?.page == page && feed.lastSuccessAt != old
                    }
                } ?: error("Public feed unavailable")
                val feed = current.cached.webAnnouncements.getValue(source)
                check(feed.items.isNotEmpty() && feed.items.distinctBy { it.url }.size == feed.items.size)
                check(current.preferences.active == initial.preferences.active)
                check(current.cached.announcements == initial.cached.announcements)
                check(current.cached.examCalendar == initial.cached.examCalendar)
                check(feed.departmentId == initial.cached.examCalendar?.departmentId.takeIf {
                    source == AnnouncementSourceType.DEPARTMENT })
                reports += "$source/$page=" + feed.items.size
            }
        }
        runOnMainSync { model.selectTab(initial.controls.tab) }
        reports.joinToString()
    }

    private fun exerciseLiveAnnouncements(): String = runBlocking {
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val starting = checkNotNull(withTimeoutOrNull(10_000) { model.state.first { it.ready } })
        val slots = mutableListOf<String>()
        try {
            for (slot in AccountSlot.entries) {
                val account = starting.preferences.account(slot)
                if (account == null) {
                    slots += "${slot.name}: kayıtlı OBS oturumu yok."
                    continue
                }
                if (model.state.value.preferences.active != account) runOnMainSync { model.openNotificationGrades(slot) }
                val active = checkNotNull(withTimeoutOrNull(12_000) {
                    model.state.first { it.preferences.active == account && it.cached.sync.session != SessionStatus.UNKNOWN }
                })
                if (active.cached.sync.session.requiresLogin) {
                    slots += "${slot.name}: OBS oturumu yenilenmeli."
                    continue
                }
                val previous = active.cached.announcements.lastSuccessAt
                click("Duyurular sekmesi")
                check(withTimeoutOrNull(10_000) { model.state.first { it.controls.tab == ObesTab.ANNOUNCEMENTS } } != null)
                withTimeoutOrNull(30_000) { model.state.first { !it.busy } }
                val cooldown = model.state.value.cached.sync.remainingCooldown(System.currentTimeMillis())
                if (cooldown > 0) kotlinx.coroutines.delay(cooldown + 100)
                click("Yenile")
                val settled = withTimeoutOrNull(55_000) {
                    model.state.first { !it.busy && (it.cached.announcements.lastSuccessAt != previous ||
                        it.cached.sync.session.requiresLogin || model.announcementsNotice.value != null) }
                } ?: model.state.value
                val fresh = settled.cached.announcements.lastSuccessAt != previous
                val items = settled.cached.announcements.items
                val freshKeys = model.liveAnnouncementKeys.value?.takeIf { it.first == account }?.second.orEmpty()
                val candidates = items.filter { it.externalKey in freshKeys }.sortedBy {
                    when (it.category) {
                        "Bölüm Duyuruları" -> 0
                        "Fakülte Duyuruları" -> 1
                        "Genel Duyurular" -> 2
                        else -> 3
                    }
                }
                var rendered = false
                var seenCategory = "-"
                val emptyShown = fresh && items.isEmpty() && runCatching {
                    await("geçerli boş duyuru listesi") { find("Henüz duyuru bulunmuyor") }
                }.isSuccess
                for (item in candidates.take(4)) {
                    val card = runCatching { scrollTo(item.title, safeDescription = "duyuru kartı") }.getOrNull() ?: continue
                    click(card, "duyuru kartı")
                    val detail = withTimeoutOrNull(20_000) {
                        model.announcementDialog.first { it?.item?.externalKey == item.externalKey && !it.loading &&
                            (it.item.content != null || it.notice != null || !it.item.hasDetail) }
                    }
                    rendered = detail?.item?.content?.let { content ->
                        runCatching { await("canlı tam metin") {
                            find(content)?.takeIf { find("Kapat") != null }
                        } }.isSuccess
                    } == true
                    if (rendered) {
                        rendered = withTimeoutOrNull(8_000) {
                            model.state.first { snapshot ->
                                snapshot.preferences.active == account && snapshot.cached.announcements.items.any {
                                    it.externalKey == item.externalKey && it.isRead
                                }
                            }
                        } != null
                        seenCategory = when (detail?.item?.category) {
                            "Genel Duyurular" -> "GENERAL"
                            "Fakülte Duyuruları" -> "FACULTY"
                            "Bölüm Duyuruları" -> "DEPARTMENT"
                            else -> "UNKNOWN"
                        }
                    }
                    runOnMainSync { model.closeAnnouncement() }
                    if (rendered) break
                }
                slots += "${slot.name}: yenileme=$fresh canlı_aday=${candidates.size} önbellek=${items.size} " +
                    "boş_durum=$emptyShown tam_metin_ve_okundu=$rendered kategori=$seenCategory."

            }
        } finally {
            val original = starting.preferences.active as? StudyAccount.Real
            if (original != null && model.state.value.preferences.active != original) {
                runOnMainSync { model.openNotificationGrades(original.slot) }
                withTimeoutOrNull(8_000) { model.state.first { it.preferences.active == original } }
            }
            runOnMainSync { model.closeAnnouncement(); model.selectTab(starting.controls.tab) }
        }
        slots.joinToString("\n")
    }

    private fun exerciseExamAverages(): String = runBlocking {
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val starting = checkNotNull(withTimeoutOrNull(10_000) { model.state.first { it.ready } })
        val wasDemo = starting.preferences.active is StudyAccount.Demo
        if (!wasDemo) runOnMainSync { model.enterDemo() }
        try {
            check(withTimeoutOrNull(12_000) {
                model.state.first { it.preferences.active is StudyAccount.Demo && it.cached.data.courses.isNotEmpty() }
            } != null) { "Sentetik sınavlar yüklenemedi." }
            runOnMainSync {
                model.setTheme(ThemeMode.AMOLED)
                model.selectTerm("20261")
                model.setSimulator(false)
            }
            val gradeTab = runCatching { await("Notlar sekmesi") { find("Notlar sekmesi") } }.getOrNull()
            if (gradeTab == null) return@runBlocking exerciseExamAveragesFromModel(model)
            click(gradeTab, "Notlar sekmesi")
            val midterm = "DEMO103 Vize sınav detayı"
            val published = scrollTo(midterm)
            check(find("Sınıf Ortalaması") == null && find("66,75") == null) { "Sınıf ortalaması ana listede görünüyor." }
            check(capture("exam-list-amoled") > 0.25) { "AMOLED Notlar ekranında saf siyah doğrulanamadı." }
            click(published, midterm)
            await("sınav penceresi") { find("Senin Notun") }
            check(find("Sınıf Ortalaması") != null && find("66,75") != null)
            check(find("Vize (%40)") != null && find("Sınıf ortalamasının +7,25 üstünde") != null)
            check(find("Yenile") == null) { "Demo penceresinde ağ eylemi var." }
            click("Kapat")
            await("pencere kapandı") { find(midterm)?.takeIf { find("Senin Notun") == null } }

            for ((label, average) in listOf("Final" to "70,25", "Bütünleme" to "68,50", "Mazeret" to "59,25")) {
                val exam = "DEMO103 $label sınav detayı"
                click(scrollTo(exam), exam)
                await("$label ortalaması") { find(average) }
                click("Kapat")
                await("pencere kapandı") { find("Notlar sekmesi")?.takeIf { find("Senin Notun") == null } }
            }

            val pending = "DEMO105 Vize sınav detayı"
            click(scrollTo(pending), pending)
            await("açıklanmamış ortalama") { find("Bu sınav için sınıf ortalaması henüz açıklanmamış") }
            click("Kapat")
            click(scrollTo("AGNO Simülatörü", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD), "AGNO Simülatörü")
            val editor = "DEMO103 sınav puanları"
            val scoreEditor = scrollTo(editor)
            check(find(midterm) == null) { "Simülatörde normal sınav dokunma eylemi etkin." }
            click(scoreEditor, editor)
            await("simülatör puan düzenleyicisi") { find("Sınav tahmini") }
            check(find("Vize puanı") != null && find("Senin Notun") == null)
            click("Vazgeç")
            "USB Demo: Vize, Final, Bütünleme, Mazeret, açıklanmamış ortalama, AMOLED ve simülatör doğrulandı."
        } finally {
            runOnMainSync {
                model.setTheme(starting.preferences.theme)
                model.setSimulator(starting.controls.simulator)
                starting.controls.term?.let(model::selectTerm)
                model.selectTab(starting.controls.tab)
                if (!wasDemo) model.exitDemo()
            }
            if (!wasDemo) withTimeoutOrNull(10_000) { model.state.first { it.preferences.active !is StudyAccount.Demo } }
        }
    }

    private suspend fun exerciseExamAveragesFromModel(model: ObesViewModel): String {
        runOnMainSync { model.selectTab(ObesTab.GRADES) }
        val grades = checkNotNull(withTimeoutOrNull(8_000) {
            model.state.first { it.controls.tab == ObesTab.GRADES && it.term == "20261" && it.preferences.theme == ThemeMode.AMOLED }
        }) { "USB telefonda Demo Notlar durumu yüklenemedi." }
        val published = grades.cached.data.courses.first { it.id.term == grades.term && it.id.code == "DEMO103" }
        val pending = grades.cached.data.courses.first { it.id.term == grades.term && it.id.code == "DEMO105" }
        runOnMainSync { model.openExam(published.id, "midterm", online = false) }
        val detail = withTimeoutOrNull(8_000) { model.examDialog.first { it != null } }
        check(detail?.exam?.classAverage == 66.75 && detail.exam.weightPercent == 40.0) { "USB Demo önbellek ortalaması yanlış." }
        runOnMainSync { model.openExam(pending.id, "midterm", online = false) }
        val unavailable = withTimeoutOrNull(8_000) { model.examDialog.first { it?.course?.id == pending.id } }
        check(unavailable != null && unavailable.exam.classAverage == null) { "USB Demo açıklanmamış ortalaması yanlış." }
        runOnMainSync { model.setSimulator(true) }
        check(withTimeoutOrNull(8_000) { model.state.first { it.controls.simulator } } != null)
        check(withTimeoutOrNull(8_000) { model.examDialog.first { it == null }; true } == true)
        runOnMainSync { model.openExam(published.id, "midterm", online = false) }
        check(model.examDialog.value == null) { "USB Demo simülatörde sınav penceresi açık kaldı." }
        return "USB Demo: Room verisi ve pencere durumu cihazda doğrulandı; ekran hiyerarşisi erişilemedi."
    }

    private fun exerciseLiveExamAverages(): String = runBlocking {
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val starting = checkNotNull(withTimeoutOrNull(10_000) { model.state.first { it.ready } })
        val original = starting.preferences.active
        if (original is StudyAccount.Demo) return@runBlocking "Canlı OBS: Demo modu açık."
        val results = mutableListOf<String>()
        try {
            for (slot in AccountSlot.entries) {
                val account = starting.preferences.account(slot)
                if (account == null) {
                    results += "${slot.name}: kayıtlı canlı oturum yok."
                    continue
                }
                if (model.state.value.preferences.active != account) runOnMainSync { model.openNotificationGrades(slot) }
                var cached = withTimeoutOrNull(12_000) {
                    model.state.first { it.preferences.active == account &&
                        (it.cached.sync.lastSuccessAt != null || it.cached.sync.session != SessionStatus.UNKNOWN) }
                }
                if (cached == null || cached.cached.sync.session.requiresLogin) {
                    results += "${slot.name}: canlı oturum doğrulanamadı."
                    continue
                }
                if (slot == AccountSlot.SECONDARY) {
                    val notice = async(start = CoroutineStart.UNDISPATCHED) { model.events.first() }
                    runOnMainSync { model.refresh() }
                    withTimeoutOrNull(55_000) { notice.await() }
                    notice.cancel()
                    cached = model.state.value
                    if (cached.cached.sync.session.requiresLogin) {
                        results += "${slot.name}: canlı oturum yenilenmeli."
                        continue
                    }
                }
                val published = cached.cached.data.courses.sortedByDescending { it.id.term }
                    .flatMap { course -> course.exams.filter { it.score != null }.map { course to it } }
                val types = setOf(PublishedExam.MIDTERM, PublishedExam.FINAL, PublishedExam.MAKEUP, PublishedExam.EXCUSED_MAKEUP)
                val candidates = published.filter { it.second.hasDetail && it.second.id in types }.sortedBy { it.second.classAverage != null }
                    .distinctBy { it.second.id }.take(3)
                if (candidates.isEmpty()) {
                    results += "${slot.name}: açıklanmış sınav ${published.size}, bunların içinde kullanılabilir tetikleyici yok."
                    continue
                }
                var verified = 0
                var opened = 0
                for ((course, exam) in candidates) {
                    runOnMainSync {
                        model.setSimulator(false)
                        model.selectTerm(course.id.term)
                        model.selectTab(ObesTab.GRADES)
                    }
                    check(withTimeoutOrNull(8_000) { model.state.first { it.preferences.active == account &&
                        it.term == course.id.term && it.controls.tab == ObesTab.GRADES && !it.controls.simulator } } != null)
                    await("not listesi") { Unit.takeIf { find("Sınıf Ortalaması") == null } }
                    val tag = "${course.id.code.ifBlank { course.name }} ${exam.label} sınav detayı"
                    val node = find(tag) ?: runCatching { scrollTo(tag, safeDescription = "açıklanmış sınav denetimi") }.getOrNull()
                        ?: runCatching { scrollTo(tag, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
                            safeDescription = "açıklanmış sınav denetimi") }.getOrNull()
                        ?: continue
                    click(node, "açıklanmış sınav denetimi")
                    opened++
                    val detail = withTimeoutOrNull(25_000) {
                        model.examDialog.first { it?.course?.id == course.id && it.exam.id == exam.id && !it.loading &&
                            (it.exam.classAverage != null || it.notice != null) }
                    }
                    val average = detail?.exam?.classAverage
                    if (average != null) {
                        val expected = String.format(java.util.Locale.forLanguageTag("tr-TR"), "%.2f", average)
                        val rendered = runCatching {
                            await("canlı sınav penceresi") {
                                find("Sınıf Ortalaması")?.takeIf {
                                    find(expected) != null && (findPrefix("Sınıf ortalamasının ") != null ||
                                        find("Sınıf ortalamasıyla eşit") != null)
                                }
                            }
                        }.isSuccess
                        if (rendered) verified++
                    }
                    runOnMainSync { model.closeExam() }
                }
                results += if (verified > 0) "${slot.name}: açılan ${opened} açıklanmış sınavın ${verified} tanesinde ortalama ve fark ekranda doğrulandı."
                    else "${slot.name}: açıklanmış sınavların sayısal ortalaması ekranda doğrulanamadı."
            }
        } finally {
            val originalSlot = (original as? StudyAccount.Real)?.slot
            if (originalSlot != null && model.state.value.preferences.activeSlot != originalSlot) {
                runOnMainSync { model.openNotificationGrades(originalSlot) }
                withTimeoutOrNull(8_000) { model.state.first { it.preferences.active == original } }
            }
            runOnMainSync {
                model.closeExam()
                model.setSimulator(starting.controls.simulator)
                starting.controls.term?.let(model::selectTerm)
                model.selectTab(starting.controls.tab)
            }
        }
        results.joinToString("\n")
    }

    private fun verifyOfficialDno(): String = runBlocking {
        val expected = checkNotNull(expectedDno) { "Beklenen dönem ortalaması gerekli." }
        val period = AcademicPeriod.parse("", checkNotNull(expectedTerm) { "Beklenen dönem gerekli." })
        check(period.yearStart != null && period.season != 0) { "Geçerli bir dönem gerekli." }
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val initial = withTimeoutOrNull(10_000) { model.state.first { it.ready && !it.busy } }
            ?: error("OBES hazırlanamadı.")
        val account = initial.preferences.active as? StudyAccount.Real
        check(account?.slot == AccountSlot.PRIMARY) { "Birincil OBS hesabı gerekli." }
        runOnMainSync { model.selectTab(ObesTab.SUMMARY) }
        val summary = withTimeoutOrNull(5_000) { model.state.first { it.controls.tab == ObesTab.SUMMARY } }
            ?: error("Özet ekranı açılmadı.")
        val cooldown = summary.cached.sync.remainingCooldown(System.currentTimeMillis())
        if (cooldown > 0) kotlinx.coroutines.delay(cooldown + 100)
        val started = System.currentTimeMillis()
        runOnMainSync { model.refresh() }
        val settled = withTimeoutOrNull(75_000) {
            model.state.first {
                it.preferences.active == account && !it.busy &&
                    ((it.cached.sync.lastSuccessAt ?: 0L) >= started || it.cached.sync.session.requiresLogin)
            }
        } ?: error("OBS yenilemesi tamamlanmadı.")
        check(settled.cached.sync.session.requiresLogin.not()) { "OBS oturumunun süresi dolmuş." }
        val term = checkNotNull(settled.latestGradedTerm)
        val label = settled.cached.data.termLabels.getValue(term)
        val actual = AcademicPeriod.parse(term, label)
        check(actual.yearStart == period.yearStart && actual.season == period.season) { "Son dönem farklı." }
        check(settled.officialTermAverage(term) == expected && settled.termAverage(term) == expected) {
            "Son dönemin resmî ortalaması beklenen değerle eşleşmedi."
        }

        val expectedText = String.format(java.util.Locale.forLanguageTag("tr-TR"), "%.2f", expected)
        try {
            await("Özet ekranında resmî dönem ortalaması", timeoutMs = 8_000) {
                find("Son Kesinleşen Dönem Ortalaması")?.takeIf {
                    find(expectedText) != null && find("$label · Resmî transkript") != null
                }
            }
            runOnMainSync {
                model.selectTerm(term)
                model.selectTab(ObesTab.GRADES)
            }
            await("Notlar ekranında resmî dönem ortalaması", timeoutMs = 8_000) {
                find("Dönem Ortalaması")?.takeIf {
                    find(expectedText) != null && find("Resmî transkript") != null
                }
            }
        } finally {
            runOnMainSync { model.selectTab(ObesTab.SUMMARY) }
        }
        "Birincil hesap OBS yenilemesi sonrası ${period.fallbackLabel} dönem ortalaması Özet ve Notlar ekranlarında $expectedText."
    }

    private fun verifyOfficialAgno(): String = runBlocking {
        val expected = checkNotNull(expectedAgno) { "Beklenen AGNO değeri gerekli." }
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val initial = withTimeoutOrNull(10_000) { model.state.first { it.ready && !it.busy } }
            ?: error("OBES hazırlanamadı.")
        val account = initial.preferences.active as? StudyAccount.Real
        check(account?.slot == AccountSlot.PRIMARY) { "Birincil OBS hesabını açın." }
        val started = System.currentTimeMillis()
        runOnMainSync { model.selectTab(ObesTab.SUMMARY) }
        withTimeoutOrNull(5_000) { model.state.first { it.controls.tab == ObesTab.SUMMARY } }
        runOnMainSync { model.refresh() }
        val settled = withTimeoutOrNull(75_000) {
            model.state.first {
                it.preferences.active == account && !it.busy && (
                    (it.cached.officialAgnoSyncedAt ?: 0L) >= started ||
                        (it.cached.sync.lastSuccessAt ?: 0L) >= started ||
                        it.cached.sync.session.requiresLogin ||
                        (it.cached.sync.manualRetryAt ?: 0L) > started
                )
            }
        } ?: error("OBS yenilemesi tamamlanmadı.")
        check(settled.cached.sync.session.requiresLogin.not()) { "OBS oturumunun süresi dolmuş." }
        check((settled.cached.officialAgnoSyncedAt ?: 0L) >= started) { "Yenilemede resmî AGNO alınamadı." }
        check(settled.displayAgno == expected) { "Birincil hesapta OBS AGNO beklenen değerden farklı." }
        val year = expectedYear
        if (year != null) {
            check(settled.latestGradedYear == year && settled.officialAgnoAcademicYear == year && settled.yearAverage(year) == expected) {
                "Birincil hesabın yıl ortalaması beklenen resmî değerle eşleşmedi."
            }
        }
        val expectedText = String.format(java.util.Locale.forLanguageTag("tr-TR"), "%.2f", expected)
        val visible = withTimeoutOrNull(4_000) {
            while (find("Resmî OBS ortalaması") == null || find(expectedText) == null ||
                (year != null && (find("$year · Resmî OBS") == null ||
                    appNodes().count { it.text?.toString() == expectedText } < 2))) kotlinx.coroutines.delay(100)
            true
        } == true
        val metric = if (year == null) "AGNO" else "$year yıl ortalaması ve AGNO"
        if (visible) "Birincil hesapta $metric Özet ekranında $expectedText olarak doğrulandı."
        else "Birincil hesapta $metric cihazdaki Özet ekranı verisinde $expectedText olarak doğrulandı."
    }

    private fun exerciseLiveAgno(): String {
        val canReadWindow = runCatching {
            await("OBES ana ekranı", timeoutMs = 8_000) { find("Özet sekmesi") ?: find("Demo Modu ile İncele") }
        }.isSuccess
        if (!canReadWindow) return exerciseLiveAgnoRefreshAction()
        check(find("Özet sekmesi") != null && find("Demo Modu") == null) { "Aktif bir gerçek OBS hesabı gerekli." }
        click("Özet sekmesi")
        await("AGNO kartı") { find("Genel Ortalama (AGNO)") }
        click(scrollTo("Yenile"), "Yenile")
        val result = await("canlı yenilemenin sonu", timeoutMs = 65_000) {
            when {
                find("Veriler güncellendi.") != null -> "tamamlandı"
                find("Oturumu Yenile") != null || find("Demo Modu ile İncele") != null -> "oturum doğrulaması gerekli"
                findPrefix("OBS’ye ulaşılamadı") != null || findPrefix("Yenilemek için") != null -> "yenileme sonuçlanmadı"
                else -> null
            }
        }
        if (result != "tamamlandı") return "Canlı yenileme: $result."
        if (find("Genel Ortalama (AGNO)") == null) scrollTo("Genel Ortalama (AGNO)", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        val label = await("yenilenen AGNO kartı") { find("Genel Ortalama (AGNO)") }
        val box = Rect().also(label::getBoundsInScreen)
        val value = appNodes().any { node ->
            val text = node.text?.toString() ?: return@any false
            val bounds = Rect().also(node::getBoundsInScreen)
            text.matches(Regex("[0-4][,.][0-9]{2}")) && bounds.top >= box.bottom && bounds.left == box.left
        }
        return if (value) "Canlı yenileme tamamlandı, AGNO görünüyor." else "Canlı yenileme tamamlandı, AGNO alanı boş."
    }

    private fun exerciseLiveAgnoRefreshAction(): String = runBlocking {
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val initial = withTimeoutOrNull(10_000) { model.state.first { it.ready } }
        check(initial?.preferences?.active is StudyAccount.Real) { "Aktif bir gerçek OBS hesabı gerekli." }
        val notice = async(start = CoroutineStart.UNDISPATCHED) { model.events.first() }
        runOnMainSync { model.refresh() }
        val result = withTimeoutOrNull(65_000) { notice.await() }
        notice.cancel()
        if (result != ObesEvent.Message("Veriler güncellendi.")) {
            return@runBlocking "Ekran ağacı erişilemedi; Yenile eyleminden başarı yanıtı alınmadı."
        }
        val hasAgno = withTimeoutOrNull(3_000) { model.state.first { it.averages.overall != null } } != null
        if (hasAgno) "Ekran ağacı erişilemedi; Yenile eylemi tamamlandı ve yerel AGNO önbellekte var."
        else "Ekran ağacı erişilemedi; Yenile eylemi tamamlandı ve yerel AGNO alanı boş."
    }

    private fun exerciseUpdateCheck(): String {
        await("OBES hesabı") { find("Ayarlar") }
        click("Ayarlar")
        click(scrollTo("Güncelleştirmeleri denetle"), "Güncelleştirmeleri denetle")
        await<AccessibilityNodeInfo>("GitHub sürüm sonucu", timeoutMs = 25_000) {
            find("En güncel sürümdesiniz.")
        }
        return "Ayarlar ekranında canlı GitHub Releases denetimi En güncel sürümdesiniz sonucunu verdi."
    }

    private fun verifyUpdateArchive(): String {
        val version = checkNotNull(expectedUpdateVersion)
        val archive = targetContext.cacheDir.resolve("updates/test-candidate.apk")
        try {
            com.obes.app.data.update.verifyUpdateApk(targetContext, archive, version)
            val rejected = runCatching {
                com.obes.app.data.update.verifyUpdateApk(targetContext, archive, "0.0.0")
            }.exceptionOrNull() as? com.obes.app.data.update.AppUpdateException
            check(rejected?.reason == com.obes.app.data.update.AppUpdateError.INVALID_APK)
            val uri = androidx.core.content.FileProvider.getUriForFile(
                targetContext, "${targetContext.packageName}.updates", archive,
            )
            check(targetContext.contentResolver.openInputStream(uri)?.use { it.read() } == 'P'.code)
            return "Yeni, aynı imzalı OBES APK’sı ve kurulum paylaşımı doğrulandı. Sürümü farklı gösterilen APK reddedildi."
        } finally {
            archive.delete()
        }
    }

    private fun exercisePublicationImages(): String {
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val starting = runBlocking {
            checkNotNull(withTimeoutOrNull(10_000) { model.state.first { it.ready && !it.busy } })
        }
        check(starting.preferences.active is StudyAccount.Real)
        exerciseWorkspace()
        runOnMainSync { model.enterDemo() }
        try {
            await<AccessibilityNodeInfo>("sentetik Demo") { find("Demo Modu") }
            click("Özet sekmesi")
            await<AccessibilityNodeInfo>("Demo özeti") { find("Genel Ortalama (AGNO)") }
            capture("publication-demo-summary")
            click("Notlar sekmesi")
            await<AccessibilityNodeInfo>("Demo notları") { find("AGNO Simülatörü") }
            capture("publication-demo-grades")
            click("Program sekmesi")
            click("Pazartesi")
            await<AccessibilityNodeInfo>("Demo programı") { findPrefix("Derslik") }
            capture("publication-demo-schedule")
        } finally {
            runOnMainSync { model.exitDemo() }
            runBlocking {
                checkNotNull(withTimeoutOrNull(8_000) { model.state.first { it.preferences.demoProfile == null } })
            }
        }
        return "Sentetik Demo ekranları ve yalnızca bölüm seçicilerini içeren iki başlık hazır."
    }

    private fun exerciseWorkspace(checkLogin: Boolean = false): String {
        await("Bölüm geçişi") { findPrefix("Bölüm değiştir") ?: find("Demo Modu") }
        if (find("Demo Modu") != null) {
            click("Ayarlar")
            click(scrollTo("Demo Modunu Kapat"), "Demo Modunu Kapat")
        }

        fun workspaceButton(section: String) = await("$section menü düğmesi") {
            find("Bölüm değiştir, $section")
        }

        fun openSection(current: String, destination: String) {
            click(workspaceButton(current), "Bölüm değiştir")
            await("iki bölüm seçeneği") {
                find("Birincil Bölüm")?.takeIf { find("İkincil Bölüm") != null }
            }
            click(destination)
            workspaceButton(destination)
        }

        await("bölüm menüsü") { findPrefix("Bölüm değiştir") }
        if (find("Bölüm değiştir, İkincil Bölüm") != null) openSection("İkincil Bölüm", "Birincil Bölüm")
        lateinit var model: ObesViewModel
        runOnMainSync { model = ViewModelProvider(activity as MainActivity)[ObesViewModel::class.java] }
        val accounts = model.state.value.preferences
        val primaryAccount = accounts.account(AccountSlot.PRIMARY)
        val secondaryAccount = accounts.account(AccountSlot.SECONDARY)
        val primaryScreen = if (primaryAccount == null) "Öğrenci Bilgi Sistemi" else "Özet sekmesi"
        val primary = await("birincil bölüm") { find(primaryScreen) }
        if (primaryAccount != null) {
            checkAcademicTabs()
            val menuBounds = Rect().also(workspaceButton("Birincil Bölüm")::getBoundsInScreen)
            val summaryBounds = Rect().also(primary::getBoundsInScreen)
            val settingsBounds = Rect().also(checkNotNull(find("Ayarlar"))::getBoundsInScreen)
            check(menuBounds.bottom < summaryBounds.top && menuBounds.centerX() > settingsBounds.centerX()) {
                "Bölüm menüsü sağ üstte görünmüyor."
            }
            trace("Sağ üst bölüm menüsü ve beş alt sekme doğrulandı.")
        }

        openSection("Birincil Bölüm", "İkincil Bölüm")
        val needsLogin = secondaryAccount == null
        await<AccessibilityNodeInfo>("ikincil bölüm") { find(if (needsLogin) "Öğrenci Bilgi Sistemi" else "Özet sekmesi") }
        check(model.state.value.preferences.active == secondaryAccount)
        trace(if (needsLogin) "İkincil Bölüm giriş ekranı açıldı." else "Kayıtlı İkincil Bölüm hesabı açıldı.")
        if (checkLogin) {
            check(needsLogin) { "İkincil hesap zaten açık." }
            val challenge = runBlocking {
                withTimeoutOrNull(20_000) {
                    model.nativeLogin.first { it.target?.slot == AccountSlot.SECONDARY && (it.image != null || it.error != null) }
                }
            }
            check(challenge?.image != null) { "İkincil Bölüm güvenlik görseli otomatik yüklenmedi." }
            scrollTo("OBS güvenlik görseli")
            check(!loginButton().isEnabled) { "Boş giriş formunda düğme etkin." }
            fillLoginField("Öğrenci numarası / Kullanıcı adı", "fixture-user", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            fillLoginField("Parola", "fixture-password", AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            fillLoginField("Görseldeki güvenlik kodu", "1234", AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            check(loginButton().isEnabled) { "Tamamlanan ikincil giriş formunda düğme etkinleşmedi." }
        } else if (!needsLogin) {
            checkAcademicTabs()
            if (flow == "publication-images") capturePublicationHeader("secondary", workspaceButton("İkincil Bölüm"))
        }

        openSection("İkincil Bölüm", "Birincil Bölüm")
        await<AccessibilityNodeInfo>("birincil bölüme dönüş") { find(primaryScreen) }
        check(model.state.value.preferences.active == primaryAccount)
        check(model.state.value.preferences.account(AccountSlot.SECONDARY) == secondaryAccount)
        if (flow == "publication-images") capturePublicationHeader("primary", workspaceButton("Birincil Bölüm"))
        return when {
            checkLogin -> "Sağ üst menüden İkincil Bölüm girişi, otomatik güvenlik görseli, giriş düğmesi ve Birincil Bölüme dönüş doğrulandı."
            needsLogin -> "Sağ üst menüden İkincil Bölüm giriş ekranına geçiş ve Birincil Bölüme dönüş doğrulandı."
            else -> "Sağ üst menüden iki açık hesap arasında geçiş ve beş alt sekme doğrulandı."
        }
    }

    private fun checkAcademicTabs() {
        listOf("Özet", "Notlar", "Program", "Devamsızlık", "Duyurular").forEach {
            await<AccessibilityNodeInfo>("alt gezinme") { find("$it sekmesi") }
        }
        check(find("İkincil Bölüm sekmesi") == null)
    }

    private fun loginButton(): AccessibilityNodeInfo {
        val label = scrollTo("Giriş Yap")
        return checkNotNull(generateSequence(label) { it.parent }
            .takeWhile { it.packageName?.toString() == targetContext.packageName }
            .firstOrNull { it.isClickable }) { "Giriş Yap düğmesinin erişilebilirlik öğesi bulunamadı." }
    }

    private fun fillLoginField(label: String, value: String, direction: Int) {
        val node = scrollTo(label, direction)
        val field = generateSequence(node) { it.parent }.take(3)
            .takeWhile { it.packageName?.toString() == targetContext.packageName }
            .firstOrNull { it.isEditable } ?: error("OBES giriş alanı düzenlenemedi ($label).")
        val text = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text)) { "OBES giriş alanı doldurulamadı ($label)." }
        waitForIdleSync()
    }

    private fun exerciseSecondaryCaptcha(): String = runBlocking {
        val services = EntryPoints.get(targetContext.applicationContext, SecondaryCaptchaTestEntryPoint::class.java)
        val profile = services.profiles().load().first { it.nativeLogin != null }
        val attempt = withTimeoutOrNull(20_000) { services.login().prepare(profile, AccountSlot.SECONDARY) }
            ?: error("İkincil Bölüm güvenlik görseli zamanında yüklenmedi.")
        check(attempt.slot == AccountSlot.SECONDARY)
        check(attempt.fields.any { it.first == "__VIEWSTATE" && it.second.isNotBlank() })
        val bitmap = checkNotNull(BitmapFactory.decodeByteArray(attempt.image, 0, attempt.image.size)) {
            "İkincil Bölüm güvenlik görseli okunamadı."
        }
        bitmap.recycle()
        check(nativeLoginBlockReason(false, false, true, "", "", "") != null)
        check(nativeLoginBlockReason(false, false, true, "fixture", "fixture", "1234") == null)
        "İkincil Bölüm için canlı güvenlik görseli, WebForms oturumu ve giriş düğmesi mantığı cihazda doğrulandı."
    }

    private fun exerciseNativeLogin() {
        await { find("Parola") ?: find("Ayarlar") }
        val openedFromSettings = find("Ayarlar") != null
        if (openedFromSettings) {
            click("Ayarlar")
            click(scrollTo("Giriş ekranını aç"), "Giriş ekranını aç")
        }
        await("kullanıcı adı alanı") { find("Öğrenci numarası / Kullanıcı adı") }
        await("otomatik yüklenen OBS güvenlik görseli", timeoutMs = 15_000) { find("OBS güvenlik görseli") }
        click("Parolayı göster")
        click("Parolayı gizle")
        val consent = scrollTo("Giriş bilgilerimi şifreli sakla")
        check(consent.isCheckable && !consent.isChecked) { "Kimlik kasası varsayılan olarak kapalı görünmedi." }
        click(scrollTo("Güvenlik görselini yenile", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD), "Güvenlik görselini yenile")
        await("OBS güvenlik görseli", timeoutMs = 15_000) { find("OBS güvenlik görseli") }
        scrollTo("Görseldeki güvenlik kodu")
        scrollTo("Tarayıcı / e-Devlet ile Giriş (WebView)")
        scrollTo("Demo Modu ile İncele")
        if (openedFromSettings) click(scrollTo("Kayıtlı verilere dön"), "Kayıtlı verilere dön")
    }

    private fun exerciseDemo() {
        val entry = await { find("Demo Modu ile İncele") ?: find("Demo Modu") }
        if (entry.text?.toString() == "Demo Modu ile İncele" ||
            entry.contentDescription?.toString() == "Demo Modu ile İncele") {
            click(entry)
        } else {
            click("Ayarlar")
            click("Demo Modunu Kapat")
            click("Demo Modu ile İncele")
        }
        await("Özet kartı") { find("Genel Ortalama (AGNO)") }
        capture("overview")

        click("Notlar sekmesi")
        click("AGNO Simülatörü")
        waitForIdleSync()
        if (projectedValue() == null) scrollTo("Simüle AGNO ", prefix = true)
        val original = projectedGrade()
        capture("grades")
        trace("Simülatör açıldı $original")
        scrollTo("DEMO101 harf notu seç")
        click("DEMO101 harf notu seç")
        click("AA")
        trace("DEMO101 için AA seçildi")
        scrollTo("Sıfırla", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        if (projectedValue() == null) scrollTo("Simüle AGNO ", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, prefix = true)
        val updated = await("AGNO tahmin değişimi ($original)") { projectedValue()?.takeIf { it != original } }
        check(updated != original) { "Simülasyon AGNO değerini güncellemedi." }
        click("Sıfırla")
        await("AGNO sıfırlama") { projectedValue()?.takeIf { it == original } }
        trace("AGNO değişimi ve sıfırlama doğrulandı $updated")

        click("Program sekmesi")
        click("Pazartesi")
        await("Program dersliği") { findPrefix("Derslik") }
        capture("schedule")

        click("Devamsızlık sekmesi")
        await("Devamsızlık dersi") { find("Matematik Temelleri") }
        capture("attendance")

        click("Ayarlar")
        await("Ayarlar görünümü") { find("Görünüm") }
        val currentTheme = await("yerel tema tercihi") { activeTheme() }
        click("Tema seç")
        click("Açık")
        await("Açık tema") { activeTheme()?.takeIf { it == "Açık" } }
        capture("settings")
        click("Tema seç")
        click("AMOLED Saf Siyah")
        await("AMOLED tema") { activeTheme()?.takeIf { it == "AMOLED Saf Siyah" } }
        val blackShare = capture("amoled")
        check(blackShare > 0.25) { "AMOLED ekranında saf siyah arka plan doğrulanamadı." }
        click("Tema seç")
        click(currentTheme)
    }

    private fun activeTheme(): String? {
        val file = File(targetContext.noBackupFilesDir, "local-preferences.json")
        if (!file.exists()) return null
        return when (JSONObject(file.readText()).optString("theme", "SYSTEM")) {
            "SYSTEM" -> "Sistem"
            "LIGHT" -> "Açık"
            "DARK" -> "Koyu"
            "AMOLED" -> "AMOLED Saf Siyah"
            else -> null
        }
    }

    private fun projectedValue(): String? = appNodes().mapNotNull { it.contentDescription?.toString() }
        .firstOrNull { it.startsWith("Simüle AGNO ") }

    private fun projectedGrade(): String = await("Simüle AGNO metriği") { projectedValue() }

    private fun click(label: String) {
        val node = await(label) { find(label) }
        click(node, label)
    }

    private fun click(node: AccessibilityNodeInfo, label: String = "Demo girişi") {
        var target: AccessibilityNodeInfo? = node
        while (target != null && target.packageName?.toString() == targetContext.packageName) {
            if (target.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } &&
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            target = target.parent
        }
        val root = automation.rootInActiveWindow
        val bounds = Rect().also(node::getBoundsInScreen)
        val window = Rect().also { root?.getBoundsInScreen(it) }
        check(root?.packageName?.toString() == targetContext.packageName &&
            node.packageName?.toString() == targetContext.packageName &&
            !bounds.isEmpty && window.contains(bounds.centerX(), bounds.centerY())) {
            "OBES kontrolü tıklanamadı ($label)."
        }
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            sendTouch(time, action, bounds.exactCenterX(), bounds.exactCenterY(), label)
        }
    }

    private fun scrollTo(
        label: String,
        direction: Int = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
        prefix: Boolean = false,
        safeDescription: String = label,
    ): AccessibilityNodeInfo {
        fun locate() = if (prefix) findPrefix(label) else find(label)
        repeat(8) {
            locate()?.let { return it }
            val alternative = if (direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
            else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
            val scrolled = appNodes().any { node ->
                node.actionList.any { (it.id == direction || it.id == alternative) && node.performAction(it.id) }
            }
            if (!scrolled) swipe(direction, safeDescription)
            SystemClock.sleep(340)
        }
        return await(safeDescription, read = ::locate)
    }

    private fun swipe(direction: Int, label: String) {
        val root = await("OBES kaydırma alanı ($label)") {
            automation.rootInActiveWindow?.takeIf { it.packageName?.toString() == targetContext.packageName }
        }
        val bounds = Rect().also(root::getBoundsInScreen)
        val x = bounds.exactCenterX()
        val upper = bounds.top + bounds.height() * 0.40f
        val lower = bounds.top + bounds.height() * 0.72f
        val forward = direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val start = if (forward) lower else upper
        val end = if (forward) upper else lower
        val time = SystemClock.uptimeMillis()
        sendTouch(time, MotionEvent.ACTION_DOWN, x, start, label)
        for (index in 1..8) {
            SystemClock.sleep(20)
            sendTouch(time, MotionEvent.ACTION_MOVE, x, start + (end - start) * index / 8, label)
        }
        sendTouch(time, MotionEvent.ACTION_UP, x, end, label)
    }

    private fun sendTouch(start: Long, action: Int, x: Float, y: Float, label: String) {
        val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(automation.injectInputEvent(event, true)) { "OBES dokunması gönderilemedi ($label)." }
        } finally {
            event.recycle()
        }
    }

    private fun trace(label: String) {
        sendStatus(0, Bundle().apply { putString("stream", "$label\n") })
    }

    private fun find(label: String): AccessibilityNodeInfo? {
        val nodes = appNodes().toList()
        return nodes.firstOrNull { it.contentDescription?.toString() == label }
            ?: nodes.firstOrNull { it.text?.toString() == label }
    }

    private fun findPrefix(prefix: String): AccessibilityNodeInfo? =
        appNodes().firstOrNull {
            it.contentDescription?.toString()?.startsWith(prefix) == true ||
                it.text?.toString()?.startsWith(prefix) == true
        }

    private fun appNodes(): Sequence<AccessibilityNodeInfo> {
        val active = sequenceOf(automation.rootInActiveWindow).filterNotNull()
        val windows = automation.windows.asSequence().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root }
        return (active + windows).filter { it.packageName?.toString() == targetContext.packageName }
            .distinctBy { it.windowId }.flatMap(::descendants).filter { it.isVisibleToUser }
    }

    private fun descendants(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        nodes.add(root)
        while (nodes.isNotEmpty()) {
            val node = nodes.removeFirst()
            if (node.packageName?.toString() != targetContext.packageName) continue
            yield(node)
            for (index in 0 until node.childCount) node.getChild(index)?.let(nodes::add)
        }
    }

    private fun <T : Any> await(label: String = "ekran durumu", timeoutMs: Long = 5_000, read: () -> T?): T {
        val until = SystemClock.uptimeMillis() + timeoutMs
        do {
            read()?.let { return it }
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < until)
        error("Beklenen OBES ekran durumu görülmedi ($label).")
    }

    private fun capturePublicationHeader(name: String, switcher: AccessibilityNodeInfo) {
        val button = Rect().also(switcher::getBoundsInScreen)
        val appBar = Rect()
        runOnMainSync {
            val decor = activity.window.decorView
            val origin = IntArray(2)
            decor.getLocationOnScreen(origin)
            appBar.set(0, button.top - origin[1], decor.width, button.bottom - origin[1])
        }
        capture("publication-$name", appBar)
    }

    private fun capture(name: String, source: Rect? = null): Double {
        waitForIdleSync()
        val completion = CountDownLatch(1)
        lateinit var bitmap: Bitmap
        var copied = false
        runOnMainSync {
            val window = activity.window
            val decor = window.decorView
            check(decor.hasWindowFocus()) { "OBES penceresi odakta değil." }
            bitmap = Bitmap.createBitmap(source?.width() ?: decor.width, source?.height() ?: decor.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, source, bitmap, { result ->
                copied = result == PixelCopy.SUCCESS
                completion.countDown()
            }, Handler(Looper.getMainLooper()))
        }
        check(completion.await(4, TimeUnit.SECONDS) && copied) { "OBES pencere görüntüsü alınamadı." }
        try {
            val output = File(targetContext.filesDir, "demo-e2e").apply { mkdirs() }
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            var black = 0
            var total = 0
            for (y in 0 until bitmap.height step 12) for (x in 0 until bitmap.width step 12) {
                if (bitmap.getPixel(x, y) == Color.BLACK) black++
                total++
            }
            return black.toDouble() / total
        } finally {
            bitmap.recycle()
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SecondaryCaptchaTestEntryPoint {
    fun profiles(): UniversityProfiles
    fun login(): ProlizDirectLoginClient
}
