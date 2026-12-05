package com.orbit.productivity.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.orbit.productivity.AppContainer
import com.orbit.productivity.BuildConfig
import com.orbit.productivity.data.entity.AppPreferencesEntity
import com.orbit.productivity.ui.components.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val preferences = container.preferences.preferences
    val status = container.reminders.status
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    fun theme(value: String) = change { container.preferences.theme(value) }
    fun enabled(value: Boolean) = change { container.preferences.notifications(value) }
    fun defaultReminder(value: Int?) = change { container.preferences.defaultReminder(value) }
    fun report(message: String) { mutableError.value = message }
    private fun change(block: suspend () -> Unit) { viewModelScope.launch { try { block(); mutableError.value = null } catch (error: Exception) { mutableError.value = error.message ?: "Unable to save setting" } } }
}

@Composable
fun SettingsScreen(container: AppContainer, onBack: () -> Unit, onRequestNotifications: () -> Unit) {
    val vm: SettingsViewModel = viewModel(factory = viewModelFactory { initializer { SettingsViewModel(container) } })
    val preferences by vm.preferences.collectAsStateWithLifecycle(initialValue = AppPreferencesEntity())
    val status by vm.status.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var reminderDialog by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    fun open(intent: Intent) {
        try { context.startActivity(intent) } catch (_: ActivityNotFoundException) { vm.report("This Android device has no settings screen for that action.") }
    }
    Scaffold(topBar = { ScreenHeader("Settings", onBack) }, contentWindowInsets = WindowInsets(0,0,0,0)) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ErrorMessage(error)
            ProductivityCard {
                Text("Theme", style = MaterialTheme.typography.titleLarge)
                listOf("DARK_HIGH_CONTRAST" to "Dark High Contrast", "OLED_BLACK" to "OLED Black").forEach { (key, label) ->
                    Row(Modifier.fillMaxWidth().clickable { vm.theme(key) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = preferences.theme == key, onClick = { vm.theme(key) }); Text(label)
                    }
                }
            }
            ProductivityCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Notifications", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Switch(checked = preferences.notificationsEnabled, onCheckedChange = { vm.enabled(it); if (it) onRequestNotifications() })
                }
                Text(if (!preferences.notificationsEnabled) "Off · reminders retained, delivery paused" else if (!status.notificationsAllowed) "Blocked by Android permission" else "Allowed by Android")
                Text("Task reminders: ${if (status.taskChannelAllowed) "Allowed" else "Blocked"}")
                Text("Habit reminders: ${if (status.habitChannelAllowed) "Allowed" else "Blocked"}")
                if (Build.VERSION.SDK_INT >= 33 && !status.notificationsAllowed && preferences.notificationsEnabled)
                    Button(onClick = onRequestNotifications) { Text("Allow notifications") }
                OutlinedButton(onClick = { open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text("Open notification settings") }
                Text(if (status.exactAllowed) "Precise reminders allowed" else "Precise reminders not allowed; Android may delay delivery", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (Build.VERSION.SDK_INT >= 31) OutlinedButton(onClick = {
                    open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                }) { Text("Alarms & reminders access") }
                ErrorMessage(status.error)
            }
            ProductivityCard {
                Text("Default task reminder", style = MaterialTheme.typography.titleLarge)
                Text(preferences.defaultTaskReminderOffsetMinutes?.let { ReminderLabels[it] } ?: "None")
                Text("Applies only to new tasks with a date and time.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { reminderDialog = true }) { Text("Choose default reminder") }
            }
            ProductivityCard {
                Text("Orbit ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
                Text("Offline. Data stays on this device.")
                Text("Android 8.0 and newer. No account, connection, or cloud backup is required.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Reminders need notification permission and enabled channels. Precise-alarm access improves timing; Doze and manufacturer restrictions can still delay delivery.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Closing or swiping away Orbit does not disable reminders. Android Force stop disables app alarms until you reopen Orbit. Revoking precise-alarm access also cancels alarms; reopen Orbit to recover with reduced precision.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Reboot recovery starts after the device is unlocked. Notes auto-save after a short pause; Back waits for saving. Abrupt power loss during that pause cannot be guaranteed lossless.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (reminderDialog) AlertDialog(onDismissRequest = { reminderDialog = false }, title = { Text("Default task reminder") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            val choices = listOf<Int?>(null) + ReminderLabels.keys
            choices.forEach { offset -> Row(Modifier.fillMaxWidth().clickable { vm.defaultReminder(offset); reminderDialog = false }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = preferences.defaultTaskReminderOffsetMinutes == offset, onClick = { vm.defaultReminder(offset); reminderDialog = false })
                Text(offset?.let { ReminderLabels[it] } ?: "None")
            } }
        } }, confirmButton = { TextButton(onClick = { reminderDialog = false }) { Text("Close") } })
}
