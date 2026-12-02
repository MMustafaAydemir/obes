package com.obes.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.obes.app.data.profile.LocalPreferencesStore
import com.obes.app.data.remote.ObsAccessException
import com.obes.app.data.remote.ObsClientFactory
import com.obes.app.data.remote.ObsRequestTrace
import com.obes.app.data.remote.diagnoseSync
import com.obes.app.data.remote.reportSyncDiagnostic
import com.obes.app.data.session.ObsCookieStore
import com.obes.app.data.session.WebViewCookieImporter
import com.obes.app.domain.academic.*
import com.obes.app.domain.profile.*
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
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
    val term: String? get() = controls.term?.takeIf { it in cached.data.termLabels }
        ?: cached.data.scheduleTerm ?: cached.data.termLabels.keys.maxOrNull()
}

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
) : ViewModel() {
    private val available = MutableStateFlow<List<UniversityProfile>?>(null)
    private val controls = MutableStateFlow(AcademicControls())
    private val busy = MutableStateFlow(false)
    private val messages = MutableSharedFlow<ObesEvent>(extraBufferCapacity = 4)
    val events = messages.asSharedFlow()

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

    fun selectProfile(id: String) = changePreferences { it.copy(selectedProfile = id) }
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
        if (!busy.value && state.value.profile != null) messages.tryEmit(ObesEvent.ShowBrowser)
    }

    fun enterDemo() = perform("Demo verisi açılamadı.") {
        val profile = state.value.profile ?: return@perform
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
                    withContext(Dispatchers.IO) { obsClients.create(profile, account.localId).open("grades") }
                } catch (failure: IOException) {
                    val diagnostic = diagnoseSync(profile, failure)
                    reportSyncDiagnostic(diagnostic)
                    messages.emit(ObesEvent.Message("OBS oturumu doğrulanamadı (Kod: ${diagnostic.code.value})"))
                    return@perform
                }
                repository.markSignedIn(account)
                val old = state.value.preferences.real
                preferences.update {
                    it.copy(
                        selectedProfile = profile.id, accountProfile = profile.id, accountId = account.localId,
                        demoProfile = null, expiryNoticeAccountId = null,
                    )
                }
                imported = true
                controls.value = AcademicControls()
                completed(true)
                messages.emit(ObesEvent.ShowHome)
                if (old != null) {
                    state.value.profiles.find { it.id == old.profileId }?.let {
                        cookies.open(it, old.localId).clearSession()
                    }
                }
                notifySync(repository.refresh(account, profile, SyncTrigger.BACKGROUND))
            } finally {
                if (!imported) {
                    withContext(NonCancellable) { runCatching { cookies.open(profile, account.localId).clearSession() } }
                    completed(false)
                }
            }
        }

    fun refresh() = perform("Veriler yenilenemedi.") {
        val profile = state.value.profile ?: return@perform
        when (val account = state.value.preferences.active) {
            is StudyAccount.Real -> notifySync(repository.refresh(account, profile))
            is StudyAccount.Demo -> {
                repository.enableDemo(profile)
                messages.emit(ObesEvent.Message("Demo verileri yenilendi."))
            }
            null -> Unit
        }
    }

    fun signOut() = perform("Oturum kapatılamadı.") {
        val real = state.value.preferences.real ?: return@perform
        val profile = state.value.profiles.find { it.id == real.profileId } ?: return@perform
        cookies.open(profile, real.localId).clearSession()
        preferences.update { it.copy(accountProfile = null, accountId = null, demoProfile = null) }
        controls.value = AcademicControls()
        messages.emit(ObesEvent.ShowLogin)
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
        if (!busy.compareAndSet(false, true)) return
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
