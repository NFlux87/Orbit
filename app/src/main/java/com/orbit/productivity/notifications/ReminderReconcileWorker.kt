package com.orbit.productivity.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.orbit.productivity.OrbitApplication

class ReminderReconcileWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as OrbitApplication).container
        container.reminders.reconcile(ReconcileReason.RECOVERY)
        return Result.success()
    }
}
