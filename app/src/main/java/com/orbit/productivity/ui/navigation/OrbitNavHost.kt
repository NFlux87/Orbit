package com.orbit.productivity.ui.navigation

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.orbit.productivity.*
import com.orbit.productivity.data.entity.AppPreferencesEntity
import com.orbit.productivity.notifications.ReconcileReason
import com.orbit.productivity.ui.notes.*
import com.orbit.productivity.ui.tasks.*
import com.orbit.productivity.ui.calendar.*
import com.orbit.productivity.ui.habits.*
import com.orbit.productivity.ui.settings.SettingsScreen
import com.orbit.productivity.ui.theme.OrbitTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate


@Composable
fun OrbitNavHost(container: AppContainer, reminderEntry: StateFlow<ReminderEntry?>, consumeEntry: () -> Unit) {
    val preferences by container.preferences.preferences.collectAsStateWithLifecycle(initialValue = AppPreferencesEntity())
    val initialRoute by produceState<String?>(null) { value = withContext(Dispatchers.IO) { container.preferences.initialize(); container.preferences.current().lastDestination } }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        container.reminders.refreshStatus()
        container.scope.launch { container.reminders.reconcile(ReconcileReason.PERMISSION_CHANGE) }
    }
    val enableReminder: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    OrbitTheme(oled = preferences.theme == "OLED_BLACK") {
        val start = initialRoute
        if (start == null) { Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) { CircularProgressIndicator() } }; return@OrbitTheme }
        val nav = rememberNavController()
        val backStack by nav.currentBackStackEntryAsState()
        val route = backStack?.destination?.route
        val main = route in MainDestinations
        fun selectTab(target: String) {
            nav.navigate(target) { launchSingleTop = true; restoreState = true; popUpTo(nav.graph.findStartDestination().id) { saveState = true } }
            scope.launch { container.preferences.destination(target) }
        }
        val entry by reminderEntry.collectAsStateWithLifecycle()
        LaunchedEffect(entry, start) {
            entry?.let {
                val tab = if (it.kind == "TASK") "tasks" else "habits"
                nav.navigate(tab) { launchSingleTop = true; popUpTo(nav.graph.findStartDestination().id) }
                val exists = if (it.kind == "TASK") container.tasks.observeDetail(it.ownerId).first() != null
                    else container.habits.observeHabit(it.ownerId).first() != null
                if (exists) nav.navigate(if (it.kind == "TASK") "task/${it.ownerId}" else "habit/${it.ownerId}") { launchSingleTop = true }
                container.preferences.destination(tab)
                consumeEntry()
                if (!exists) snackbar.showSnackbar("This reminder's item no longer exists.")
            }
        }
        if (main) BackHandler { (context as? androidx.activity.ComponentActivity)?.finish() }
        OrbitScaffold(route, ::selectTab, { nav.navigate("settings") }, snackbar) { padding ->
            NavHost(navController = nav, startDestination = start, modifier = Modifier.padding(padding).consumeWindowInsets(padding)) {
                composable("notes") { NotesScreen(container) { nav.navigate("note/$it") } }
                composable("tasks") { TasksScreen(container, onCreate = { nav.navigate("task/new") }, onOpen = { nav.navigate("task/$it") }) }
                composable("calendar") { CalendarScreen(container, onCreate = { nav.navigate("task/new?date=$it") }, onOpen = { nav.navigate("task/$it") }) }
                composable("habits") { HabitsScreen(container, onCreate = { nav.navigate("habit/new") }, onOpen = { nav.navigate("habit/$it") }) }
                composable("note/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { back ->
                    NoteEditorScreen(container, back.arguments!!.getLong("id")) { nav.popBackStack() }
                }
                composable("task/new?date={date}", arguments = listOf(navArgument("date") { type = NavType.StringType; nullable = true; defaultValue = null })) { back ->
                    TaskFormScreen(container, null, back.arguments?.getString("date")?.let(LocalDate::parse), { nav.popBackStack() }, { nav.popBackStack() }, enableReminder)
                }
                composable("task/edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { back ->
                    TaskFormScreen(container, back.arguments!!.getLong("id"), null, { nav.popBackStack() }, { nav.popBackStack() }, enableReminder)
                }
                composable("task/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { back ->
                    TaskDetailScreen(container, back.arguments!!.getLong("id"), { nav.popBackStack() }, { nav.navigate("task/edit/$it") })
                }
                composable("habit/new") { HabitFormScreen(container, null, { nav.popBackStack() }, { nav.popBackStack() }, enableReminder) }
                composable("habit/edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { back ->
                    HabitFormScreen(container, back.arguments!!.getLong("id"), { nav.popBackStack() }, { nav.popBackStack() }, enableReminder)
                }
                composable("habit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { back ->
                    HabitDetailScreen(container, back.arguments!!.getLong("id"), { nav.popBackStack() }, { nav.navigate("habit/edit/$it") })
                }
                composable("settings") { SettingsScreen(container, onBack = { nav.popBackStack() }, onRequestNotifications = enableReminder) }
            }
        }
    }
}
