package com.orbit.productivity.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.orbit.productivity.OrbitApplication
import kotlinx.coroutines.launch

class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action?.removePrefix("com.orbit.productivity.") ?: return
        if (intent.action != "com.orbit.productivity.$action" || action !in setOf("TASK_DONE", "TASK_SNOOZE", "HABIT_DONE", "HABIT_REMIND_LATER")) return
        val id = intent.getLongExtra("ownerId", -1)
        if (id <= 0) return
        val day = intent.getLongExtra("epochDay", Long.MIN_VALUE).takeUnless { it == Long.MIN_VALUE }
        val pending = goAsync()
        val container = (context.applicationContext as OrbitApplication).container
        container.scope.launch {
            try {
                container.reminders.actionAndReconcile(action, id, day)
            } catch (error: Exception) { Log.e("OrbitReminders", "Reminder action failed", error) }
            finally { pending.finish() }
        }
    }
}
