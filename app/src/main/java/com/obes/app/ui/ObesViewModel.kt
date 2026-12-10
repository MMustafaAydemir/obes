package com.obes.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.obes.app.data.profile.LocalPreferencesStore
import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.ObsRequestTrace
import com.obes.app.data.remote.ProlizDirectLoginClient
import com.obes.app.data.remote.NativeLoginAttempt
import com.obes.app.data.remote.InvalidChallengeException
import com.obes.app.data.remote.InvalidCredentialsException
import com.obes.app.data.remote.InteractiveLoginRequiredException
import com.obes.app.data.remote.NativeLoginException
import com.obes.app.data.remote.NativeLoginFailure
import com.obes.app.data.remote.SyncDiagnostic
import com.obes.app.data.remote.diagnoseSync
import com.obes.app.data.remote.reportSyncDiagnostic
import com.obes.app.data.session.ObsCookieStore
import com.obes.app.data.session.WebViewCookieImporter
import com.obes.app.data.session.EncryptedCredentialStore
import com.obes.app.data.session.NativeSessionRenewal
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class ObesTab(val label: String) {
    SUMMARY("Özet"), GRADES("Notlar"), SCHEDULE("Program"), ATTENDANCE("Devamsızlık"), SETTINGS("Ayarlar"),
}

data class AcademicControls(
    val tab: ObesTab = ObesTab.SUMMARY,
    val term: String? = null,
    val simulator: Boolean = false,
    val basis: CreditBasis = CreditBasis.LOCAL,
    val predictions: SimulationState = SimulationState(),
)

data class ObesUiState(
    val ready: Boolean = false,
    val profiles: List<UniversityProfile> = emptyList(),
    val preferences: LocalPreferences = LocalPreferences(),
    val cached: CachedAcademics = CachedAcademics(),
    val controls: AcademicControls = AcademicControls(),
    val busy: Boolean = false,
) {
    val averages get() = cached.averages[controls.basis]
    internal val termsNewestFirst: List<AcademicPeriod> get() = cached.data.termLabels
        .map { (key, label) -> AcademicPeriod.parse(key, label) }.sortedWith(AcademicPeriod.chronological.reversed())
    internal val latestGradedTerm get() = termsNewestFirst.firstOrNull { averages.terms[it.key] != null }?.key
    internal val latestGradedYear get() = averages.years.keys.filter { averages.years[it] != null }.maxOrNull()
    val profile: UniversityProfile? get() = profiles.find { it.id == (preferences.active?.profileId ?: preferences.loginProfile) }
        ?: profiles.firstOrNull()
    val loginProfile: UniversityProfile? get() = profiles.find { it.id == preferences.loginProfile } ?: profile
    val term: String? get() = controls.term?.takeIf { it in cached.data.termLabels }
        ?: cached.data.scheduleTerm ?: termsNewestFirst.firstOrNull()?.key
    internal val termYear: String? get() = term?.let { AcademicPeriod.parse(it, cached.data.termLabels[it].orEmpty()).academicYear }
}

internal data class ExamDialogUi(
    val course: Course,
    val exam: PublishedExam,
    val realAccount: Boolean,
    val sessionExpired: Boolean,
    val loading: Boolean,
    val notice: String?,
    val connectionError: Boolean,
)

private class ExamSelection(val account: StudyAccount, val courseId: CourseId, val examId: String) {
    fun matches(state: ObesUiState): Boolean =
        state.preferences.active == account && state.term == courseId.term &&
            state.controls.tab == ObesTab.GRADES && !state.controls.simulator
}

private data class ExamRequest(
    val selection: ExamSelection,
    val loading: Boolean = false,
    val notice: String? = null,
    val connectionError: Boolean = false,
)

internal data class NativeLoginTarget(val slot: AccountSlot, val profileId: String)

internal class NativeLoginUi(
    val image: ByteArray? = null,
    val error: String? = null,
    val loading: Boolean = false,
    val target: NativeLoginTarget? = null,
)

internal enum class QuickReAuthPhase { LOADING, READY, VERIFYING }

internal class QuickReAuthUi(
    val phase: QuickReAuthPhase,
    val image: ByteArray? = null,
    val error: String? = null,
)

sealed interface ObesEvent {
    data object ShowHome : ObesEvent
    data object ShowLogin : ObesEvent
    data object ShowBrowser : ObesEvent
    data class Message(val text: String) : ObesEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ObesViewModel @Inject constructor(
    private val profiles: UniversityProfiles,
    private val repository: AcademicRepository,
    private val preferences: LocalPreferencesStore,
    private val importer: WebViewCookieImporter,
    private val cookies: ObsCookieStore,
    private val obsClients: ObsClientFactory,
    private val directLogin: ProlizDirectLoginClient,
    private val credentialStore: EncryptedCredentialStore,
    private val renewal: NativeSessionRenewal,
) : ViewModel() {
    private val available = MutableStateFlow<List<UniversityProfile>?>(null)
    private val controls = MutableStateFlow<Map<StudyAccount?, AcademicControls>>(emptyMap())
    private val busy = MutableStateFlow(false)
    private val messages = MutableSharedFlow<ObesEvent>(extraBufferCapacity = 4)
    val events = messages.asSharedFlow()
    private var nativeAttempt: NativeLoginAttempt? = null
    private var nativeChallengeJob: Job? = null
    private var nativeScreen: Any? = null
    private var nativeGeneration = 0L
    private val native = MutableStateFlow(NativeLoginUi())
    internal val nativeLogin = native.asStateFlow()
    private val quick = MutableStateFlow<QuickReAuthUi?>(null)
    internal val quickReAuth = quick.asStateFlow()
    private var quickAccount: StudyAccount.Real? = null
    private var quickAttempt: NativeLoginAttempt? = null
    private var quickJob: Job? = null
    private val examRequest = MutableStateFlow<ExamRequest?>(null)
    private var examJob: Job? = null
    private val stored = preferences.data.catch { error ->
        if (error is IOException) emit(LocalPreferences()) else throw error
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val hasSavedCredentials = stored.map { it?.active as? StudyAccount.Real }.distinctUntilChanged()
        .flatMapLatest { account ->
            if (account == null) flowOf(false) else credentialStore.hasCredentialsFor(account).onStart { emit(false) }
        }.catch { error -> if (error is IOException) emit(false) else throw error }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val cache = stored.map { it?.active }.distinctUntilChanged().flatMapLatest { account ->
        if (account == null) flowOf(account to CachedAcademics())
        else repository.observe(account).map { account to it }.onStart { emit(account to CachedAcademics()) }
    }
    val state = combine(available, stored, cache, controls, busy) { profiles, stored, (scope, cached), controls, busy ->
        val settings = stored ?: LocalPreferences()
        ObesUiState(
            profiles != null && stored != null, profiles.orEmpty(), settings,
            cached.takeIf { scope == settings.active } ?: CachedAcademics(), controls[settings.active] ?: AcademicControls(), busy,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ObesUiState())

    internal val examDialog = combine(state, examRequest) { state, request ->
        val selection = request?.selection?.takeIf { it.matches(state) } ?: return@combine null
        val course = state.cached.data.courses.find { it.id == selection.courseId } ?: return@combine null
        val exam = course.exams.find { it.id == selection.examId } ?: return@combine null
        ExamDialogUi(course, exam, selection.account is StudyAccount.Real,
            state.cached.sync.session == SessionStatus.EXPIRED, request.loading, request.notice, request.connectionError)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            state.collect { current ->
                if (examRequest.value?.selection?.matches(current) == false) closeExam()
            }
        }
        viewModelScope.launch {
            available.value = try {
                profiles.load()
            } catch (_: IOException) {
                emptyList()
            } catch (_: IllegalArgumentException) {
                emptyList()
            }
        }
    }

    fun selectProfile(id: String) {
        if (state.value.loginProfile?.id == id) return
        clearNativeLogin()
        changePreferences { it.selectProfile(id) }
    }
    fun setTheme(mode: ThemeMode) = changePreferences { it.copy(theme = mode) }
    fun setDynamic(value: Boolean) = changePreferences { it.copy(dynamicColor = value) }
    fun setGradeInterval(interval: GradeCheckInterval) = changePreferences { it.copy(gradeCheckInterval = interval) }
    fun openNotificationGrades(slot: AccountSlot = AccountSlot.PRIMARY) {
        viewModelScope.launch {
            val current = stored.filterNotNull().first()
            val account = current.account(slot) ?: return@launch
            perform("Bölüm açılamadı.") {
                if (stored.value?.account(slot) != account) return@perform
                changeWorkspace(slot, showGrades = true)
            }
        }
    }

    fun toggleWorkspace() {
        val current = stored.value ?: return
        val slot = if (current.activeSlot == AccountSlot.PRIMARY) AccountSlot.SECONDARY else AccountSlot.PRIMARY
        perform("Bölüm açılamadı.") { changeWorkspace(slot) }
    }

    private suspend fun changeWorkspace(slot: AccountSlot, showGrades: Boolean = false) {
        closeExam()
        clearNativeLogin()
        preferences.update { it.copy(activeSlot = slot, demoProfile = null) }
        val next = stored.filterNotNull().first { it.activeSlot == slot && it.demoProfile == null }
        if (showGrades) controls.update { it + (next.active to (it[next.active] ?: AcademicControls()).copy(tab = ObesTab.GRADES)) }
        if (next.real == null) loadNativeChallenge(slot)
        messages.emit(if (next.real == null) ObesEvent.ShowLogin else ObesEvent.ShowHome)
    }

    private fun updateControls(transform: (AcademicControls) -> AcademicControls) {
        val account = stored.value?.active
        controls.update { it + (account to transform(it[account] ?: AcademicControls())) }
    }

    fun selectTab(tab: ObesTab) {
        if (tab != ObesTab.GRADES) closeExam()
        updateControls { it.copy(tab = tab) }
    }
    fun selectTerm(term: String) {
        if (term != state.value.term) closeExam()
        updateControls { it.copy(term = term) }
    }
    fun setSimulator(value: Boolean) {
        if (value) closeExam()
        updateControls { it.copy(simulator = value) }
    }
    fun setBasis(value: CreditBasis) = updateControls { it.copy(basis = value) }
    fun resetPredictions() = updateControls { it.copy(predictions = SimulationState()) }
    fun predict(course: CourseId, prediction: GradePrediction?) =
        updateControls { it.copy(predictions = it.predictions.withPrediction(course, prediction)) }

    internal fun openExam(courseId: CourseId, examId: String, online: Boolean) {
        val current = state.value
        val account = current.preferences.active ?: return
        val selection = ExamSelection(account, courseId, examId)
        if (!selection.matches(current)) return
        val exam = current.cached.data.courses.find { it.id == courseId }?.exams?.find { it.id == examId } ?: return
        closeExam()
        examRequest.value = ExamRequest(selection)
        val supportsStatistics = current.profile?.pages?.get("grades")?.examStatistics != null
        if (exam.classAverage == null && online && supportsStatistics) loadExamAverage(selection, force = false)
    }

    internal fun refreshExam(online: Boolean) {
        val request = examRequest.value ?: return
        if (online && !request.loading) loadExamAverage(request.selection, force = true, retry = request.connectionError)
    }

    internal fun closeExam() {
        examJob?.cancel()
        examJob = null
        examRequest.value = null
    }

    private fun loadExamAverage(selection: ExamSelection, force: Boolean, retry: Boolean = false) {
        val account = selection.account as? StudyAccount.Real ?: return
        val current = state.value
        if (!selection.matches(current) || stored.value?.active != account ||
            current.cached.sync.session == SessionStatus.EXPIRED
        ) return
        val profile = current.profiles.find { it.id == account.profileId } ?: return
        examRequest.value = ExamRequest(selection, loading = true)
        examJob = viewModelScope.launch {
            var result = repository.fetchExamAverage(account, profile, selection.courseId, selection.examId, force)
            if (retry && result is ExamAverageResult.Cooldown && examRequest.value?.selection === selection) {
                examRequest.value = ExamRequest(selection, loading = true, notice = "Yenileme süresi bekleniyor.")
                kotlinx.coroutines.delay(result.remainingMillis)
                result = repository.fetchExamAverage(account, profile, selection.courseId, selection.examId, force)
            }
            if (examRequest.value?.selection !== selection || stored.value?.active != account) return@launch
            val connectionError = (result as? ExamAverageResult.Unavailable)?.code?.isConnectionFailure == true
            val notice = when (result) {
                is ExamAverageResult.Cooldown -> "Yenilemek için ${(result.remainingMillis + 999) / 1_000} saniye bekleyin."
                is ExamAverageResult.Unavailable -> if (connectionError) "Sınıf ortalaması alınamadı (bağlantı hatası)"
                    else "Sınıf ortalaması şu anda alınamadı."
                ExamAverageResult.InProgress -> "Notlar güncelleniyor. Biraz sonra tekrar deneyin."
                ExamAverageResult.SessionExpired -> "OBS oturumunuzun süresi doldu."
                ExamAverageResult.NotFound -> if (force && examDialog.value?.exam?.classAverage != null) {
                    "OBS’de yeni sınıf ortalaması bulunamadı."
                } else null
                ExamAverageResult.Cached, ExamAverageResult.Updated -> null
            }
            examRequest.value = ExamRequest(selection, notice = notice, connectionError = connectionError)
        }
    }

    fun openBrowser(slot: AccountSlot = state.value.preferences.activeSlot) {
        if (!busy.value && currentLoginProfile(slot) != null) {
            clearNativeLogin()
            messages.tryEmit(ObesEvent.ShowBrowser)
        }
    }

    fun openLogin() {
        if (!busy.value) {
            closeExam()
            messages.tryEmit(ObesEvent.ShowLogin)
        }
    }

    fun returnToCache() {
        if (!busy.value && state.value.preferences.active != null) messages.tryEmit(ObesEvent.ShowHome)
    }

    internal fun attachNativeLogin(owner: Any, slot: AccountSlot, profileId: String) {
        val profile = currentLoginProfile(slot)?.takeIf { it.id == profileId } ?: return
        nativeScreen = owner
        if (native.value.target != NativeLoginTarget(slot, profileId)) loadNativeChallenge(slot, profile.id)
    }

    internal fun detachNativeLogin(owner: Any) {
        if (nativeScreen === owner) clearNativeLogin()
    }

    private fun clearNativeLogin() {
        nativeScreen = null
        nativeGeneration++
        nativeChallengeJob?.cancel()
        nativeChallengeJob = null
        nativeAttempt = null
        native.value = NativeLoginUi()
    }

    private fun currentLoginProfile(slot: AccountSlot): UniversityProfile? {
        val current = stored.value?.takeIf { it.activeSlot == slot } ?: return null
        val profiles = available.value.orEmpty()
        return profiles.find { it.id == current.loginProfile }
            ?: profiles.find { it.id == current.active?.profileId }
            ?: profiles.firstOrNull()
    }

    fun loadNativeChallenge(slot: AccountSlot = state.value.preferences.activeSlot, profileId: String? = null) {
        val profile = currentLoginProfile(slot)?.takeIf {
            it.nativeLogin != null && (profileId == null || it.id == profileId)
        } ?: return
        val target = NativeLoginTarget(slot, profile.id)
        if (nativeChallengeJob?.isActive == true && native.value.target == target) return
        nativeChallengeJob?.cancel()
        val generation = beginNativeChallenge(target)
        nativeChallengeJob = viewModelScope.launch { prepareNativeChallenge(profile, target, generation) }
    }

    private fun beginNativeChallenge(target: NativeLoginTarget, notice: String? = null): Long {
        nativeAttempt = null
        native.value = NativeLoginUi(error = notice, loading = true, target = target)
        return ++nativeGeneration
    }

    private suspend fun prepareNativeChallenge(
        profile: UniversityProfile, target: NativeLoginTarget, generation: Long, notice: String? = null,
    ) {
        fun ownsChallenge() = nativeGeneration == generation && currentLoginProfile(target.slot)?.id == target.profileId
        try {
            val pending = directLogin.prepare(profile, target.slot)
            if (ownsChallenge()) {
                nativeAttempt = pending
                native.value = NativeLoginUi(pending.image, notice, target = target)
                reportNativeLogin(SyncErrorCode.DIRECT_LOGIN_CAPTCHA_READY, target.slot)
            }
        } catch (failure: IOException) {
            if (ownsChallenge()) {
                val message = nativeLoginError(profile, failure, "Güvenlik görseli açılamadı")
                native.value = NativeLoginUi(error = message, target = target)
            }
        }
    }

    private fun reportNativeLogin(code: SyncErrorCode, slot: AccountSlot) =
        reportSyncDiagnostic(SyncDiagnostic(code, "-", null, null, null, slot))

    fun signInNative(
        username: String, password: String, answer: String, remember: Boolean,
        slot: AccountSlot = state.value.preferences.activeSlot, profileId: String? = null,
    ) = perform("Giriş tamamlanamadı.") {
            val profile = currentLoginProfile(slot)?.takeIf { profileId == null || it.id == profileId }
                ?: return@perform
            val target = NativeLoginTarget(slot, profile.id)
            val login = native.value.takeIf { it.target == target }
            val pending = nativeAttempt?.takeIf { login != null }
            val reason = nativeLoginBlockReason(false, login?.loading == true, pending != null, username, password, answer)
            if (reason != null || pending == null) {
                native.value = NativeLoginUi(login?.image, reason, login?.loading == true, target)
                return@perform
            }
            val account = StudyAccount.Real(profile.id, slot.accountId(UUID.randomUUID().toString()))
            var activated = false
            nativeAttempt = null
            native.value = NativeLoginUi(target = target)
            try {
                try {
                    reportNativeLogin(SyncErrorCode.DIRECT_LOGIN_TRIGGERED, slot)
                    directLogin.signIn(pending, account.localId, username, password, answer)
                    verifyAcademicAccess(profile, account)
                } catch (_: InvalidCredentialsException) {
                    native.value = NativeLoginUi(error = "Kullanıcı adı veya parola hatalı. Güvenlik görselini yenileyin.", target = target)
                    return@perform
                } catch (_: InvalidChallengeException) {
                    val notice = "Güvenlik kodu hatalı. Yeni görseldeki kodu girin."
                    prepareNativeChallenge(profile, target, beginNativeChallenge(target, notice), notice)
                    return@perform
                } catch (failure: IOException) {
                    native.value = NativeLoginUi(error = nativeLoginError(profile, failure, "OBS girişi doğrulanamadı"), target = target)
                    return@perform
                }
                val previous = activateAccount(profile, account)
                activated = true
                messages.emit(ObesEvent.ShowHome)
                try {
                    if (remember) credentialStore.rememberIfAllowed(account, username, password, optedIn = true)
                    previous?.let { credentialStore.clearFor(it) }
                } catch (_: IOException) {
                    messages.emit(ObesEvent.Message("Şifreli giriş bilgileri güncellenemedi. Ayarlardan kontrol edebilirsiniz."))
                }
                finishSync(profile, account, previous)
            } finally {
                if (!activated) discardProvisionalSession(profile, account)
            }
        }

    fun enterDemo() = perform("Demo verisi açılamadı.") {
        closeExam()
        val profile = state.value.loginProfile ?: return@perform
        val demo = repository.enableDemo(profile)
        preferences.update { it.copy(demoProfile = demo.profileId) }
        messages.emit(ObesEvent.ShowHome)
    }

    fun exitDemo() = perform("Demo modu kapatılamadı.") {
        closeExam()
        val real = state.value.preferences.real
        preferences.update { it.copy(demoProfile = null) }
        messages.emit(if (real == null) ObesEvent.ShowLogin else ObesEvent.ShowHome)
    }

    fun signIn(
        profile: UniversityProfile, url: String, userAgent: String,
        slot: AccountSlot = state.value.preferences.activeSlot, completed: (Boolean) -> Unit,
    ) =
        perform("Oturum aktarılamadı.") {
            if (stored.value?.activeSlot != slot || state.value.loginProfile?.id != profile.id) {
                completed(false)
                return@perform
            }
            val account = StudyAccount.Real(profile.id, slot.accountId(UUID.randomUUID().toString()))
            var imported = false
            try {
                try {
                    if (!importer.import(profile, account.localId, url, userAgent)) {
                        throw ObsAccessException(
                            SyncErrorCode.COOKIE_MISSING,
                            url.toHttpUrlOrNull()?.let { ObsRequestTrace(it) },
                        )
                    }
                    verifyAcademicAccess(profile, account)
                } catch (failure: IOException) {
                    val diagnostic = diagnoseSync(profile, failure).copy(slot = stored.value?.activeSlot ?: AccountSlot.PRIMARY)
                    reportSyncDiagnostic(diagnostic)
                    messages.emit(ObesEvent.Message("OBS oturumu doğrulanamadı (Kod: ${diagnostic.code.value})"))
                    return@perform
                }
                val previous = activateAccount(profile, account)
                imported = true
                completed(true)
                messages.emit(ObesEvent.ShowHome)
                previous?.let { credentialStore.clearFor(it) }
                finishSync(profile, account, previous)
            } finally {
                if (!imported) {
                    discardProvisionalSession(profile, account)
                    completed(false)
                }
            }
        }

    private suspend fun verifyAcademicAccess(profile: UniversityProfile, account: StudyAccount.Real) {
        withContext(Dispatchers.IO) { obsClients.create(profile, account.localId).open("grades") }
    }

    private suspend fun activateAccount(profile: UniversityProfile, account: StudyAccount.Real): StudyAccount.Real? {
        val previous = stored.value?.account(account.slot)
        repository.markSignedIn(account)
        preferences.update {
            it.withAccount(account.slot, account).selectProfile(profile.id).copy(demoProfile = null)
        }
        if (previous != null) controls.update { it - previous }
        return previous
    }

    private suspend fun finishSync(profile: UniversityProfile, account: StudyAccount.Real, previous: StudyAccount.Real?) {
        previous?.let { old ->
            state.value.profiles.find { it.id == old.profileId }?.let { cookies.open(it, old.localId).clearSession() }
        }
        notifySync(repository.refresh(account, profile, SyncTrigger.BACKGROUND))
    }

    private suspend fun discardProvisionalSession(profile: UniversityProfile, account: StudyAccount.Real) {
        withContext(NonCancellable) { runCatching { cookies.open(profile, account.localId).clearSession() } }
    }

    fun refresh() = perform("Veriler yenilenemedi.") {
        val profile = state.value.profile ?: return@perform
        when (val account = state.value.preferences.active) {
            is StudyAccount.Real -> {
                val result = repository.refresh(account, profile)
                if (result == SyncResult.SessionExpired || result == SyncResult.Unavailable(SyncErrorCode.COOKIE_MISSING)) {
                    openQuickReAuth(account, profile)
                } else {
                    notifySync(result)
                }
            }
            is StudyAccount.Demo -> {
                repository.enableDemo(profile)
                messages.emit(ObesEvent.Message("Demo verileri yenilendi."))
            }
            null -> Unit
        }
    }

    fun recoverExpiredSession() = perform("Oturum yenileme açılamadı.") {
        val account = state.value.preferences.active as? StudyAccount.Real ?: return@perform
        val profile = state.value.profile ?: return@perform
        if (state.value.cached.sync.session == SessionStatus.EXPIRED) openQuickReAuth(account, profile)
    }

    private suspend fun openQuickReAuth(account: StudyAccount.Real, profile: UniversityProfile) {
        if (stored.value?.active != account || quick.value != null) return
        val available = try {
            renewal.isAvailable(account, profile)
        } catch (failure: IOException) {
            showRecoveryLogin(profile, recoveryError(profile, failure, "Şifreli giriş bilgileri okunamadı"))
            return
        }
        if (!available) {
            showRecoveryLogin(profile)
            return
        }
        quickAccount = account
        startQuickChallenge(profile)
    }

    internal fun reloadQuickChallenge() {
        val account = quickAccount ?: return
        val profile = state.value.profile?.takeIf { it.id == account.profileId } ?: return
        if (quick.value?.phase == QuickReAuthPhase.READY) startQuickChallenge(profile)
    }

    private fun startQuickChallenge(profile: UniversityProfile) {
        quickAttempt = null
        quick.value = QuickReAuthUi(QuickReAuthPhase.LOADING)
        quickJob = viewModelScope.launch { loadQuickChallenge(profile) }
    }

    private suspend fun loadQuickChallenge(profile: UniversityProfile, notice: String? = null) {
        quick.value = QuickReAuthUi(QuickReAuthPhase.LOADING, error = notice)
        try {
            val challenge = renewal.prepare(profile, quickAccount?.slot ?: return)
            quickAttempt = challenge
            quick.value = QuickReAuthUi(QuickReAuthPhase.READY, challenge.image, notice)
        } catch (failure: InteractiveLoginRequiredException) {
            clearQuickReAuth()
            showRecoveryLogin(profile, nativeLoginError(profile, failure, "Güvenlik görseli açılamadı"))
        } catch (failure: IOException) {
            quick.value = QuickReAuthUi(QuickReAuthPhase.READY, error =
                recoveryError(profile, failure, "Güvenlik görseli yüklenemedi"))
        }
    }

    internal fun verifyQuickReAuth(answer: String) {
        val account = quickAccount ?: return
        val challenge = quickAttempt ?: return
        val screen = quick.value?.takeIf { it.phase == QuickReAuthPhase.READY } ?: return
        if (answer.isBlank() || stored.value?.active != account) return
        quickAttempt = null
        quick.value = QuickReAuthUi(QuickReAuthPhase.VERIFYING, screen.image)
        quickJob = viewModelScope.launch {
            val profile = challenge.profile
            val renewed = try {
                renewal.renew(account, challenge, answer)
            } catch (_: InvalidChallengeException) {
                loadQuickChallenge(profile, "Güvenlik kodu hatalı. Yeni görseldeki kodu girin.")
                return@launch
            } catch (_: InvalidCredentialsException) {
                clearQuickReAuth()
                showRecoveryLogin(profile, "Kayıtlı giriş bilgileri artık geçerli değil. Yeniden giriş yapın.")
                return@launch
            } catch (failure: InteractiveLoginRequiredException) {
                clearQuickReAuth()
                showRecoveryLogin(profile, nativeLoginError(profile, failure, "OBS girişi doğrulanamadı"))
                return@launch
            } catch (failure: IOException) {
                quick.value = QuickReAuthUi(QuickReAuthPhase.READY, error =
                    recoveryError(profile, failure, "Oturum doğrulanamadı. Yeni bir güvenlik görseli alın"))
                return@launch
            }
            clearQuickReAuth()
            if (!renewed) {
                showRecoveryLogin(profile)
                return@launch
            }
            if (stored.value?.active != account) return@launch
            busy.value = true
            try {
                try {
                    preferences.update { current ->
                        if (current.account(account.slot) == account) current.withExpiryNotice(account.slot, null) else current
                    }
                } catch (_: IOException) {
                    // The academic sync can still resume if updating the notification marker failed.
                }
                notifySync(repository.resumeAfterSignIn(account, profile))
            } catch (failure: IOException) {
                messages.emit(ObesEvent.Message(recoveryError(profile, failure, "Veriler yenilenemedi")))
            } finally {
                busy.value = false
            }
        }
    }

    internal fun dismissQuickReAuth() {
        if (quick.value == null) return
        quickJob?.cancel()
        clearQuickReAuth()
    }

    private fun clearQuickReAuth() {
        quickJob = null
        quickAccount = null
        quickAttempt = null
        quick.value = null
    }

    private suspend fun showRecoveryLogin(profile: UniversityProfile, notice: String? = null) {
        val preferenceError = try {
            if (stored.value?.loginProfile != profile.id) preferences.update { it.selectProfile(profile.id) }
            null
        } catch (failure: IOException) {
            recoveryError(profile, failure, "Üniversite seçimi kaydedilemedi")
        }
        messages.emit(ObesEvent.ShowLogin)
        (notice ?: preferenceError)?.let { messages.emit(ObesEvent.Message(it)) }
    }

    private fun recoveryError(profile: UniversityProfile, failure: IOException, message: String): String {
        val diagnostic = diagnoseSync(profile, failure).copy(slot = stored.value?.activeSlot ?: AccountSlot.PRIMARY)
        reportSyncDiagnostic(diagnostic)
        return "$message (Kod: ${diagnostic.code.value})."
    }

    private fun nativeLoginError(profile: UniversityProfile, failure: IOException, fallback: String): String {
        val message = when {
            failure is InteractiveLoginRequiredException -> "Bu oturum tarayıcı üzerinden giriş gerektiriyor"
            failure is NativeLoginException && failure.reason == NativeLoginFailure.CAPTCHA_UNAVAILABLE ->
                "Güvenlik görseli alınamadı. Yeniden deneyin"
            failure is NativeLoginException && failure.reason == NativeLoginFailure.UNEXPECTED_POST_RESPONSE ->
                "OBS giriş yanıtı doğrulanamadı. Yeni güvenlik görseliyle yeniden deneyin"
            failure is NativeLoginException && failure.reason == NativeLoginFailure.REJECTED_OTHER ->
                "OBS giriş isteğini reddetti. Yeni güvenlik görseliyle yeniden deneyin"
            else -> fallback
        }
        return recoveryError(profile, failure, message)
    }

    fun signOut() = perform("Oturum kapatılamadı.") {
        val real = stored.value?.active as? StudyAccount.Real ?: return@perform
        val profile = state.value.profiles.find { it.id == real.profileId } ?: return@perform
        closeExam()
        credentialStore.clearFor(real)
        cookies.open(profile, real.localId).clearSession()
        preferences.update { it.withAccount(real.slot, null).copy(demoProfile = null) }
        controls.update { it - real }
        messages.emit(ObesEvent.ShowLogin)
    }

    fun clearSavedCredentials() = perform("Kayıtlı giriş bilgileri silinemedi.") {
        val account = stored.value?.active as? StudyAccount.Real ?: return@perform
        credentialStore.clearFor(account)
        messages.emit(ObesEvent.Message("Kayıtlı giriş bilgileri silindi."))
    }

    fun clearCache() = perform("Önbellek temizlenemedi.") {
        val scope = state.value.preferences.active ?: return@perform
        closeExam()
        repository.clearCache(scope)
        resetPredictions()
        messages.emit(ObesEvent.Message("Seçili hesabın önbelleği temizlendi."))
    }

    private suspend fun notifySync(result: SyncResult) {
        val notice = when (result) {
            is SyncResult.Updated -> "Veriler güncellendi."
            is SyncResult.Cooldown -> "Yenilemek için ${(result.remainingMillis + 999) / 1000} saniye bekleyin."
            SyncResult.InProgress -> "Yenileme zaten sürüyor."
            SyncResult.SessionExpired -> "Oturumunuzun süresi doldu (Kod: SESSION_EXPIRED)"
            is SyncResult.Unavailable -> "OBS’ye ulaşılamadı (Kod: ${result.code.value})"
        }
        messages.emit(ObesEvent.Message(notice))
    }

    private fun changePreferences(transform: (LocalPreferences) -> LocalPreferences) {
        viewModelScope.launch {
            try {
                preferences.update(transform)
            } catch (_: IOException) {
                messages.emit(ObesEvent.Message("Tercih kaydedilemedi."))
            }
        }
    }

    private fun perform(error: String, operation: suspend () -> Unit) {
        if (quick.value != null || !busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                operation()
            } catch (_: IOException) {
                messages.emit(ObesEvent.Message(error))
            } finally {
                busy.value = false
            }
        }
    }
}
