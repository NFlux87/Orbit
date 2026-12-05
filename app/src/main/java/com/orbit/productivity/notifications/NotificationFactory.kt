package com.orbit.productivity.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.orbit.productivity.R
import com.orbit.productivity.data.entity.*
import com.orbit.productivity.ui.components.dateLabel
import com.orbit.productivity.ui.components.timeLabel
import java.time.LocalDate

class NotificationFactory(private val context: Context) {
    val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)
    init {
        manager.createNotificationChannels(listOf(
            NotificationChannel(TASK_CHANNEL, "Task reminders", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(HABIT_CHANNEL, "Habit reminders", NotificationManager.IMPORTANCE_HIGH)
        ))
    }
    fun allowed(kind: String): Boolean = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        manager.getNotificationChannel(if (kind == "TASK") TASK_CHANNEL else HABIT_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    fun activeEventKeys(): Map<String, String?> = manager.activeNotifications.associate { it.tag.orEmpty() to it.notification.extras.getString(EVENT_KEY) }
    fun cancel(event: ReminderEventEntity) = manager.cancel(ReminderPlanning.ownerTag(event), 0)
    fun cancelTask(id: Long) = manager.cancel("task/$id", 0)
    fun cancelHabit(id: Long, day: Long) = manager.cancel("habit/$id/$day", 0)
    private fun action(action: String, owner: Long, day: Long?): PendingIntent {
        val intent = Intent().setClassName(context, "com.orbit.productivity.notifications.ReminderActionReceiver").setAction("com.orbit.productivity.$action")
            .setData(Uri.parse("orbit://action/$action/$owner/${day ?: "once"}"))
            .putExtra("ownerId", owner).putExtra("epochDay", day ?: Long.MIN_VALUE)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    private fun content(event: ReminderEventEntity): PendingIntent {
        val owner = event.taskOccurrenceId ?: event.habitId!!
        val intent = Intent().setClassName(context, "com.orbit.productivity.MainActivity")
            .setAction("com.orbit.productivity.OPEN_REMINDER")
            .setData(Uri.parse("orbit://open/${event.kind}/$owner/${event.scheduledEpochDay ?: "once"}"))
            .putExtra("reminderKind", event.kind).putExtra("ownerId", owner)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    fun post(event: ReminderEventEntity, task: TaskOccurrenceEntity?, habit: HabitEntity?, today: LocalDate, active: Map<String, String?>) {
        val tag = ReminderPlanning.ownerTag(event)
        val title = task?.titleSnapshot ?: habit!!.name
        val body = if (task != null) {
            val date = task.dueEpochDay?.let(LocalDate::ofEpochDay)
            "Due at ${task.dueMinuteOfDay?.let(::timeLabel)}${if (date != null && date != today) " · ${dateLabel(date)}" else ""}"
        } else "Time for today's ${habit!!.name}."
        val owner = event.taskOccurrenceId ?: event.habitId!!
        val extras = Bundle().apply { putString(EVENT_KEY, event.key) }
        val notification = NotificationCompat.Builder(context, if (task != null) TASK_CHANNEL else HABIT_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body)).setContentIntent(content(event))
            .setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(active[tag] == event.key).addExtras(extras)
            .addAction(0, "DONE", action(if (task != null) "TASK_DONE" else "HABIT_DONE", owner, event.scheduledEpochDay))
            .addAction(0, if (task != null) "SNOOZE" else "REMIND LATER", action(if (task != null) "TASK_SNOOZE" else "HABIT_REMIND_LATER", owner, event.scheduledEpochDay))
            .build()
        manager.notify(tag, 0, notification)
    }
    companion object {
        const val TASK_CHANNEL = "task_reminders"
        const val HABIT_CHANNEL = "habit_reminders"
        const val EVENT_KEY = "orbit.reminder.eventKey"
    }
}
