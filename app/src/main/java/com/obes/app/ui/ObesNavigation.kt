package com.obes.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.obes.app.NotificationDestination
import com.obes.app.domain.academic.AccountSlot
import com.obes.app.domain.academic.SessionStatus
import com.obes.app.domain.academic.SyncStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.ui.theme.ObesTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Composable
internal fun ObesNavigation(notificationDestinations: Flow<NotificationDestination>, viewModel: ObesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = rememberNavController()
    val notices = remember { SnackbarHostState() }
    fun showTopLevel(route: String) {
        if (navigator.currentDestination?.route != route) {
            navigator.navigate(route) {
                popUpTo("obes_root")
                launchSingleTop = true
            }
        }
    }
    ObesTheme(state.preferences.theme, state.preferences.dynamicColor) {
        if (!state.ready) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.named("OBES yükleniyor"))
            }
            return@ObesTheme
        }
        val start = remember { if (state.preferences.active == null) "login" else "home" }
        LaunchedEffect(viewModel, navigator) {
            viewModel.events.collect { event ->
                when (event) {
                    ObesEvent.ShowBrowser -> navigator.navigate("browser/obs") { launchSingleTop = true }
                    ObesEvent.ShowEDevlet -> navigator.navigate("browser/edevlet") { launchSingleTop = true }
                    ObesEvent.ShowHome, ObesEvent.ShowLogin -> {
                        showTopLevel(if (event == ObesEvent.ShowHome) "home" else "login")
                    }
                    is ObesEvent.Message -> launch { notices.showSnackbar(event.text) }
                }
            }
        }
        LaunchedEffect(notificationDestinations, navigator) {
            notificationDestinations.collect { viewModel.openNotificationGrades(it.slot, it.exams) }
        }
        NavHost(navigator, startDestination = start, route = "obes_root") {
            composable("login") { key(state.preferences.activeSlot) { LoginScreen(state, viewModel, notices) } }
            composable("home") {
                if (state.preferences.active != null) key(state.preferences.active) { AcademicHome(state, viewModel, notices) }
                else {
                    LaunchedEffect(navigator) { showTopLevel("login") }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.named("OBES yükleniyor"))
                    }
                }
            }
            composable("browser/{provider}") { entry ->
                val eDevlet = entry.arguments?.getString("provider") == "edevlet"
                val slot = remember { state.preferences.activeSlot }
                val browserProfile = remember { state.loginProfile }
                browserProfile?.let { profile ->
                    ObsBrowserScreen(profile, state.busy, notices, { navigator.popBackStack() }, eDevlet) { url, userAgent, completed ->
                        viewModel.signIn(profile, url, userAgent, slot, completed)
                    }
                }
            }
        }
    }
}

internal fun SessionStatus.loginMessage() = when (this) {
    SessionStatus.COOKIE_MISSING -> "Cihazda geçerli oturum bulunamadı"
    SessionStatus.EXPIRED -> "OBS oturumu sona erdi"
    else -> error("Active sessions need no login prompt")
}

@Composable
internal fun SessionBanner(sync: SyncStatus, busy: Boolean, recover: () -> Unit) {
    if (!sync.session.requiresLogin) return
    Surface(
        onClick = recover, enabled = !busy, color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(sync.session.loginMessage(), style = MaterialTheme.typography.titleSmall)
                sync.lastSuccessAt?.let {
                    val date = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())
                    val formatted = date.format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Turkish))
                    Text("Son tam eşitleme · $formatted", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text("Yeniden giriş", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AcademicHome(state: ObesUiState, viewModel: ObesViewModel, notices: SnackbarHostState) {
    val demo = state.preferences.active is StudyAccount.Demo
    val recovery by viewModel.quickReAuth.collectAsStateWithLifecycle()
    val academicTab = state.controls.tab != ObesTab.SETTINGS
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("OBES", style = MaterialTheme.typography.titleLarge)
                        state.profile?.let {
                            Text(it.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                actions = {
                    if (academicTab && state.controls.tab != ObesTab.SUMMARY) {
                        IconButton(onClick = viewModel::refresh, enabled = !state.busy) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Yenile")
                        }
                    }
                    IconButton(onClick = { viewModel.selectTab(ObesTab.SETTINGS) }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Ayarlar")
                    }
                    if (demo) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.padding(end = 16.dp),
                        ) {
                            Text("Demo Modu", Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        WorkspaceMenu(state.preferences.activeSlot, !state.busy, viewModel::selectWorkspace)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            BoxWithConstraints {
                val showLabels = maxWidth >= 345.dp && LocalDensity.current.fontScale <= 1.25f
                NavigationBar {
                    ObesTab.entries.filter { it != ObesTab.SETTINGS }.forEach { tab ->
                        NavigationBarItem(
                            selected = state.controls.tab == tab, onClick = { viewModel.selectTab(tab) },
                            modifier = Modifier.named("${tab.label} sekmesi"),
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = if (showLabels) ({ Text(if (tab == ObesTab.ATTENDANCE) "Devam-\nsızlık" else tab.label, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) }) else null,
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(notices) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            val publicFeed = state.controls.tab == ObesTab.ANNOUNCEMENTS &&
                state.controls.announcementSource != com.obes.app.domain.academic.AnnouncementSourceType.OBS
            if (!demo && !publicFeed) SessionBanner(state.cached.sync, state.busy, viewModel::recoverExpiredSession)
            if (academicTab) PullToRefreshBox(
                isRefreshing = state.busy, onRefresh = viewModel::refresh,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                when (state.controls.tab) {
                    ObesTab.SUMMARY -> DashboardScreen(state, viewModel)
                    ObesTab.GRADES -> GradesScreen(state, viewModel)
                    ObesTab.SCHEDULE -> ProgramScreen(state, viewModel)
                    ObesTab.ATTENDANCE -> AttendanceScreen(state, viewModel)
                    ObesTab.ANNOUNCEMENTS -> AnnouncementsScreen(state, viewModel)
                    ObesTab.SETTINGS -> Unit
                }
            } else {
                SettingsScreen(state, viewModel)
            }
        }
    }
    if (!demo) recovery?.let {
        QuickReAuthBottomSheet(it, viewModel::chooseRecoveryMethod, viewModel::reloadQuickChallenge, viewModel::verifyQuickReAuth, viewModel::dismissQuickReAuth)
    }
}

@Composable
internal fun WorkspaceMenu(activeSlot: AccountSlot, enabled: Boolean, onSelect: (AccountSlot) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.named("Bölüm değiştir, ${activeSlot.sectionLabel}"),
        ) {
            Text(activeSlot.sectionLabel.substringBefore(' '), maxLines = 1)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            AccountSlot.entries.forEach { slot ->
                val isActive = slot == activeSlot
                DropdownMenuItem(
                    text = { Text(slot.sectionLabel) },
                    onClick = {
                        expanded = false
                        onSelect(slot)
                    },
                    modifier = Modifier.semantics { selected = isActive },
                    trailingIcon = if (isActive) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                )
            }
        }
    }
}

private val AccountSlot.sectionLabel get() = when (this) {
    AccountSlot.PRIMARY -> "Birincil Bölüm"
    AccountSlot.SECONDARY -> "İkincil Bölüm"
}

private val ObesTab.icon get() = when (this) {
    ObesTab.SUMMARY -> Icons.Filled.Home
    ObesTab.GRADES -> Icons.AutoMirrored.Filled.List
    ObesTab.SCHEDULE -> Icons.Filled.DateRange
    ObesTab.ATTENDANCE -> Icons.Filled.CheckCircle
    ObesTab.ANNOUNCEMENTS -> Icons.Filled.Notifications
    ObesTab.SETTINGS -> Icons.Filled.Settings
}

internal fun Modifier.named(label: String) = semantics { contentDescription = label }
