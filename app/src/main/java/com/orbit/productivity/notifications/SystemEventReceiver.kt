package com.orbit.productivity.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.orbit.productivity.OrbitApplication
import kotlinx.coroutines.launch

class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> ReconcileReason.BOOT
            Intent.ACTION_MY_PACKAGE_REPLACED -> ReconcileReason.PACKAGE_REPLACED
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> ReconcileReason.CLOCK_CHANGE
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> ReconcileReason.PERMISSION_CHANGE
            else -> return
        }
        val pending = goAsync()
        val container = (context.applicationContext as OrbitApplication).container
        container.scope.launch {
            try { container.reminders.reconcile(reason, fromReceiver = true) }
            catch (error: Exception) { Log.e("OrbitReminders", "System recovery failed", error) }
            finally { pending.finish() }
        }
    }
}
