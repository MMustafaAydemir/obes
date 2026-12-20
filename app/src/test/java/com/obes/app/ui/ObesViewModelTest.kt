package com.obes.app.ui

import androidx.lifecycle.viewModelScope
import com.obes.app.data.profile.LocalPreferencesStore
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.WebFormsPage
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.data.remote.ProlizDirectLoginClient
import com.obes.app.data.remote.NativeLoginAttempt
import com.obes.app.data.remote.InvalidChallengeException
import com.obes.app.data.remote.InvalidCredentialsException
import com.obes.app.data.remote.NativeLoginException
import com.obes.app.data.remote.NativeLoginFailure
import com.obes.app.data.remote.reportSyncDiagnostic
import com.obes.app.data.samsunProfile
import com.obes.app.data.session.ObsCookieStore
import com.obes.app.data.session.PersistentCookieJar
import com.obes.app.data.session.EncryptedCredentialStore
import com.obes.app.data.session.NativeSessionRenewal
import com.obes.app.data.session.WebViewCookieImporter
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.LocalPreferences
import com.obes.app.domain.profile.ThemeMode
import com.obes.app.domain.profile.UniversityProfiles
import io.mockk.*
import java.net.UnknownHostException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ObesViewModelTest {
    private val profile = samsunProfile()
    private val real = StudyAccount.Real(profile.id, "local-account")
    private val demo = StudyAccount.Demo(profile.id)
    private val id = CourseId("20261", "DEMO101", "1")
    private val actual = AcademicSnapshot(
        courses = listOf(Course(id, "Matematik Temelleri", 3.0, grade = PublishedGrade(letter = "BB"))),
        termLabels = mapOf(id.term to "Güz"),
    )
    private val preferences = MutableStateFlow(LocalPreferences(accountProfile = profile.id, accountId = real.localId))
    private val cache = MutableStateFlow(CachedAcademics(actual))
    private val repo = mockk<AcademicRepository>()
    private val importer = mockk<WebViewCookieImporter>()
    private val cookieStore = mockk<ObsCookieStore>()
    private val clients = mockk<ObsClientFactory>()
    private val direct = mockk<ProlizDirectLoginClient>()
    private val credentials = mockk<EncryptedCredentialStore>(relaxed = true)
    private val renewal = mockk<NativeSessionRenewal>()
    private var createdModel: ObesViewModel? = null

    @Test
    fun `only a confirmed empty average is reported as unpublished`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val exam = PublishedExam("vize maz", "Vize Maz.", score = 70.0)
            val course = actual.courses.single().copy(exams = listOf(exam))
            cache.value = CachedAcademics(actual.copy(courses = listOf(course)))
            coEvery { repo.fetchExamAverage(real, profile, id, exam.id, false) } returnsMany listOf(
                ExamAverageResult.NotFound, ExamAverageResult.Unavailable(SyncErrorCode.EXAM_AVG_PARSE_MISS),
                ExamAverageResult.Unpublished,
            )
            val viewModel = model()
            runCurrent()
            viewModel.selectTab(ObesTab.GRADES)
            runCurrent()
            for (message in listOf("istatistiklerine ulaşılamadı", "şu anda alınamadı", "henüz açıklanmamış")) {
                viewModel.openExam(id, exam.id, online = true)
                runCurrent()
                assertTrue(viewModel.examDialog.value?.notice?.contains(message) == true)
            }
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `connection failure offers retry and waits for the manual cooldown before reloading`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val exam = PublishedExam(PublishedExam.MIDTERM, "Vize", score = 70.0)
            val course = actual.courses.single().copy(exams = listOf(exam))
            cache.value = CachedAcademics(actual.copy(courses = listOf(course)))
            coEvery { repo.fetchExamAverage(real, profile, id, exam.id, false) } returns
                ExamAverageResult.Unavailable(SyncErrorCode.NETWORK_TIMEOUT)
            coEvery { repo.fetchExamAverage(real, profile, id, exam.id, true) } returnsMany
                listOf(ExamAverageResult.Cooldown(750), ExamAverageResult.Updated)
            val viewModel = model()
            runCurrent()
            viewModel.selectTab(ObesTab.GRADES)
            runCurrent()
            viewModel.openExam(id, exam.id, online = true)
            runCurrent()
            assertEquals("Sınıf ortalaması alınamadı (bağlantı hatası)", viewModel.examDialog.value?.notice)
            assertTrue(checkNotNull(viewModel.examDialog.value).connectionError)
            assertNull(viewModel.examDialog.value?.exam?.classAverage)

            viewModel.refreshExam(online = true)
            runCurrent()
            coVerify(exactly = 1) { repo.fetchExamAverage(real, profile, id, exam.id, true) }
            assertTrue(checkNotNull(viewModel.examDialog.value).loading)
            cache.value = CachedAcademics(actual.copy(courses = listOf(course.copy(exams = listOf(exam.copy(classAverage = 61.25))))))
            advanceTimeBy(750)
            runCurrent()
            coVerify(exactly = 2) { repo.fetchExamAverage(real, profile, id, exam.id, true) }
            assertFalse(checkNotNull(viewModel.examDialog.value).connectionError)
            assertEquals(61.25, viewModel.examDialog.value?.exam?.classAverage)
            assertNull(viewModel.examDialog.value?.notice)
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `exam dialog reads Room offline closes and leaves simulator predictions out of cached exams`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val exam = PublishedExam(PublishedExam.MIDTERM, "Vize", 70.0, 40.0, 63.45, hasDetail = true)
            val course = actual.courses.single().copy(exams = listOf(exam))
            cache.value = CachedAcademics(actual.copy(courses = listOf(course)))
            val viewModel = model()
            runCurrent()
            viewModel.selectTab(ObesTab.GRADES)
            runCurrent()
            viewModel.openExam(id, exam.id, online = false)
            runCurrent()
            assertEquals(course, viewModel.examDialog.value?.course)
            assertEquals(exam, viewModel.examDialog.value?.exam)
            assertFalse(checkNotNull(viewModel.examDialog.value).loading)
            viewModel.closeExam()
            runCurrent()
            assertNull(viewModel.examDialog.value)

            viewModel.openExam(id, exam.id, online = true)
            runCurrent()
            coVerify(exactly = 0) { repo.fetchExamAverage(any(), any(), any(), any(), any()) }
            viewModel.setSimulator(true)
            runCurrent()
            assertNull(viewModel.examDialog.value)
            viewModel.predict(id, GradePrediction.Scores(midterm = 100.0, midtermWeight = 40.0, finalWeight = 60.0))
            viewModel.openExam(id, exam.id, online = true)
            runCurrent()
            assertNull(viewModel.examDialog.value)
            assertEquals(exam, cache.value.data.courses.single().exams.single())
            coVerify(exactly = 0) { repo.refresh(any(), any(), any()) }
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `lazy dialog follows Room updates and a closed dialog cancels its request`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val exam = PublishedExam(PublishedExam.FINAL, "Final", score = 70.0, hasDetail = true)
            val course = actual.courses.single().copy(exams = listOf(exam))
            cache.value = CachedAcademics(actual.copy(courses = listOf(course)))
            val pending = CompletableDeferred<ExamAverageResult>()
            coEvery { repo.fetchExamAverage(real, profile, id, exam.id, false) } coAnswers { pending.await() }
            val viewModel = model()
            runCurrent()
            viewModel.selectTab(ObesTab.GRADES)
            runCurrent()
            viewModel.openExam(id, exam.id, online = true)
            runCurrent()
            assertTrue(checkNotNull(viewModel.examDialog.value).loading)
            val fetched = exam.copy(classAverage = 62.75)
            cache.value = CachedAcademics(actual.copy(courses = listOf(course.copy(exams = listOf(fetched)))))
            pending.complete(ExamAverageResult.Updated)
            runCurrent()
            assertEquals(fetched, viewModel.examDialog.value?.exam)
            assertFalse(checkNotNull(viewModel.examDialog.value).loading)

            var cancelled = false
            coEvery { repo.fetchExamAverage(real, profile, id, exam.id, true) } coAnswers {
                try {
                    CompletableDeferred<ExamAverageResult>().await()
                } finally {
                    cancelled = true
                }
            }
            viewModel.refreshExam(online = true)
            runCurrent()
            viewModel.selectTab(ObesTab.SUMMARY)
            runCurrent()
            assertTrue(cancelled)
            assertNull(viewModel.examDialog.value)
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `demo mode presents its own snapshot then returns to the prior Room account`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val viewModel = model()
            val destination = mutableListOf<ObesEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { destination += it } }
            runCurrent()
            assertEquals(real, viewModel.state.value.preferences.active)
            viewModel.enterDemo()
            runCurrent()
            assertEquals(demo, viewModel.state.value.preferences.active)
            assertTrue(viewModel.state.value.cached.data.courses.isEmpty())
            assertEquals(ObesEvent.ShowHome, destination.last())
            viewModel.exitDemo()
            runCurrent()
            assertEquals(real, viewModel.state.value.preferences.active)
            assertEquals(actual, viewModel.state.value.cached.data)
            coVerify(exactly = 0) { repo.refresh(any(), any(), any()) }
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `switching and signing out secondary keeps primary simulation and academic data`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val secondary = StudyAccount.Real(profile.id, AccountSlot.SECONDARY.accountId("other"))
            preferences.value = preferences.value.withAccount(AccountSlot.SECONDARY, secondary)
            val secondaryJar = mockk<com.obes.app.data.session.PersistentCookieJar>(relaxed = true)
            every { cookieStore.open(profile, secondary.localId) } returns secondaryJar
            val vm = model()
            every { repo.observe(secondary) } returns flowOf(CachedAcademics())
            runCurrent()
            vm.predict(id, GradePrediction.Letter("AA"))
            vm.selectWorkspace(AccountSlot.SECONDARY)
            runCurrent()
            assertEquals(secondary, vm.state.value.preferences.active)
            assertTrue(vm.state.value.cached.data.courses.isEmpty())
            assertTrue(vm.state.value.controls.predictions.predictions.isEmpty())
            vm.signOut()
            runCurrent()
            coVerifyOrder { repo.endSession(secondary); credentials.clearFor(secondary); secondaryJar.clearSession() }
            coVerify(exactly = 0) { credentials.clearFor(real); repo.clearCache(real); repo.endSession(real) }
            verify(exactly = 0) { cookieStore.open(profile, real.localId) }
            assertEquals(real, preferences.value.account(AccountSlot.PRIMARY))
            vm.selectWorkspace(AccountSlot.PRIMARY)
            runCurrent()
            assertEquals(actual, vm.state.value.cached.data)
            assertEquals(GradePrediction.Letter("AA"), vm.state.value.controls.predictions.predictions[id])
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `expiry and cooldown messages leave cached grades available while simulation stays in memory`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val viewModel = model()
            val notices = mutableListOf<ObesEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { notices += it } }
            coEvery { repo.refresh(real, profile, SyncTrigger.MANUAL) } returns SyncResult.Cooldown(1_001)
            runCurrent()
            cache.value = CachedAcademics(actual, SyncStatus(session = SessionStatus.EXPIRED))
            runCurrent()
            assertEquals(SessionStatus.EXPIRED, viewModel.state.value.cached.sync.session)
            viewModel.refresh()
            viewModel.setSimulator(true)
            viewModel.predict(id, GradePrediction.Letter("AA"))
            viewModel.setTheme(ThemeMode.AMOLED)
            runCurrent()
            val state = viewModel.state.value
            assertTrue(state.controls.simulator)
            assertEquals(4.0, GpaCalculator(profile.grading).simulate(actual.courses, state.controls.predictions).projected.overall.value)
            assertEquals(ThemeMode.AMOLED, state.preferences.theme)
            assertEquals(actual, state.cached.data)
            assertEquals(ObesEvent.Message("Yenilemek için 2 saniye bekleyin."), notices.last())
            viewModel.resetPredictions()
            runCurrent()
            assertTrue(viewModel.state.value.controls.predictions.predictions.isEmpty())
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `notification launch selects the grades tab and returns to academic home`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val viewModel = model()
            val navigation = mutableListOf<ObesEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.events.collect { navigation += it }
            }
            runCurrent()
            viewModel.selectTab(ObesTab.SETTINGS)
            viewModel.openNotificationGrades()
            runCurrent()
            assertEquals(ObesTab.GRADES, viewModel.state.value.controls.tab)
            assertEquals(listOf(ObesEvent.ShowHome), navigation)
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `login success checks only configured HTTPS OBS destinations`() {
        val landing = profile.resolvePath(checkNotNull(profile.loginSuccessPath))
        assertTrue(profile.isLoginDestination("$landing?from=login"))
        assertTrue(profile.isLoginDestination(checkNotNull(profile.pageUrl("grades"))))
        assertFalse(profile.isLoginDestination(profile.loginUrl))
        assertFalse(profile.isLoginDestination(landing.replace(profile.baseUrl, "https://identity.example")))
        assertFalse(profile.isLoginDestination(landing.replace("https:", "http:")))
    }

    @Test
    fun `the WebView remains open until the first protected page passes verification`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val landing = profile.resolvePath(checkNotNull(profile.sessionRefererPath))
            val agent = "Android WebView Test"
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val completed = CompletableDeferred<Boolean>()
            val client = mockk<WebFormsPostBackClient>()
            val oldJar = mockk<PersistentCookieJar>()
            every { clients.create(profile, any()) } returns client
            coEvery { importer.import(profile, any(), landing, agent) } returns true
            coEvery { client.open("grades") } coAnswers {
                started.complete(Unit)
                release.await()
                mockk<WebFormsPage>()
            }
            coEvery { repo.markSignedIn(any()) } just Runs
            coEvery { repo.refresh(any(), profile, SyncTrigger.BACKGROUND) } returns SyncResult.Updated(emptyList())
            every { cookieStore.open(profile, real.localId) } returns oldJar
            coEvery { oldJar.clearSession() } just Runs
            val viewModel = model()
            runCurrent()
            viewModel.signIn(profile, landing, agent) { completed.complete(it) }
            started.await()
            assertFalse(completed.isCompleted)
            coVerify(exactly = 0) { repo.markSignedIn(any()) }
            release.complete(Unit)
            assertTrue(completed.await())
            runCurrent()
            coVerify(exactly = 1) { repo.markSignedIn(any()) }
        } finally {
            releaseModel()
        }
    }

    @Test
    fun `secondary login prepares once and survives disposal of a former login form while primary stays active`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockkStatic(::reportSyncDiagnostic)
        try {
            every { reportSyncDiagnostic(any()) } just Runs
            val primary = challenge(1)
            val secondary = challenge(2)
            val pendingCaptcha = CompletableDeferred<NativeLoginAttempt>()
            val submitStarted = CompletableDeferred<String>()
            val releaseSubmit = CompletableDeferred<Unit>()
            val synced = CompletableDeferred<StudyAccount.Real>()
            val protected = mockk<WebFormsPostBackClient>()
            val target = AccountSlot.SECONDARY
            coEvery { direct.prepare(profile) } returns primary
            coEvery { direct.prepare(profile, target) } coAnswers { pendingCaptcha.await() }
            coEvery { direct.signIn(secondary, any(), "fixture-user", "fixture-secret", "fixture-code") } coAnswers {
                submitStarted.complete(secondArg())
                releaseSubmit.await()
            }
            every { clients.create(profile, any()) } returns protected
            coEvery { protected.open("grades") } returns mockk()
            coEvery { repo.markSignedIn(any()) } just Runs
            coEvery { repo.refresh(any(), profile, SyncTrigger.BACKGROUND) } coAnswers {
                synced.complete(firstArg())
                SyncResult.Updated(emptyList())
            }

            val vm = model()
            val oldOwner = Any()
            val temporaryOwner = Any()
            val loginOwner = Any()
            runCurrent()
            vm.attachNativeLogin(oldOwner, AccountSlot.PRIMARY, profile.id)
            runCurrent()
            vm.selectWorkspace(target)
            runCurrent()
            assertTrue(vm.nativeLogin.value.loading)
            assertEquals(NativeLoginTarget(target, profile.id), vm.nativeLogin.value.target)
            assertEquals(real, preferences.value.account(AccountSlot.PRIMARY))
            vm.attachNativeLogin(temporaryOwner, target, profile.id)
            vm.attachNativeLogin(loginOwner, target, profile.id)
            vm.detachNativeLogin(oldOwner)
            vm.detachNativeLogin(temporaryOwner)
            pendingCaptcha.complete(secondary)
            runCurrent()
            assertArrayEquals(byteArrayOf(2), vm.nativeLogin.value.image)
            assertFalse(vm.nativeLogin.value.loading)

            vm.signInNative("fixture-user", "fixture-secret", "fixture-code", false, target, profile.id)
            assertTrue(submitStarted.await().startsWith("secondary:"))
            runCurrent()
            assertTrue(vm.state.value.busy)
            releaseSubmit.complete(Unit)
            val authenticated = synced.await()
            runCurrent()
            assertEquals(target, authenticated.slot)
            assertEquals(authenticated, preferences.value.account(target))
            assertEquals(real, preferences.value.account(AccountSlot.PRIMARY))
            coVerify(exactly = 1) { direct.prepare(profile, target) }
            coVerify(exactly = 1) { repo.markSignedIn(authenticated) }
            coVerify(exactly = 0) { repo.markSignedIn(real); repo.clearCache(real); credentials.clearFor(real) }
            verify(exactly = 0) { cookieStore.open(profile, real.localId) }
            verify {
                reportSyncDiagnostic(match { it.line() == "code=DIRECT_LOGIN_CAPTCHA_READY slot=SECONDARY" })
                reportSyncDiagnostic(match { it.line() == "code=DIRECT_LOGIN_TRIGGERED slot=SECONDARY" })
            }
        } finally {
            unmockkStatic(::reportSyncDiagnostic)
            releaseModel()
        }
    }

    @Test
    fun `login button explains missing CAPTCHA and form fields and enables a complete form`() {
        assertTrue(nativeLoginBlockReason(false, false, false, "user", "secret", "123")!!.contains("güvenlik görseli"))
        assertTrue(nativeLoginBlockReason(false, false, true, " ", "secret", "")!!.contains("Kullanıcı adı"))
        assertNotNull(nativeLoginBlockReason(true, false, true, "user", "secret", "123"))
        assertNotNull(nativeLoginBlockReason(false, true, true, "user", "secret", "123"))
        assertNull(nativeLoginBlockReason(false, false, true, "user", "secret", "123"))
    }

    @Test
    fun `rejected security code loads a fresh image without resubmitting credentials`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockkStatic(::reportSyncDiagnostic)
        every { reportSyncDiagnostic(any()) } just Runs
        try {
            val attempt = mockk<NativeLoginAttempt>()
            val fresh = mockk<NativeLoginAttempt>()
            every { attempt.profile } returns profile
            every { attempt.image } returns byteArrayOf(1)
            every { fresh.image } returns byteArrayOf(2)
            coEvery { direct.prepare(profile) } returnsMany listOf(attempt, fresh)
            coEvery { direct.signIn(attempt, any(), "fixture-user", "fixture-password", "fixture-code") } throws InvalidChallengeException()
            val viewModel = model()
            runCurrent()
            viewModel.loadNativeChallenge()
            runCurrent()
            viewModel.signInNative("fixture-user", "fixture-password", "fixture-code", remember = false)
            runCurrent()
            assertArrayEquals(byteArrayOf(2), viewModel.nativeLogin.value.image)
            assertTrue(viewModel.nativeLogin.value.error.orEmpty().contains("Yeni görsel"))
            assertEquals(actual, viewModel.state.value.cached.data)
            coVerify(exactly = 2) { direct.prepare(profile) }
            coVerify(exactly = 1) { direct.signIn(any(), any(), any(), any(), any()) }
            coVerify(exactly = 0) { credentials.rememberIfAllowed(any(), any(), any(), any()) }
        } finally {
            unmockkStatic(::reportSyncDiagnostic)
            releaseModel()
        }
    }

    @Test
    fun `an unavailable login image shows a technical code and allows a fresh attempt`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val logger = "com.obes.app.data.remote.SyncDiagnosticLogKt"
        mockkStatic(logger)
        try {
            every { reportSyncDiagnostic(any()) } just Runs
            val replacement = challenge(7)
            coEvery { direct.prepare(profile) } throws NativeLoginException(NativeLoginFailure.CAPTCHA_UNAVAILABLE) andThen replacement
            val vm = model()
            runCurrent()
            vm.loadNativeChallenge()
            runCurrent()
            val error = vm.nativeLogin.value.error.orEmpty()
            assertTrue(error.contains("INTERACTIVE_CAPTCHA_UNAVAILABLE"))
            assertFalse(error.contains("tarayıcı üzerinden giriş gerektiriyor"))
            verify(exactly = 1) { reportSyncDiagnostic(match { it.code.value == "INTERACTIVE_CAPTCHA_UNAVAILABLE" }) }
            vm.loadNativeChallenge()
            runCurrent()
            assertArrayEquals(byteArrayOf(7), vm.nativeLogin.value.image)
            assertNull(vm.nativeLogin.value.error)
            coVerify(exactly = 2) { direct.prepare(profile) }
        } finally {
            unmockkStatic(logger)
            releaseModel()
        }
    }

    @Test
    fun `an expired manual refresh opens quick reauthentication without changing tabs`() = recoveryTest { vm, events ->
        coEvery { repo.refresh(real, profile, SyncTrigger.MANUAL) } returns SyncResult.SessionExpired
        coEvery { renewal.prepare(profile) } returns challenge(1)
        vm.selectTab(ObesTab.ATTENDANCE)
        vm.refresh()
        runCurrent()
        chooseObs(vm)
        assertArrayEquals(byteArrayOf(1), vm.quickReAuth.value?.image)
        assertEquals(QuickReAuthPhase.READY, vm.quickReAuth.value?.phase)
        assertEquals(ObesTab.ATTENDANCE, vm.state.value.controls.tab)
        assertEquals(actual, vm.state.value.cached.data)
        assertTrue(events.isEmpty())
        coVerify(exactly = 0) { renewal.renew(any(), any(), any()) }
    }

    @Test
    fun `a valid protected session resumes without credentials or a challenge`() = recoveryTest { vm, events ->
        coEvery { repo.canResumeSession(real, profile) } returns true
        coEvery { repo.refresh(real, profile, SyncTrigger.BACKGROUND) } returns SyncResult.Updated(emptyList())
        vm.recoverExpiredSession()
        runCurrent()
        assertNull(vm.quickReAuth.value)
        coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
        assertEquals(listOf(ObesEvent.Message("Veriler güncellendi.")), events)
        coVerify(exactly = 1) { repo.refresh(real, profile, SyncTrigger.BACKGROUND) }
        coVerify(exactly = 0) { renewal.isAvailable(any(), any()) }
        coVerify(exactly = 0) { renewal.prepare(any(), any()) }
    }

    @Test
    fun `settings sync resumes a stale session once and respects a second rejection`() = recoveryTest { vm, _ ->
        coEvery { repo.refresh(real, profile, SyncTrigger.MANUAL) } returns SyncResult.SessionExpired
        coEvery { repo.canResumeSession(real, profile) } returns true
        coEvery { repo.refresh(real, profile, SyncTrigger.BACKGROUND) } returns SyncResult.SessionExpired
        vm.selectTab(ObesTab.SETTINGS)
        runCurrent()
        vm.refresh()
        runCurrent()
        assertNull(vm.quickReAuth.value)
        coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
        coVerify(exactly = 1) { repo.canResumeSession(real, profile) }
        coVerify(exactly = 1) { repo.refresh(real, profile, SyncTrigger.BACKGROUND) }
        coVerify(exactly = 0) { renewal.prepare(any(), any()) }
    }

    @Test
    fun `a fresh server rejection does not trigger a duplicate session probe`() = recoveryTest { vm, _ ->
        cache.value = CachedAcademics(actual, SyncStatus(session = SessionStatus.ACTIVE))
        runCurrent()
        coEvery { repo.refresh(real, profile, SyncTrigger.MANUAL) } returns SyncResult.SessionExpired
        coEvery { renewal.prepare(profile) } returns challenge(1)
        vm.refresh()
        runCurrent()
        chooseObs(vm)
        coVerify(exactly = 0) { repo.canResumeSession(any(), any()) }
        coVerify(exactly = 1) { renewal.prepare(profile) }
    }

    @Test
    fun `renewal closes the sheet and resumes the original account sync without manual cooldown`() = recoveryTest { vm, events ->
        val first = challenge(1)
        val resumed = actual.copy(termLabels = mapOf(id.term to "Güncel dönem"))
        coEvery { renewal.prepare(profile) } returns first
        coEvery { renewal.renew(real, first, "1234") } returns true
        coEvery { repo.resumeAfterSignIn(real, profile) } coAnswers {
            assertNull(vm.quickReAuth.value)
            cache.value = CachedAcademics(resumed, SyncStatus(session = SessionStatus.ACTIVE))
            SyncResult.Updated(emptyList())
        }
        preferences.value = preferences.value.copy(expiryNoticeAccountId = real.localId)
        vm.selectTab(ObesTab.SCHEDULE)
        vm.recoverExpiredSession()
        runCurrent()
        chooseObs(vm)
        vm.verifyQuickReAuth("1234")
        runCurrent()
        assertNull(vm.quickReAuth.value)
        assertEquals(real, vm.state.value.preferences.active)
        assertEquals(ObesTab.SCHEDULE, vm.state.value.controls.tab)
        assertEquals(resumed, vm.state.value.cached.data)
        assertNull(preferences.value.expiryNoticeAccountId)
        assertEquals(listOf(ObesEvent.Message("Veriler güncellendi.")), events)
        coVerify(exactly = 1) { repo.resumeAfterSignIn(real, profile) }
        coVerify(exactly = 0) { repo.refresh(any(), any(), any()) }
    }

    @Test
    fun `wrong CAPTCHA keeps the sheet open and fetches one fresh image`() = recoveryTest { vm, events ->
        val first = challenge(1)
        coEvery { renewal.prepare(profile) } returnsMany listOf(first, challenge(2))
        coEvery { renewal.renew(real, first, "1234") } throws InvalidChallengeException()
        vm.recoverExpiredSession()
        runCurrent()
        chooseObs(vm)
        vm.verifyQuickReAuth("1234")
        runCurrent()
        assertArrayEquals(byteArrayOf(2), vm.quickReAuth.value?.image)
        assertTrue(vm.quickReAuth.value?.error.orEmpty().contains("Güvenlik kodu hatalı"))
        assertTrue(events.isEmpty())
        coVerify(exactly = 2) { renewal.prepare(profile) }
        coVerify(exactly = 1) { renewal.renew(any(), any(), any()) }
        coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
    }

    @Test
    fun `invalid saved credentials close the sheet and redirect while preserving cached data`() = recoveryTest { vm, events ->
        val first = challenge(1)
        coEvery { renewal.prepare(profile) } returns first
        coEvery { renewal.renew(real, first, "1234") } throws InvalidCredentialsException()
        vm.recoverExpiredSession()
        runCurrent()
        chooseObs(vm)
        vm.verifyQuickReAuth("1234")
        runCurrent()
        assertNull(vm.quickReAuth.value)
        assertEquals(ObesEvent.ShowLogin, events.first())
        assertTrue((events.last() as ObesEvent.Message).text.contains("artık geçerli değil"))
        assertEquals(actual, vm.state.value.cached.data)
        coVerify(exactly = 0) { repo.clearCache(any()) }
    }

    @Test
    fun `manual refresh without saved credentials opens native login without fetching a CAPTCHA`() = recoveryTest { vm, events ->
        coEvery { repo.refresh(real, profile, SyncTrigger.MANUAL) } returns SyncResult.SessionExpired
        coEvery { renewal.isAvailable(real, profile) } returns false
        vm.refresh()
        runCurrent()
        chooseObs(vm)
        assertNull(vm.quickReAuth.value)
        assertEquals(listOf(ObesEvent.ShowLogin), events)
        coVerify(exactly = 0) { renewal.prepare(any()) }
    }

    @Test
    fun `demo refresh and an expiry banner action never open the sheet`() = recoveryTest { vm, events ->
        vm.enterDemo()
        runCurrent()
        events.clear()
        vm.refresh()
        vm.recoverExpiredSession()
        runCurrent()
        assertNull(vm.quickReAuth.value)
        assertEquals(demo, vm.state.value.preferences.active)
        assertEquals(listOf(ObesEvent.Message("Demo verileri yenilendi.")), events)
        coVerify(exactly = 0) { renewal.isAvailable(any(), any()) }
        coVerify(exactly = 0) { repo.refresh(any(), any(), any()) }
    }

    @Test
    fun `a network failure and dismissal preserve the expired session banner and cache`() = recoveryTest { vm, events ->
        val logger = "com.obes.app.data.remote.SyncDiagnosticLogKt"
        mockkStatic(logger)
        try {
            every { reportSyncDiagnostic(any()) } just Runs
            val first = challenge(1)
            coEvery { renewal.prepare(profile) } returns first
            coEvery { renewal.renew(real, first, "1234") } throws UnknownHostException("unpublished host detail")
            vm.recoverExpiredSession()
            runCurrent()
            chooseObs(vm)
            vm.verifyQuickReAuth("1234")
            runCurrent()
            assertTrue(vm.quickReAuth.value?.error.orEmpty().contains("DNS_OR_OFFLINE"))
            assertFalse(vm.quickReAuth.value?.error.orEmpty().contains("unpublished host detail"))
            verify(exactly = 1) { reportSyncDiagnostic(match { "unpublished host detail" !in it.line() }) }
            vm.dismissQuickReAuth()
            runCurrent()
            assertNull(vm.quickReAuth.value)
            assertEquals(SessionStatus.EXPIRED, vm.state.value.cached.sync.session)
            assertEquals(actual, vm.state.value.cached.data)
            assertTrue(events.isEmpty())
            coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
        } finally {
            unmockkStatic(logger)
        }
    }

    private fun mockRenewal() {
        val challenge = challenge(1)
        coEvery { renewal.prepare(profile) } returns challenge
        coEvery { renewal.renew(real, challenge, "1234") } returns true
        coEvery { repo.markSignedIn(real) } coAnswers {
            cache.value = cache.value.copy(sync = cache.value.sync.copy(session = SessionStatus.ACTIVE))
        }
    }

    @Test
    fun `missing cookies allow a single renewal and resume just the selected exam`() = recoveryTest { vm, _ ->
        mockRenewal()
        val exam = PublishedExam("midterm2", "İkinci ara sınav")
        val course = actual.courses.single().copy(exams = listOf(exam))
        cache.value = CachedAcademics(actual.copy(courses = listOf(course)), SyncStatus(42, SessionStatus.COOKIE_MISSING))
        coEvery { repo.fetchExamAverage(real, profile, id, exam.id, false) } returns ExamAverageResult.Updated
        vm.selectTab(ObesTab.GRADES)
        runCurrent()
        vm.openExam(id, exam.id, true)
        runCurrent()
        assertEquals(SessionStatus.COOKIE_MISSING, vm.examDialog.value?.session)
        coVerify(exactly = 0) { repo.fetchExamAverage(any(), any(), any(), any(), any()) }
        vm.recoverExpiredSession()
        vm.recoverExpiredSession()
        runCurrent()
        chooseObs(vm)
        vm.verifyQuickReAuth("1234")
        vm.verifyQuickReAuth("1234")
        runCurrent()
        coVerify(exactly = 1) { renewal.prepare(profile) }
        coVerify(exactly = 1) { repo.fetchExamAverage(real, profile, id, exam.id, false) }
        coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
        assertEquals(exam.id, vm.examDialog.value?.exam?.id)
        assertEquals(SessionStatus.ACTIVE, vm.examDialog.value?.session)
        assertEquals(42L, vm.state.value.cached.sync.lastSuccessAt)
    }

    @Test
    fun `renewal reloads only the open announcement without repeating the read marker`() = recoveryTest { vm, _ ->
        mockRenewal()
        val item = Announcement("notice", "Sentetik duyuru", hasDetail = true)
        cache.value = cache.value.copy(announcements = AnnouncementFeed(listOf(item), 7))
        coEvery { repo.markAnnouncementRead(real, item.externalKey) } just Runs
        coEvery { repo.loadAnnouncementDetail(real, profile, item.externalKey) } coAnswers {
            cache.value = cache.value.copy(announcements = AnnouncementFeed(listOf(item.copy(content = "Ayrıntı")), 7))
            SyncResult.Updated(emptyList())
        }
        vm.selectTab(ObesTab.ANNOUNCEMENTS)
        runCurrent()
        vm.openAnnouncement(item.externalKey, true)
        runCurrent()
        vm.recoverExpiredSession()
        runCurrent()
        chooseObs(vm)
        vm.verifyQuickReAuth("1234")
        runCurrent()
        assertEquals("Ayrıntı", vm.announcementDialog.value?.item?.content)
        assertNull(vm.announcementDialog.value?.notice)
        coVerify(exactly = 1) { repo.markAnnouncementRead(real, item.externalKey) }
        coVerify(exactly = 1) { repo.loadAnnouncementDetail(real, profile, item.externalKey) }
        coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
    }

    @Test
    fun `a second expiry stops announcement recovery without a loop`() = recoveryTest { vm, _ ->
        mockRenewal()
        coEvery { repo.refreshAnnouncements(real, profile, true) } returns SyncResult.SessionExpired
        coEvery { repo.refreshAnnouncements(real, profile, false) } returns SyncResult.SessionExpired
        vm.selectTab(ObesTab.ANNOUNCEMENTS)
        runCurrent()
        vm.refresh()
        runCurrent()
        chooseObs(vm)
        vm.verifyQuickReAuth("1234")
        runCurrent()
        assertNull(vm.quickReAuth.value)
        coVerify(exactly = 1) { renewal.prepare(profile) }
        coVerify(exactly = 1) { repo.refreshAnnouncements(real, profile, false) }
        coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
    }

    @Test
    fun `exam notification refreshes public calendar with expired session`() = recoveryTest { vm, _ ->
        cache.value = cache.value.copy(sync = SyncStatus(session = SessionStatus.EXPIRED),
            examCalendar = ExamCalendar("20261", "Test", "Europe/Istanbul", emptyList(), 0, "sample"))
        coEvery { repo.refreshCalendar(real, profile, false) } returns SyncResult.Updated(emptyList())
        vm.openNotificationGrades(real.slot, exams = true)
        runCurrent()
        assertEquals(ObesTab.SCHEDULE, vm.state.value.controls.tab)
        assertTrue(vm.state.value.controls.showExams)
        vm.ensureCalendar()
        runCurrent()
        coVerify(exactly = 1) { repo.refreshCalendar(real, profile, false) }
        coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
    }

    @Test
    fun `a cached calendar opens without a network request and manual refresh targets only exams`() = recoveryTest { vm, _ ->
        cache.value = cache.value.copy(sync = SyncStatus(session = SessionStatus.ACTIVE),
            examCalendar = ExamCalendar("a", "Test", "Europe/Istanbul", emptyList(), 42, "sample"))
        coEvery { repo.refreshCalendar(real, profile, true) } returns SyncResult.Updated(emptyList())
        vm.selectTab(ObesTab.SCHEDULE)
        vm.showExams(true)
        runCurrent()
        vm.ensureCalendar()
        runCurrent()
        coVerify(exactly = 0) { repo.refreshCalendar(any(), any(), any()) }
        vm.refresh()
        runCurrent()
        coVerify(exactly = 1) { repo.refreshCalendar(real, profile, true) }
        coVerify(exactly = 0) { repo.refresh(any(), any(), any()) }
    }

    @Test
    fun publicTabRefreshIsScopedAndDoesNotRenewObs() = recoveryTest { vm, _ ->
        vm.selectTab(ObesTab.ANNOUNCEMENTS)
        runCurrent()
        assertEquals(AnnouncementSourceType.OBS, vm.state.value.controls.announcementSource)
        cache.value = cache.value.copy(examCalendar =
            ExamCalendar("20261", "Test", "Europe/Istanbul", emptyList(), 42, "sample"))
        val department = AnnouncementSourceType.DEPARTMENT
        val university = AnnouncementSourceType.UNIVERSITY
        coEvery { repo.refreshPublicAnnouncements(real, profile, any(), any(), any(), any()) } returns
            SyncResult.Updated(emptyList())
        vm.selectAnnouncementSource(department)
        runCurrent()
        vm.refresh()
        runCurrent()
        vm.selectAnnouncementSource(university)
        runCurrent()
        vm.refreshPublic(append = true)
        runCurrent()
        coVerify(exactly = 1) { repo.refreshPublicAnnouncements(real, profile, department, "sample", true, false) }
        coVerify(exactly = 1) { repo.refreshPublicAnnouncements(real, profile, university, null, false, true) }
        coVerify(exactly = 0) { repo.refreshAnnouncements(any(), any(), any()) }
        assertNull(vm.quickReAuth.value)
    }

    private fun TestScope.chooseObs(vm: ObesViewModel) {
        assertEquals(QuickReAuthPhase.CHOOSE_METHOD, vm.quickReAuth.value?.phase)
        vm.chooseRecoveryMethod(useEDevlet = false)
        runCurrent()
    }

    @Test
    fun `official SSO recovery starts without an OBS challenge or reading stored login details`() = recoveryTest { vm, events ->
        vm.recoverExpiredSession()
        runCurrent()
        assertEquals(QuickReAuthPhase.CHOOSE_METHOD, vm.quickReAuth.value?.phase)
        vm.chooseRecoveryMethod(useEDevlet = true)
        vm.chooseRecoveryMethod(useEDevlet = true)
        runCurrent()
        assertEquals(listOf(ObesEvent.ShowEDevlet), events)
        assertNull(vm.quickReAuth.value)
        assertEquals(real, vm.state.value.preferences.active)
        assertEquals(actual, vm.state.value.cached.data)
        coVerify(exactly = 0) { renewal.isAvailable(any(), any()) }
        coVerify(exactly = 0) { renewal.prepare(any(), any()) }
        coVerify(exactly = 0) { repo.markSignedIn(any()) }
        coVerify(exactly = 0) { repo.resumeAfterSignIn(any(), any()) }
    }

    @Test
    fun `dismissal never starts a provider or a security challenge`() = recoveryTest { vm, events ->
        vm.recoverExpiredSession()
        runCurrent()
        vm.dismissQuickReAuth()
        vm.chooseRecoveryMethod(useEDevlet = true)
        runCurrent()
        assertNull(vm.quickReAuth.value)
        assertTrue(events.isEmpty())
        assertEquals(SessionStatus.EXPIRED, vm.state.value.cached.sync.session)
        coVerify(exactly = 0) { renewal.prepare(any(), any()) }
    }

    @Test
    fun `only a public service can start eDevlet and its pages cannot complete OBS login`() {
        val url = checkNotNull(profile.eDevletServiceUrl)
        assertEquals("https://www.turkiye.gov.tr/samsun-unicersitesi-obs-7873", url)
        assertFalse(profile.isLoginDestination(url))
        for (invalid in listOf("http://www.turkiye.gov.tr/obs", "https://www.turkiye.gov.tr.example/obs",
            "https://www.turkiye.gov.tr@other.example/obs", "$url?redirect=other", "$url#entry")) {
            assertThrows(IllegalArgumentException::class.java) { profile.copy(eDevletServiceUrl = invalid) }
        }
    }

    private fun recoveryTest(block: suspend TestScope.(ObesViewModel, MutableList<ObesEvent>) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            cache.value = CachedAcademics(actual, SyncStatus(session = SessionStatus.EXPIRED, manualRetryAt = 30_000))
            coEvery { renewal.isAvailable(real, profile) } returns true
            coEvery { repo.canResumeSession(real, profile) } returns false
            val vm = model()
            val events = mutableListOf<ObesEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { events += it } }
            runCurrent()
            block(vm, events)
        } finally {
            releaseModel()
        }
    }

    private fun challenge(pixel: Byte): NativeLoginAttempt = mockk {
        every { profile } returns this@ObesViewModelTest.profile
        every { image } returns byteArrayOf(pixel)
    }

    private fun model(): ObesViewModel {
        coEvery { repo.endSession(any()) } just Runs
        every { credentials.hasCredentialsFor(any()) } returns flowOf(false)
        every { repo.observe(any()) } returns flowOf(CachedAcademics())
        every { repo.observe(real) } returns cache
        every { repo.observe(demo) } returns flowOf(CachedAcademics())
        coEvery { repo.enableDemo(profile) } returns demo
        val store = mockk<LocalPreferencesStore>()
        every { store.data } returns preferences
        coEvery { store.update(any()) } coAnswers { preferences.value = firstArg<(LocalPreferences) -> LocalPreferences>()(preferences.value) }
        return ObesViewModel(object : UniversityProfiles {
            override suspend fun load() = listOf(profile)
        }, repo, store, importer, cookieStore, clients, direct, credentials, renewal).also { createdModel = it }
    }

    private fun TestScope.releaseModel() {
        createdModel?.viewModelScope?.cancel()
        runCurrent()
        Dispatchers.resetMain()
    }
}
