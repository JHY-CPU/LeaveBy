package com.aidaily.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.aidaily.core.model.ReminderStatus
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.LocalDateTime

@Dao
interface DailyDao {
    // ---------- Drafts ----------
    @Query("SELECT * FROM source_drafts ORDER BY receivedAt DESC")
    fun observeDrafts(): Flow<List<DraftEntity>>

    @Query("SELECT * FROM source_drafts WHERE id = :id")
    suspend fun getDraft(id: String): DraftEntity?

    @Query("SELECT * FROM source_drafts")
    suspend fun getAllDrafts(): List<DraftEntity>

    @Upsert
    suspend fun upsertDraft(draft: DraftEntity)

    @Upsert
    suspend fun upsertDrafts(drafts: List<DraftEntity>)

    @Query("DELETE FROM source_drafts WHERE id = :id")
    suspend fun deleteDraft(id: String)

    @Query("DELETE FROM source_drafts WHERE isDemo = 1")
    suspend fun clearDemoDrafts()

    // ---------- Candidates ----------
    @Query("SELECT * FROM candidates ORDER BY createdAt ASC, id ASC")
    fun observeCandidates(): Flow<List<CandidateEntity>>

    @Query("SELECT * FROM candidates ORDER BY createdAt ASC, id ASC")
    suspend fun getAllCandidates(): List<CandidateEntity>

    @Query("SELECT * FROM candidates WHERE draftId = :draftId ORDER BY createdAt ASC, id ASC")
    suspend fun getCandidatesForDraft(draftId: String): List<CandidateEntity>

    @Query("SELECT * FROM candidates WHERE id = :id")
    suspend fun getCandidate(id: String): CandidateEntity?

    @Upsert
    suspend fun upsertCandidate(candidate: CandidateEntity)

    @Upsert
    suspend fun upsertCandidates(candidates: List<CandidateEntity>)

    @Query("DELETE FROM candidates WHERE draftId = :draftId")
    suspend fun deleteCandidatesForDraft(draftId: String)

    @Query("DELETE FROM candidates WHERE isDemo = 1")
    suspend fun clearDemoCandidates()

    // ---------- Tasks ----------
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    fun observeTasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun getTask(id: String): TaskEntity?

    @Query("SELECT * FROM tasks")
    suspend fun getAllTasks(): List<TaskEntity>

    @Upsert
    suspend fun upsertTask(task: TaskEntity)

    @Upsert
    suspend fun upsertTasks(tasks: List<TaskEntity>)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTask(id: String)

    @Query("DELETE FROM tasks WHERE isDemo = 1")
    suspend fun clearDemoTasks()

    // ---------- Follow-ups ----------
    @Query("SELECT * FROM follow_ups ORDER BY nextContactAt ASC, createdAt ASC")
    fun observeFollowUps(): Flow<List<FollowUpEntity>>

    @Query("SELECT * FROM follow_ups")
    suspend fun getAllFollowUps(): List<FollowUpEntity>

    @Query("SELECT * FROM follow_ups WHERE taskId = :taskId ORDER BY createdAt DESC")
    suspend fun getFollowUpsForTask(taskId: String): List<FollowUpEntity>

    @Query("SELECT * FROM follow_ups WHERE id = :id")
    suspend fun getFollowUp(id: String): FollowUpEntity?

    @Query("SELECT * FROM follow_ups WHERE active = 1 AND nextContactAt IS NOT NULL ORDER BY nextContactAt ASC")
    suspend fun getActiveFollowUps(): List<FollowUpEntity>

    @Upsert
    suspend fun upsertFollowUp(followUp: FollowUpEntity)

    @Upsert
    suspend fun upsertFollowUps(followUps: List<FollowUpEntity>)

    @Query("DELETE FROM follow_ups WHERE taskId = :taskId")
    suspend fun deleteFollowUpsForTask(taskId: String)

    @Query("DELETE FROM follow_ups WHERE isDemo = 1")
    suspend fun clearDemoFollowUps()

    // ---------- Schedule blocks ----------
    @Query("SELECT * FROM schedule_blocks ORDER BY start ASC")
    fun observeBlocks(): Flow<List<BlockEntity>>

    @Query("SELECT * FROM schedule_blocks WHERE date = :date ORDER BY start ASC")
    suspend fun getBlocksForDate(date: LocalDate): List<BlockEntity>

    @Query("SELECT * FROM schedule_blocks WHERE taskId = :taskId ORDER BY start ASC")
    suspend fun getBlocksForTask(taskId: String): List<BlockEntity>

    @Query("SELECT * FROM schedule_blocks WHERE id = :id")
    suspend fun getBlock(id: String): BlockEntity?

    @Query("SELECT * FROM schedule_blocks")
    suspend fun getAllBlocks(): List<BlockEntity>

    @Upsert
    suspend fun upsertBlock(block: BlockEntity)

    @Upsert
    suspend fun upsertBlocks(blocks: List<BlockEntity>)

    @Query("DELETE FROM schedule_blocks WHERE id = :id")
    suspend fun deleteBlock(id: String)

    @Query("DELETE FROM schedule_blocks WHERE taskId = :taskId")
    suspend fun deleteBlocksForTask(taskId: String)

    @Query("DELETE FROM schedule_blocks WHERE isDemo = 1")
    suspend fun clearDemoBlocks()

    // ---------- Adjustments ----------
    @Query("SELECT * FROM adjustments ORDER BY createdAt DESC")
    fun observeAdjustments(): Flow<List<AdjustmentEntity>>

    @Query("SELECT * FROM adjustments")
    suspend fun getAllAdjustments(): List<AdjustmentEntity>

    @Query("SELECT * FROM adjustments WHERE id = :id")
    suspend fun getAdjustment(id: String): AdjustmentEntity?

    @Query("SELECT * FROM adjustments WHERE operationId = :operationId")
    suspend fun getAdjustmentByOperation(operationId: String): AdjustmentEntity?

    @Query("SELECT * FROM adjustments WHERE taskId = :taskId ORDER BY createdAt DESC")
    suspend fun getAdjustmentsForTask(taskId: String): List<AdjustmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAdjustment(adjustment: AdjustmentEntity)

    @Query("UPDATE adjustments SET undone = :undone WHERE id = :id")
    suspend fun setAdjustmentUndone(id: String, undone: Boolean)

    @Query("DELETE FROM adjustments WHERE taskId = :taskId")
    suspend fun deleteAdjustmentsForTask(taskId: String)

    @Query("DELETE FROM adjustments WHERE isDemo = 1")
    suspend fun clearDemoAdjustments()

    // ---------- Events ----------
    @Query("SELECT * FROM task_events ORDER BY occurredAt DESC")
    fun observeEvents(): Flow<List<EventEntity>>

    @Query("SELECT * FROM task_events")
    suspend fun getAllEvents(): List<EventEntity>

    @Query("SELECT * FROM task_events WHERE taskId = :taskId ORDER BY occurredAt ASC")
    suspend fun getEventsForTask(taskId: String): List<EventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: EventEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvents(events: List<EventEntity>)

    @Query("DELETE FROM task_events WHERE taskId = :taskId")
    suspend fun deleteEventsForTask(taskId: String)

    @Query("DELETE FROM task_events WHERE isDemo = 1")
    suspend fun clearDemoEvents()

    // ---------- Reminders ----------
    @Query("SELECT * FROM reminders ORDER BY triggerAt ASC")
    fun observeReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun getReminder(id: String): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE taskId = :taskId ORDER BY triggerAt ASC")
    suspend fun getRemindersForTask(taskId: String): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE status IN ('PENDING_REGISTER', 'REGISTERED', 'PENDING_CANCEL') ORDER BY triggerAt ASC")
    suspend fun getLiveReminders(): List<ReminderEntity>

    @Query("SELECT * FROM reminders")
    suspend fun getAllReminders(): List<ReminderEntity>

    @Upsert
    suspend fun upsertReminder(reminder: ReminderEntity)

    @Upsert
    suspend fun upsertReminders(reminders: List<ReminderEntity>)

    @Query("UPDATE reminders SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateReminderStatus(id: String, status: ReminderStatus, updatedAt: LocalDateTime)

    @Query("DELETE FROM reminders WHERE taskId = :taskId")
    suspend fun deleteRemindersForTask(taskId: String)

    @Query("DELETE FROM reminders WHERE isDemo = 1")
    suspend fun clearDemoReminders()

    // ---------- Schedule metadata / optimistic version ----------
    @Query("SELECT * FROM schedule_meta WHERE id = 0")
    fun observeMeta(): Flow<ScheduleMetaEntity?>

    @Query("SELECT * FROM schedule_meta WHERE id = 0")
    suspend fun getMeta(): ScheduleMetaEntity?

    @Upsert
    suspend fun upsertMeta(meta: ScheduleMetaEntity)

    @Query("UPDATE schedule_meta SET version = :newVersion WHERE id = 0 AND version = :expectedVersion")
    suspend fun bumpVersion(expectedVersion: Int, newVersion: Int): Int
}
