package com.orbit.productivity.notifications

enum class ReconcileReason { APP_START, APP_RESUME, DATA_CHANGE, ALARM, BOOT, PACKAGE_REPLACED, CLOCK_CHANGE, PERMISSION_CHANGE, PREFERENCES_CHANGE, RECOVERY }
interface ReminderReconciler {
    suspend fun reconcile(reason: ReconcileReason, fromReceiver: Boolean = false)
    suspend fun cancelTaskNotification(occurrenceId: Long)
    suspend fun cancelHabitNotifications(habitId: Long, epochDay: Long? = null)
}
