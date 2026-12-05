package com.orbit.productivity.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.orbit.productivity.OrbitApplication
import kotlinx.coroutines.launch

class AlarmTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.orbit.productivity.ALARM_TICK") return
        val pending = goAsync()
        val container = (context.applicationContext as OrbitApplication).container
        container.scope.launch {
            try { container.reminders.reconcile(ReconcileReason.ALARM, fromReceiver = true) }
            catch (error: Exception) { Log.e("OrbitReminders", "Alarm reconciliation failed", error) }
            finally { pending.finish() }
        }
    }
}
