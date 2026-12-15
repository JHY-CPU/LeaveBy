package com.aidaily.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.aidaily.core.database.DailyDao
import com.aidaily.core.database.toDomain
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.ReminderIntent
import com.aidaily.core.model.ReminderStatus
import com.aidaily.core.model.ReminderType
import com.aidaily.core.model.ScheduleBlock
import com.aidaily.core.model.Task
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.scheduling.ScheduleStatus
import com.aidaily.core.scheduling.SchedulingEngine
import java.time.LocalDateTime
import java.time.ZoneId

data class DemoDelivery(
    val reminderId: String,
    val title: String,
    val body: String,
    val postedSystemNotification: Boolean,
)

/**
 * 系统提醒的唯一登记处。
 * - 真实模式：AlarmManager 登记；权限允许时优先精确，否则退化为近似提醒。
 * - 演示模式：时间由固定时钟推进，不向系统排真实闹钟；推进检查点时在应用内/系统通知里触发一次。
 * 旧提醒在每次改期、完成、取消时先标记 CANCELLED，因此旧回调即使被系统延迟唤醒也不会弹通知。
 */
class ReminderScheduler(
    private val context: Context,
    private val dao: DailyDao,
    private val engine: SchedulingEngine,
    private val notificationHelper: NotificationHelper,
) {
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)
    private val scheduledIds = mutableSetOf<String>()

    fun canScheduleExactAlarms(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return alarmManager.canScheduleExactAlarms()
    }

    suspend fun reconcile(
        reminders: List<ReminderIntent>,
        tasks: List<Task>,
        demoMode: Boolean,
        now: LocalDateTime,
    ) {
        val taskById = tasks.associateBy { it.id }
        if (demoMode) {
            // 切回演示模式时，不允许之前真实模式登记的闹钟继续打扰。
            cancelTracked()
            return
        }
        val live = reminders.filter { reminder ->
            val task = taskById[reminder.taskId]
            reminder.status.isLive() && task != null && !task.isTerminal && reminder.triggerAt.isAfter(now)
        }
        val liveIds = live.map { it.id }.toSet()
        scheduledIds.filterNot { it in liveIds }.toList().forEach { id ->
            cancelAlarm(id)
            scheduledIds.remove(id)
        }
        for (reminder in live) {
            scheduleAlarm(reminder)
            scheduledIds += reminder.id
            if (reminder.status != ReminderStatus.REGISTERED) {
                runCatching { dao.updateReminderStatus(reminder.id, ReminderStatus.REGISTERED, now) }
            }
        }
    }

    private fun scheduleAlarm(reminder: ReminderIntent) {
        val triggerMillis = reminder.triggerAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pendingIntent = reminderPendingIntent(reminder.id)
        val exact = canScheduleExactAlarms()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !exact) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
        }
    }

    private fun cancelAlarm(reminderId: String) {
        runCatching { alarmManager.cancel(reminderPendingIntent(reminderId)) }
    }

    private fun reminderPendingIntent(reminderId: String): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_REMINDER
            putExtra(ReminderReceiver.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            context,
            reminderId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun cancelTracked() {
        scheduledIds.toList().forEach { cancelAlarm(it) }
        scheduledIds.clear()
    }

    /**
     * 演示时钟只向前推进时触发一次。延迟跳转仍会重新核对窗口与任务状态；
     * 过期的旧提醒不会补发，已经提醒过的提醒也不会重复。
     */
    suspend fun deliverDemoReminders(
        previousMinute: Int?,
        currentMinute: Int,
        now: LocalDateTime,
        reminders: List<ReminderIntent>,
        tasks: List<Task>,
        blocks: List<ScheduleBlock>,
    ): List<DemoDelivery> {
        if (previousMinute == null || currentMinute <= previousMinute) return emptyList()
        val today = now.toLocalDate()
        val taskById = tasks.associateBy { it.id }
        val deliveries = mutableListOf<DemoDelivery>()
        for (reminder in reminders) {
            if (!reminder.status.isLive()) continue
            if (reminder.triggerAt.toLocalDate() != today) continue
            val minute = reminder.triggerAt.hour * 60 + reminder.triggerAt.minute
            if (minute <= previousMinute || minute > currentMinute) continue
            val task = taskById[reminder.taskId]
            if (task == null || task.isTerminal) {
                dao.updateReminderStatus(reminder.id, ReminderStatus.CANCELLED, now)
                continue
            }
            val lateMinutes = currentMinute - minute
            val valid = when (reminder.type) {
                ReminderType.FOLLOW_UP -> {
                    val activeFollowUp = dao.getFollowUpsForTask(task.id).any { it.active }
                    // 跟进不会因为晚了几个小时就失效；只要还在等、且仍是同一天，就值得提醒一次。
                    activeFollowUp && lateMinutes <= 12 * 60
                }
                ReminderType.PLANNED_DEPARTURE,
                ReminderType.LATEST_DEPARTURE -> {
                    val taskBlocks = blocks.filter { it.taskId == task.id && it.kind == BlockKind.TASK }
                    if (taskBlocks.isEmpty()) {
                        false
                    } else {
                        val plan = engine.planTask(
                            task = task,
                            date = today,
                            now = now,
                            blocks = blocks.filterNot { it.taskId == task.id && it.kind == BlockKind.TASK },
                        )
                        val block = taskBlocks.firstOrNull()
                        val matchesCurrentSchedule = when (reminder.type) {
                            ReminderType.PLANNED_DEPARTURE -> block != null && reminder.triggerAt == block.start
                            else -> plan.latestDeparture != null && reminder.triggerAt == plan.latestDeparture
                        }
                        matchesCurrentSchedule &&
                            lateMinutes <= 180 &&
                            plan.status == ScheduleStatus.READY &&
                            plan.latestDeparture?.isBefore(now) != true
                    }
                }
                ReminderType.DEADLINE -> {
                    task.deadline != null && !now.isAfter(task.deadline) && lateMinutes <= 180
                }
            }
            if (!valid) {
                val expired = lateMinutes > 180 || (reminder.type != ReminderType.FOLLOW_UP && now.isAfter(task.deadline ?: now))
                dao.updateReminderStatus(
                    reminder.id,
                    if (expired) ReminderStatus.EXPIRED else ReminderStatus.CANCELLED,
                    now,
                )
                continue
            }
            val posted = notificationHelper.show(reminder, task)
            val isPrivate = task.materials.any { it.privateNote != null }
            val title = if (isPrivate) "有一件待办" else reminder.title
            val body = if (isPrivate) "点开查看详情，取件码等私密信息只保存在本机。" else reminder.body
            deliveries += DemoDelivery(reminder.id, title, body, posted)
            dao.updateReminderStatus(reminder.id, ReminderStatus.DELIVERED, now)
        }
        return deliveries
    }

    suspend fun rescheduleFromDatabase(now: LocalDateTime) {
        val reminders = dao.getAllReminders().map { it.toDomain() }
        val tasks = dao.getAllTasks().map { it.toDomain() }
        val live = reminders.filter { it.status.isLive() && it.triggerAt.isAfter(now) }
        for (reminder in live) {
            val task = tasks.firstOrNull { it.id == reminder.taskId } ?: continue
            if (task.isTerminal) continue
            scheduleAlarm(reminder)
            scheduledIds += reminder.id
        }
    }
}

private fun ReminderStatus.isLive(): Boolean =
    this == ReminderStatus.PENDING_REGISTER || this == ReminderStatus.REGISTERED || this == ReminderStatus.PENDING_CANCEL
