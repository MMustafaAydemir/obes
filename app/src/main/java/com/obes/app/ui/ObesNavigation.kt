package com.obes.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.obes.app.domain.academic.SessionStatus
import com.obes.app.domain.academic.StudyAccount
import com.obes.app.ui.theme.ObesTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Composable
fun ObesNavigation(gradeDestinations: Flow<Unit>, viewModel: ObesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = rememberNavController()
    val notices = remember { SnackbarHostState() }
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
                    ObesEvent.ShowBrowser -> navigator.navigate("browser") { launchSingleTop = true }
                    ObesEvent.ShowHome, ObesEvent.ShowLogin -> {
                        navigator.navigate(if (event == ObesEvent.ShowHome) "home" else "login") {
                            popUpTo("obes_root")
                            launchSingleTop = true
                        }
                    }
                    is ObesEvent.Message -> launch { notices.showSnackbar(event.text) }
                }
            }
        }
        LaunchedEffect(gradeDestinations, navigator) {
            gradeDestinations.collect { viewModel.openNotificationGrades() }
        }
        NavHost(navigator, startDestination = start, route = "obes_root") {
            composable("login") { LoginScreen(state, viewModel, notices) }
            composable("home") { AcademicHome(state, viewModel, notices) }
            composable("browser") {
                state.profile?.let { profile ->
                    ObsBrowserScreen(profile, state.busy, notices, { navigator.popBackStack() }) { url, userAgent, completed ->
                        viewModel.signIn(profile, url, userAgent, completed)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AcademicHome(state: ObesUiState, viewModel: ObesViewModel, notices: SnackbarHostState) {
    val demo = state.preferences.active is StudyAccount.Demo
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("OBES", style = MaterialTheme.typography.titleLarge)
                        state.profile?.let {
                            Text(it.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                },
                actions = {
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
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar {
                ObesTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = state.controls.tab == tab, onClick = { viewModel.selectTab(tab) },
                        modifier = Modifier.named("${tab.label} sekmesi"),
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(notices) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (!demo && state.cached.sync.session == SessionStatus.EXPIRED) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Oturum süresi doldu", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = viewModel::openBrowser, enabled = !state.busy) { Text("Yeniden giriş") }
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                when (state.controls.tab) {
                    ObesTab.SUMMARY -> DashboardScreen(state, viewModel)
                    ObesTab.GRADES -> GradesScreen(state, viewModel)
                    ObesTab.SCHEDULE -> ScheduleScreen(state.cached.data.schedule, state.cached.data.courses)
                    ObesTab.ATTENDANCE -> AttendanceScreen(state, viewModel)
                    ObesTab.SETTINGS -> SettingsScreen(state, viewModel)
                }
            }
        }
    }
}

private val ObesTab.icon get() = when (this) {
    ObesTab.SUMMARY -> Icons.Filled.Home
    ObesTab.GRADES -> Icons.AutoMirrored.Filled.List
    ObesTab.SCHEDULE -> Icons.Filled.DateRange
    ObesTab.ATTENDANCE -> Icons.Filled.CheckCircle
    ObesTab.SETTINGS -> Icons.Filled.Settings
}

internal fun Modifier.named(label: String) = semantics { contentDescription = label }
