package com.orbit.productivity

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.orbit.productivity.notifications.ReconcileReason
import com.orbit.productivity.ui.navigation.OrbitNavHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val reminderEntry = MutableStateFlow<ReminderEntry?>(null)
    private val container get() = (application as OrbitApplication).container
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        acceptIntent(intent)
        setContent { OrbitNavHost(container, reminderEntry) { reminderEntry.value = null } }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptIntent(intent)
    }
    private fun acceptIntent(intent: Intent?) {
        if (intent?.action != "com.orbit.productivity.OPEN_REMINDER") return
        val kind = intent.getStringExtra("reminderKind")
        val id = intent.getLongExtra("ownerId", -1)
        if (kind in setOf("TASK", "HABIT") && id > 0) reminderEntry.value = ReminderEntry(kind!!, id)
    }
    override fun onResume() {
        super.onResume()
        container.reminders.refreshStatus()
        container.scope.launch {
            try {
                container.tasks.ensureOccurrencesThrough(java.time.LocalDate.now(container.clock).plusDays(60))
                container.reminders.reconcile(ReconcileReason.APP_RESUME)
            } catch (error: Exception) { android.util.Log.e("Orbit", "Foreground data recovery failed", error) }
        }
    }
}
data class ReminderEntry(val kind: String, val ownerId: Long)
