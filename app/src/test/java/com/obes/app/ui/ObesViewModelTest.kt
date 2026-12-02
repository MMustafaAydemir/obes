package com.obes.app.ui

import com.obes.app.data.profile.LocalPreferencesStore
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.WebFormsPage
import com.obes.app.data.remote.WebFormsPostBackClient
import com.obes.app.data.samsunProfile
import com.obes.app.data.session.ObsCookieStore
import com.obes.app.data.session.PersistentCookieJar
import com.obes.app.data.session.WebViewCookieImporter
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.LocalPreferences
import com.obes.app.domain.profile.ThemeMode
import com.obes.app.domain.profile.UniversityProfiles
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
            Dispatchers.resetMain()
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
            Dispatchers.resetMain()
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
            Dispatchers.resetMain()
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
            Dispatchers.resetMain()
        }
    }

    private fun model(): ObesViewModel {
        every { repo.observe(any()) } returns flowOf(CachedAcademics())
        every { repo.observe(real) } returns cache
        every { repo.observe(demo) } returns flowOf(CachedAcademics())
        coEvery { repo.enableDemo(profile) } returns demo
        val store = mockk<LocalPreferencesStore>()
        every { store.data } returns preferences
        coEvery { store.update(any()) } coAnswers { preferences.value = firstArg<(LocalPreferences) -> LocalPreferences>()(preferences.value) }
        return ObesViewModel(object : UniversityProfiles {
            override suspend fun load() = listOf(profile)
        }, repo, store, importer, cookieStore, clients)
    }
}
