package com.aidaily.core.database

import androidx.room.TypeConverter
import com.aidaily.core.model.AdjustmentKind
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.BlockOrigin
import com.aidaily.core.model.CandidateAction
import com.aidaily.core.model.CandidateSelection
import com.aidaily.core.model.ConfirmationField
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.model.DraftLine
import com.aidaily.core.model.DraftStatus
import com.aidaily.core.model.Evidence
import com.aidaily.core.model.EvidenceField
import com.aidaily.core.model.ExtractionState
import com.aidaily.core.model.FollowUpResult
import com.aidaily.core.model.Material
import com.aidaily.core.model.ReminderStatus
import com.aidaily.core.model.ReminderType
import com.aidaily.core.model.ScheduleChange
import com.aidaily.core.model.SourceKind
import com.aidaily.core.model.TaskEventKind
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.model.TextBox
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Room 只保存可数的字段和受控 JSON；不存整个 UI 状态。
 * 未知/损坏的 JSON 会退化为空列表，避免一条坏记录让整个首页无法打开。
 */
class Converters {
    @TypeConverter
    fun localDateTimeToString(value: LocalDateTime?): String? = value?.toString()

    @TypeConverter
    fun stringToLocalDateTime(value: String?): LocalDateTime? =
        value?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

    @TypeConverter
    fun localDateToString(value: LocalDate?): String? = value?.toString()

    @TypeConverter
    fun stringToLocalDate(value: String?): LocalDate? =
        value?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    @TypeConverter fun taskStatusToDb(v: TaskStatus?): String? = v?.name
    @TypeConverter fun dbToTaskStatus(v: String?): TaskStatus? = v?.let { runCatching { TaskStatus.valueOf(it) }.getOrNull() }
    @TypeConverter fun sourceKindToDb(v: SourceKind?): String? = v?.name
    @TypeConverter fun dbToSourceKind(v: String?): SourceKind? = v?.let { runCatching { SourceKind.valueOf(it) }.getOrNull() }
    @TypeConverter fun deadlinePrecisionToDb(v: DeadlinePrecision?): String? = v?.name
    @TypeConverter fun dbToDeadlinePrecision(v: String?): DeadlinePrecision? = v?.let { runCatching { DeadlinePrecision.valueOf(it) }.getOrNull() }
    @TypeConverter fun draftStatusToDb(v: DraftStatus?): String? = v?.name
    @TypeConverter fun dbToDraftStatus(v: String?): DraftStatus? = v?.let { runCatching { DraftStatus.valueOf(it) }.getOrNull() }
    @TypeConverter fun extractionStateToDb(v: ExtractionState?): String? = v?.name
    @TypeConverter fun dbToExtractionState(v: String?): ExtractionState? = v?.let { runCatching { ExtractionState.valueOf(it) }.getOrNull() }
    @TypeConverter fun candidateSelectionToDb(v: CandidateSelection?): String? = v?.name
    @TypeConverter fun dbToCandidateSelection(v: String?): CandidateSelection? = v?.let { runCatching { CandidateSelection.valueOf(it) }.getOrNull() }
    @TypeConverter fun candidateActionToDb(v: CandidateAction?): String? = v?.name
    @TypeConverter fun dbToCandidateAction(v: String?): CandidateAction? = v?.let { runCatching { CandidateAction.valueOf(it) }.getOrNull() }
    @TypeConverter fun followUpResultToDb(v: FollowUpResult?): String? = v?.name
    @TypeConverter fun dbToFollowUpResult(v: String?): FollowUpResult? = v?.let { runCatching { FollowUpResult.valueOf(it) }.getOrNull() }
    @TypeConverter fun blockKindToDb(v: BlockKind?): String? = v?.name
    @TypeConverter fun dbToBlockKind(v: String?): BlockKind? = v?.let { runCatching { BlockKind.valueOf(it) }.getOrNull() }
    @TypeConverter fun blockOriginToDb(v: BlockOrigin?): String? = v?.name
    @TypeConverter fun dbToBlockOrigin(v: String?): BlockOrigin? = v?.let { runCatching { BlockOrigin.valueOf(it) }.getOrNull() }
    @TypeConverter fun adjustmentKindToDb(v: AdjustmentKind?): String? = v?.name
    @TypeConverter fun dbToAdjustmentKind(v: String?): AdjustmentKind? = v?.let { runCatching { AdjustmentKind.valueOf(it) }.getOrNull() }
    @TypeConverter fun eventKindToDb(v: TaskEventKind?): String? = v?.name
    @TypeConverter fun dbToEventKind(v: String?): TaskEventKind? = v?.let { runCatching { TaskEventKind.valueOf(it) }.getOrNull() }
    @TypeConverter fun reminderTypeToDb(v: ReminderType?): String? = v?.name
    @TypeConverter fun dbToReminderType(v: String?): ReminderType? = v?.let { runCatching { ReminderType.valueOf(it) }.getOrNull() }
    @TypeConverter fun reminderStatusToDb(v: ReminderStatus?): String? = v?.name
    @TypeConverter fun dbToReminderStatus(v: String?): ReminderStatus? = v?.let { runCatching { ReminderStatus.valueOf(it) }.getOrNull() }

    @TypeConverter
    fun draftLinesToJson(value: List<DraftLine>): String {
        val array = JSONArray()
        value.forEach { line ->
            val obj = JSONObject()
                .put("index", line.index)
                .put("text", line.text)
                .put("selected", line.selected)
            line.box?.let { box ->
                obj.put("box", JSONObject().put("left", box.left).put("top", box.top).put("right", box.right).put("bottom", box.bottom))
            }
            array.put(obj)
        }
        return array.toString()
    }

    @TypeConverter
    fun jsonToDraftLines(value: String): List<DraftLine> = runCatching {
        val array = JSONArray(value)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val boxObj = obj.optJSONObject("box")
                add(
                    DraftLine(
                        index = obj.optInt("index", i),
                        text = obj.optString("text"),
                        selected = obj.optBoolean("selected", true),
                        box = boxObj?.let {
                            TextBox(it.optInt("left"), it.optInt("top"), it.optInt("right"), it.optInt("bottom"))
                        },
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    @TypeConverter
    fun evidenceToJson(value: List<Evidence>): String {
        val array = JSONArray()
        value.forEach { ev ->
            val obj = JSONObject().put("field", ev.field.name).put("quote", ev.quote)
            ev.lineIndex?.let { obj.put("lineIndex", it) }
            array.put(obj)
        }
        return array.toString()
    }

    @TypeConverter
    fun jsonToEvidence(value: String): List<Evidence> = runCatching {
        val array = JSONArray(value)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val field = runCatching { EvidenceField.valueOf(obj.optString("field")) }.getOrNull() ?: continue
                add(
                    Evidence(
                        field = field,
                        quote = obj.optString("quote"),
                        lineIndex = if (obj.has("lineIndex") && !obj.isNull("lineIndex")) obj.optInt("lineIndex") else null,
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    @TypeConverter
    fun materialsToJson(value: List<Material>): String {
        val array = JSONArray()
        value.forEach { material ->
            val obj = JSONObject().put("name", material.name).put("ready", material.ready).put("fromSource", material.fromSource)
            material.privateNote?.let { obj.put("privateNote", it) }
            array.put(obj)
        }
        return array.toString()
    }

    @TypeConverter
    fun jsonToMaterials(value: String): List<Material> = runCatching {
        val array = JSONArray(value)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                add(
                    Material(
                        name = obj.optString("name"),
                        ready = obj.optBoolean("ready", false),
                        privateNote = if (obj.has("privateNote") && !obj.isNull("privateNote")) obj.optString("privateNote") else null,
                        fromSource = obj.optBoolean("fromSource", false),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    @TypeConverter
    fun stringListToJson(value: List<String>): String = JSONArray(value).toString()

    @TypeConverter
    fun jsonToStringList(value: String): List<String> = runCatching {
        val array = JSONArray(value)
        buildList { for (i in 0 until array.length()) add(array.optString(i)) }
    }.getOrDefault(emptyList())

    @TypeConverter
    fun confirmationFieldsToJson(value: List<ConfirmationField>): String =
        JSONArray(value.map { it.name }).toString()

    @TypeConverter
    fun jsonToConfirmationFields(value: String): List<ConfirmationField> = runCatching {
        val array = JSONArray(value)
        buildList {
            for (i in 0 until array.length()) {
                runCatching { ConfirmationField.valueOf(array.optString(i)) }.getOrNull()?.let(::add)
            }
        }
    }.getOrDefault(emptyList())

    @TypeConverter
    fun scheduleChangesToJson(value: List<ScheduleChange>): String {
        val array = JSONArray()
        value.forEach { change ->
            val obj = JSONObject()
                .put("id", change.id)
                .put("taskId", change.taskId)
                .put("taskTitle", change.taskTitle)
                .put("reason", change.reason)
                .put("isBroaderScope", change.isBroaderScope)
            change.oldBlockId?.let { obj.put("oldBlockId", it) }
            change.oldStart?.let { obj.put("oldStart", it.toString()) }
            change.oldEnd?.let { obj.put("oldEnd", it.toString()) }
            change.newStart?.let { obj.put("newStart", it.toString()) }
            change.newEnd?.let { obj.put("newEnd", it.toString()) }
            change.remainingMarginMinutes?.let { obj.put("remainingMarginMinutes", it) }
            array.put(obj)
        }
        return array.toString()
    }

    @TypeConverter
    fun jsonToScheduleChanges(value: String): List<ScheduleChange> = runCatching {
        val array = JSONArray(value)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                add(
                    ScheduleChange(
                        id = obj.optString("id", "change-$i"),
                        taskId = obj.optString("taskId"),
                        taskTitle = obj.optString("taskTitle"),
                        oldBlockId = obj.optString("oldBlockId").takeIf { it.isNotBlank() && it != "null" },
                        oldStart = obj.optString("oldStart").takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() },
                        oldEnd = obj.optString("oldEnd").takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() },
                        newStart = obj.optString("newStart").takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() },
                        newEnd = obj.optString("newEnd").takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() },
                        reason = obj.optString("reason"),
                        remainingMarginMinutes = if (obj.has("remainingMarginMinutes") && !obj.isNull("remainingMarginMinutes")) obj.optInt("remainingMarginMinutes") else null,
                        isBroaderScope = obj.optBoolean("isBroaderScope", false),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())
}
