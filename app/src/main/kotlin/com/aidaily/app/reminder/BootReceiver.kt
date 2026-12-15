package com.aidaily.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aidaily.app.DailyApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/** 重启、改时区或手动校时后，从 Room 重建仍有效的提醒；过期提醒不会补发。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in ACCEPTED_ACTIONS) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? DailyApplication ?: return@launch
                app.container.reminderScheduler.cancelTracked()
                app.container.reminderScheduler.rescheduleFromDatabase(LocalDateTime.now())
            } catch (_: Exception) {
                // 重建失败时首页仍保留待办，下一次打开应用还会再对账。
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val ACCEPTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON",
        )
    }
}
