package com.aidaily.app.reminder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.aidaily.app.MainActivity
import com.aidaily.app.R
import com.aidaily.core.model.ReminderIntent
import com.aidaily.core.model.Task

class NotificationHelper(private val context: Context) {
    companion object {
        const val CHANNEL_REMINDERS = "daily_reminders"
        const val EXTRA_OPEN_TASK_ID = "open_task_id"
        const val EXTRA_OPEN_REMINDER_ID = "open_reminder_id"
    }

    private val manager = NotificationManagerCompat.from(context)

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val system = context.getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_REMINDERS,
                "日常提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "你亲自约好的出发、截止和跟进提醒。应用主动建议另受每日预算限制。"
                enableVibration(true)
                setShowBadge(true)
            }
            system.createNotificationChannel(channel)
        }
    }

    fun notificationsPermissionGranted(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
        }
        return manager.areNotificationsEnabled()
    }

    fun systemNotificationsEnabled(): Boolean = notificationsPermissionGranted()

    /**
     * 私有材料（取件码等）的提醒只写“有一件待办”，锁屏不出现具体内容。
     * 返回是否真的投递了系统通知；没有权限时首页与调用方仍保留提示。
     */
    fun show(reminder: ReminderIntent, task: Task?): Boolean {
        ensureChannels()
        if (!notificationsPermissionGranted()) return false
        val isPrivate = task?.materials?.any { it.privateNote != null } == true
        val title = if (isPrivate) "有一件待办" else reminder.title
        val body = if (isPrivate) "点开查看详情，取件码等私密信息只保存在本机。" else reminder.body

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_TASK_ID, reminder.taskId)
            putExtra(EXTRA_OPEN_REMINDER_ID, reminder.id)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            reminder.id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(if (isPrivate) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        return try {
            manager.notify(reminder.id.hashCode(), notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
