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
    val profile: UniversityProfile? get() = profiles.find { it.id == (preferences.active?.profileId ?: preferences.selectedProfile) }
        ?: profiles.firstOrNull()
    val loginProfile: UniversityProfile? get() = profiles.find { it.id == preferences.selectedProfile } ?: profile
    val term: String? get() = controls.term?.takeIf { it in cached.data.termLabels }
        ?: cached.data.scheduleTerm ?: cached.data.termLabels.keys.maxOrNull()
}

class NativeLoginUi(val image: ByteArray? = null, val error: String? = null, val loading: Boolean = false)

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
    private val controls = MutableStateFlow(AcademicControls())
    private val busy = MutableStateFlow(false)
    private val messages = MutableSharedFlow<ObesEvent>(extraBufferCapacity = 4)
    val events = messages.asSharedFlow()
    private var nativeAttempt: NativeLoginAttempt? = null
    private var nativeChallengeJob: Job? = null
    private val native = MutableStateFlow(NativeLoginUi())
    val nativeLogin = native.asStateFlow()
    private val quick = MutableStateFlow<QuickReAuthUi?>(null)
    internal val quickReAuth = quick.asStateFlow()
    private var quickAccount: StudyAccount.Real? = null
    private var quickAttempt: NativeLoginAttempt? = null
    private var quickJob: Job? = null
    val hasSavedCredentials = credentialStore.hasCredentials.catch { error ->
        if (error is IOException) emit(false) else throw error
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val stored = preferences.data.catch { error ->
        if (error is IOException) emit(LocalPreferences()) else throw error
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val cache = stored.map { it?.active }.distinctUntilChanged().flatMapLatest { account ->
        if (account == null) flowOf(account to CachedAcademics())
        else repository.observe(account).map { account to it }.onStart { emit(account to CachedAcademics()) }
    }
    val state = combine(available, stored, cache, controls, busy) { profiles, stored, (scope, cached), controls, busy ->
        val settings = stored ?: LocalPreferences()
        ObesUiState(
            profiles != null && stored != null, profiles.orEmpty(), settings,
            cached.takeIf { scope == settings.active } ?: CachedAcademics(), controls, busy,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ObesUiState())

    init {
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
        changePreferences { it.copy(selectedProfile = id) }
    }
    fun setTheme(mode: ThemeMode) = changePreferences { it.copy(theme = mode) }
    fun setDynamic(value: Boolean) = changePreferences { it.copy(dynamicColor = value) }
    fun setGradeInterval(interval: GradeCheckInterval) = changePreferences { it.copy(gradeCheckInterval = interval) }
    fun openNotificationGrades() {
        if (state.value.preferences.active != null) {
            selectTab(ObesTab.GRADES)
            messages.tryEmit(ObesEvent.ShowHome)
        }
    }
    fun selectTab(tab: ObesTab) = controls.update { it.copy(tab = tab) }
    fun selectTerm(term: String) = controls.update { it.copy(term = term) }
    fun setSimulator(value: Boolean) = controls.update { it.copy(simulator = value) }
    fun setBasis(value: CreditBasis) = controls.update { it.copy(basis = value) }
    fun resetPredictions() = controls.update { it.copy(predictions = SimulationState()) }
    fun predict(course: CourseId, prediction: GradePrediction?) =
        controls.update { it.copy(predictions = it.predictions.withPrediction(course, prediction)) }

    fun openBrowser() {
        if (!busy.value && state.value.loginProfile != null) messages.tryEmit(ObesEvent.ShowBrowser)
    }

    fun openLogin() {
        if (!busy.value) messages.tryEmit(ObesEvent.ShowLogin)
    }

    fun returnToCache() {
        if (!busy.value && state.value.preferences.active != null) messages.tryEmit(ObesEvent.ShowHome)
    }

    fun clearNativeLogin() {
        nativeChallengeJob?.cancel()
        nativeChallengeJob = null
        nativeAttempt = null
        native.value = NativeLoginUi()
    }

    fun loadNativeChallenge() {
        val profile = state.value.loginProfile?.takeIf { it.nativeLogin != null } ?: return
        if (nativeChallengeJob?.isActive == true) return
        nativeChallengeJob = viewModelScope.launch { prepareNativeChallenge(profile) }
    }

    private suspend fun prepareNativeChallenge(profile: UniversityProfile, notice: String? = null) {
        nativeAttempt = null
        native.value = NativeLoginUi(error = notice, loading = true)
        try {
            val pending = directLogin.prepare(profile)
            if (state.value.loginProfile?.id == profile.id) {
                nativeAttempt = pending
                native.value = NativeLoginUi(pending.image, notice)
            }
        } catch (failure: IOException) {
            val message = nativeLoginError(profile, failure, "Güvenlik görseli açılamadı")
            if (state.value.loginProfile?.id == profile.id) native.value = NativeLoginUi(error = message)
        }
    }

    fun signInNative(username: String, password: String, answer: String, remember: Boolean) =
        perform("Giriş tamamlanamadı.") {
            val pending = nativeAttempt ?: return@perform
            val profile = state.value.loginProfile ?: return@perform
            if (pending.profile.id != profile.id) return@perform
            val account = StudyAccount.Real(profile.id, UUID.randomUUID().toString())
            var activated = false
            clearNativeLogin()
            try {
                try {
                    directLogin.signIn(pending, account.localId, username, password, answer)
                    verifyAcademicAccess(profile, account)
                } catch (_: InvalidCredentialsException) {
                    native.value = NativeLoginUi(error = "Kullanıcı adı veya parola hatalı.")
                    return@perform
                } catch (_: InvalidChallengeException) {
                    prepareNativeChallenge(profile, "Güvenlik kodu hatalı. Yeni görseldeki kodu girin.")
                    return@perform
                } catch (failure: IOException) {
                    native.value = NativeLoginUi(error = nativeLoginError(profile, failure, "OBS girişi doğrulanamadı"))
                    return@perform
                }
                val previous = activateAccount(profile, account)
                activated = true
                messages.emit(ObesEvent.ShowHome)
                try {
                    if (remember) credentialStore.rememberIfAllowed(account, username, password, optedIn = true)
                    else previous?.let { credentialStore.clearFor(it) }
                } catch (_: IOException) {
                    messages.emit(ObesEvent.Message("Şifreli giriş bilgileri güncellenemedi. Ayarlardan kontrol edebilirsiniz."))
                }
                finishSync(profile, account, previous)
            } finally {
                if (!activated) discardProvisionalSession(profile, account)
            }
        }

    fun enterDemo() = perform("Demo verisi açılamadı.") {
        val profile = state.value.loginProfile ?: return@perform
        val demo = repository.enableDemo(profile)
        controls.value = AcademicControls()
        preferences.update { it.copy(demoProfile = demo.profileId) }
        messages.emit(ObesEvent.ShowHome)
    }

    fun exitDemo() = perform("Demo modu kapatılamadı.") {
        val real = state.value.preferences.real
        controls.value = AcademicControls()
        preferences.update { it.copy(demoProfile = null) }
        messages.emit(if (real == null) ObesEvent.ShowLogin else ObesEvent.ShowHome)
    }

    fun signIn(profile: UniversityProfile, url: String, userAgent: String, completed: (Boolean) -> Unit) =
        perform("Oturum aktarılamadı.") {
            val account = StudyAccount.Real(profile.id, UUID.randomUUID().toString())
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
                    val diagnostic = diagnoseSync(profile, failure)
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
        val previous = state.value.preferences.real
        repository.markSignedIn(account)
        preferences.update {
            it.copy(
                selectedProfile = profile.id, accountProfile = profile.id, accountId = account.localId,
                demoProfile = null, expiryNoticeAccountId = null,
            )
        }
        controls.value = AcademicControls()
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
            val challenge = renewal.prepare(profile)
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
                        if (current.real == account) current.copy(expiryNoticeAccountId = null) else current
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
            if (stored.value?.selectedProfile != profile.id) preferences.update { it.copy(selectedProfile = profile.id) }
            null
        } catch (failure: IOException) {
            recoveryError(profile, failure, "Üniversite seçimi kaydedilemedi")
        }
        messages.emit(ObesEvent.ShowLogin)
        (notice ?: preferenceError)?.let { messages.emit(ObesEvent.Message(it)) }
    }

    private fun recoveryError(profile: UniversityProfile, failure: IOException, message: String): String {
        val diagnostic = diagnoseSync(profile, failure)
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
        val real = state.value.preferences.real ?: return@perform
        val profile = state.value.profiles.find { it.id == real.profileId } ?: return@perform
        credentialStore.clear()
        cookies.open(profile, real.localId).clearSession()
        preferences.update { it.copy(accountProfile = null, accountId = null, demoProfile = null) }
        controls.value = AcademicControls()
        messages.emit(ObesEvent.ShowLogin)
    }

    fun clearSavedCredentials() = perform("Kayıtlı giriş bilgileri silinemedi.") {
        credentialStore.clear()
        messages.emit(ObesEvent.Message("Kayıtlı giriş bilgileri silindi."))
    }

    fun clearCache() = perform("Önbellek temizlenemedi.") {
        val scope = state.value.preferences.active ?: return@perform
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
