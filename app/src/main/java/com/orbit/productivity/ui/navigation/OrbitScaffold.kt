package com.orbit.productivity.ui.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Note
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.orbit.productivity.ui.components.ScreenHeader

internal val MainDestinations = setOf("notes", "tasks", "calendar", "habits")
private data class OrbitTab(val route: String, val label: String, val icon: ImageVector)
private val tabs = listOf(OrbitTab("notes", "Notes", Icons.AutoMirrored.Filled.Note),
    OrbitTab("tasks", "Tasks", Icons.Default.CheckCircleOutline), OrbitTab("calendar", "Calendar", Icons.Default.CalendarMonth),
    OrbitTab("habits", "Habits", Icons.Default.Loop))

@Composable
fun OrbitScaffold(route: String?, onSelectTab: (String) -> Unit, onOpenSettings: () -> Unit,
    snackbar: SnackbarHostState, content: @Composable (PaddingValues) -> Unit) {
    val main = tabs.firstOrNull { it.route == route }
    Scaffold(modifier = Modifier.fillMaxSize(), snackbarHost = { SnackbarHost(snackbar) },
        topBar = { if (main != null) Column(Modifier.windowInsetsPadding(WindowInsets.statusBars)) {
            ScreenHeader(main.label, actions = { IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, "Settings") } })
        } },
        bottomBar = { if (main != null) NavigationBar {
            tabs.forEach { tab -> NavigationBarItem(selected = route == tab.route,
                onClick = { onSelectTab(tab.route) }, icon = { Icon(tab.icon, null) }, label = { Text(tab.label) }) }
        } }, contentWindowInsets = WindowInsets.safeDrawing, content = content)
}
