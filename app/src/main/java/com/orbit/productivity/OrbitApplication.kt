package com.orbit.productivity

import android.app.Application
import android.util.Log
import com.orbit.productivity.notifications.ReconcileReason
import kotlinx.coroutines.launch

class OrbitApplication : Application() {
    lateinit var container: AppContainer
        private set
    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.scope.launch {
            try { container.preferences.initialize(); container.reminders.reconcile(ReconcileReason.APP_START) }
            catch (error: Exception) { Log.e("Orbit", "Local initialization failed", error) }
        }
    }
}
