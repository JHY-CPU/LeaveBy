package com.aidaily.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aidaily.app.DailyApplication
import com.aidaily.core.database.toDomain
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.ReminderStatus
import com.aidaily.core.model.ReminderType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * 闹钟回调入口。触发时不直接相信登记时的意图，而是重新读取任务、提醒状态与当前占用：
 * 已完成、已取消、已改期或旧版本的提醒都会被丢弃。
 */
class ReminderReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_REMINDER = "com.aidaily.app.action.REMINDER"
        const val EXTRA_REMINDER_ID = "reminder_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REMINDER) return
        val reminderId = intent.getStringExtra(EXTRA_REMINDER_ID) ?: return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? DailyApplication ?: return@launch
                val container = app.container
                val dao = container.database.dailyDao()
                val reminder = dao.getReminder(reminderId)?.toDomain() ?: return@launch
                if (!reminder.status.isScheduledLive()) return@launch
                val now = LocalDateTime.now()
                val task = dao.getTask(reminder.taskId)?.toDomain()
                if (task == null || task.isTerminal) {
                    dao.updateReminderStatus(reminderId, ReminderStatus.CANCELLED, now)
                    return@launch
                }
                if (now.isAfter(reminder.triggerAt.plusHours(3))) {
                    dao.updateReminderStatus(reminderId, ReminderStatus.EXPIRED, now)
                    return@launch
                }
                when (reminder.type) {
                    ReminderType.FOLLOW_UP -> {
                        val active = dao.getFollowUpsForTask(task.id).any { it.active }
                        if (!active) {
                            dao.updateReminderStatus(reminderId, ReminderStatus.CANCELLED, now)
                            return@launch
                        }
                    }
                    ReminderType.DEADLINE -> {
                        if (task.deadline == null || now.isAfter(task.deadline)) {
                            dao.updateReminderStatus(reminderId, ReminderStatus.EXPIRED, now)
                            return@launch
                        }
                    }
                    ReminderType.PLANNED_DEPARTURE,
                    ReminderType.LATEST_DEPARTURE -> {
                        val blocks = dao.getAllBlocks().map { it.toDomain() }
                        val taskBlocks = blocks.filter { it.taskId == task.id && it.kind == BlockKind.TASK }
                        if (taskBlocks.isEmpty()) {
                            dao.updateReminderStatus(reminderId, ReminderStatus.CANCELLED, now)
                            return@launch
                        }
                        val plan = container.scheduling.planTask(
                            task = task,
                            date = now.toLocalDate(),
                            now = now,
                            blocks = blocks.filterNot { it.taskId == task.id && it.kind == BlockKind.TASK },
                        )
                        if (plan.latestDeparture?.isBefore(now) == true) {
                            dao.updateReminderStatus(reminderId, ReminderStatus.EXPIRED, now)
                            return@launch
                        }
                    }
                }
                container.notificationHelper.show(reminder, task)
                dao.updateReminderStatus(reminderId, ReminderStatus.DELIVERED, now)
            } catch (_: Exception) {
                // 提醒失败不能崩溃；首页仍保留任务，用户可自行查看。
            } finally {
                pendingResult.finish()
            }
        }
    }
}

private fun ReminderStatus.isScheduledLive(): Boolean =
    this == ReminderStatus.REGISTERED || this == ReminderStatus.PENDING_REGISTER
