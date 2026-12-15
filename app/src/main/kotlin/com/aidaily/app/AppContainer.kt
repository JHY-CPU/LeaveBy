package com.aidaily.app

import android.content.Context
import com.aidaily.app.data.DailyRepository
import com.aidaily.app.data.PreferencesStore
import com.aidaily.app.ocr.MlKitOcrEngine
import com.aidaily.app.ocr.OcrEngine
import com.aidaily.app.reminder.NotificationHelper
import com.aidaily.app.reminder.ReminderScheduler
import com.aidaily.core.database.DailyDatabase
import com.aidaily.core.scheduling.SchedulingEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val database: DailyDatabase = DailyDatabase.build(appContext)
    val scheduling = SchedulingEngine()
    val preferences = PreferencesStore(appContext)
    val repository = DailyRepository(appContext, database, scheduling)
    val ocr: OcrEngine = MlKitOcrEngine(appContext)
    val notificationHelper = NotificationHelper(appContext)
    val reminderScheduler = ReminderScheduler(appContext, database.dailyDao(), scheduling, notificationHelper)

    private val initMutex = Mutex()

    @Volatile
    var initialized: Boolean = false
        private set

    suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            notificationHelper.ensureChannels()
            val prefs = preferences.preferences.first()
            if (!prefs.seededV1) {
                repository.seedDemo()
                preferences.markSeeded()
            } else {
                repository.ensureMeta()
            }
            initialized = true
        }
    }
}
