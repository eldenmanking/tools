package screentime.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import screentime.app.ui.AppTheme
import screentime.app.ui.ListEditor
import screentime.app.ui.ListsScreen
import screentime.app.ui.NowScreen
import screentime.app.ui.PlaceEditor
import screentime.app.ui.RulesScreen
import screentime.app.ui.ScheduleEditor
import screentime.app.ui.SettingsScreen
import screentime.app.ui.nowState
import screentime.core.Allowlist
import screentime.core.Change
import screentime.core.Config
import screentime.core.Place
import screentime.core.Schedule
import screentime.core.Session
import screentime.core.Snapshot

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { App(vm) } }
    }

    override fun onResume() {
        super.onResume()
        vm.refresh()
    }
}

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    NOW("now", "Now", Icons.Filled.Home),
    RULES("rules", "Rules", Icons.Filled.DateRange),
    LISTS("lists", "Lists", Icons.AutoMirrored.Filled.List),
    SETTINGS("settings", "Settings", Icons.Filled.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(vm: MainViewModel) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val missing by vm.missing.collectAsStateWithLifecycle()
    val placesError by vm.placesError.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tab = Tab.entries.firstOrNull { it.route == route }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.refresh() }
    val context = LocalContext.current
    // Runtime permissions are asked for once a run; after that (or once declined for good, when
    // Android won't ask again) the button opens the app's settings screen.
    val asked = remember { mutableSetOf<Need>() }
    fun grant(n: Need) {
        val p = n.permission
        if (p != null && asked.add(n)) ask.launch(p) else context.startActivity(Permissions.settingsIntent(context, n))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tab?.label ?: titleOf(route)) },
                navigationIcon = {
                    if (tab == null && route != null) {
                        IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    }
                },
            )
        },
        bottomBar = {
            if (tab != null) {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = t == tab,
                            onClick = { nav.navigate(t.route) { popUpTo(Tab.NOW.route) { saveState = true }; launchSingleTop = true; restoreState = true } },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val s = snapshot ?: Snapshot()
        val planned = s.planned()
        val pendingKeys = s.waiting(now).map { it.change.key }.toSet()
        NavHost(nav, startDestination = Tab.NOW.route, modifier = Modifier.padding(padding)) {
            composable(Tab.NOW.route) {
                NowScreen(
                    // "Until I leave" needs working geofences, or the lock would only end when ended early.
                    nowState(s, now, vm.zone, vm.canUsePlaces && placesError == null),
                    onLock = vm::lockNow,
                    onBreak = vm::takeBreak,
                    onEndLock = vm::endEarly,
                    onCancelBreak = vm::cancelBreak,
                    onStopExtra = vm::stopExtra,
                    onCancelPending = vm::cancel,
                )
            }
            composable(Tab.RULES.route) {
                RulesScreen(
                    planned.schedules, planned.places, planned.allowlists, vm.placesNote, pendingKeys,
                    onToggleSchedule = { vm.save(Change.PutSchedule(it)) },
                    onTogglePlace = { vm.save(Change.PutPlace(it)) },
                    onEditSchedule = { nav.navigate("schedule/${it ?: NEW}") },
                    onEditPlace = { nav.navigate("place/${it ?: NEW}") },
                    placesError = placesError,
                )
            }
            composable(Tab.LISTS.route) {
                ListsScreen(planned.allowlists, pendingKeys, onEdit = { nav.navigate("list/${it ?: NEW}") })
            }
            composable(Tab.SETTINGS.route) {
                SettingsScreen(
                    planned.settings, planned.allowlists, missing, waiting = "settings" in pendingKeys,
                    onSave = { vm.save(Change.PutSettings(it)) },
                    onGrant = ::grant,
                )
            }
            composable("schedule/{id}") { e ->
                val id = e.arguments?.getString("id")
                val existing = planned.schedules.firstOrNull { it.id == id }
                val start = remember { existing ?: Schedule(vm.newId(), "", days = (1..5).toSet(), start = 9 * 60, end = 17 * 60, allowlistId = planned.allowlists.firstOrNull()?.id) }
                ScheduleEditor(
                    start, planned.allowlists, isNew = existing == null,
                    onSave = { vm.save(Change.PutSchedule(it)) { nav.popBackStack() } },
                    onDelete = { vm.save(Change.Delete(Change.Kind.SCHEDULE, start.id)) { nav.popBackStack() } },
                )
            }
            composable("place/{id}") { e ->
                val id = e.arguments?.getString("id")
                val existing = planned.places.firstOrNull { it.id == id }
                val start = remember { existing ?: Place(vm.newId(), "", 0.0, 0.0, allowlistId = planned.allowlists.firstOrNull()?.id) }
                PlaceEditor(
                    start, planned.allowlists, isNew = existing == null,
                    onHere = vm::here,
                    onSave = { vm.save(Change.PutPlace(it)) { nav.popBackStack() } },
                    onDelete = { vm.save(Change.Delete(Change.Kind.PLACE, start.id)) { nav.popBackStack() } },
                )
            }
            composable("list/{id}") { e ->
                val id = e.arguments?.getString("id")
                val existing = planned.allowlists.firstOrNull { it.id == id }
                val start = remember { existing ?: Allowlist(vm.newId(), "") }
                ListEditor(
                    start, apps, isNew = existing == null, inUse = usedBy(planned, s.sessions, start.id),
                    onSave = { vm.save(Change.PutAllowlist(it)) { nav.popBackStack() } },
                    onDelete = { vm.save(Change.Delete(Change.Kind.ALLOWLIST, start.id)) { nav.popBackStack() } },
                )
            }
        }
    }
}

private const val NEW = "new"

private fun titleOf(route: String?) = when (route?.substringBefore('/')) {
    "schedule" -> "Schedule"
    "place" -> "Place"
    "list" -> "List"
    else -> ""
}

/** What uses the list [id] ("the schedule Work hours"), or null when nothing does. */
private fun usedBy(config: Config, sessions: List<Session>, id: String): String? = listOfNotNull(
    config.schedules.firstOrNull { it.allowlistId == id }?.let { "the schedule ${it.name}" },
    config.places.firstOrNull { it.allowlistId == id && it.action != null }?.let { "the place ${it.name}" },
    "the default".takeIf { config.settings.defaultAllowlistId == id },
    "a lock now".takeIf { sessions.any { it.allowlistId == id } },
).firstOrNull()
