package com.aidaily.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.aidaily.app.data.ManualTaskInput
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.ui.components.BackHeader
import com.aidaily.app.ui.components.showDatePicker
import com.aidaily.app.ui.components.showTimePicker
import com.aidaily.app.ui.dateHeading
import com.aidaily.app.ui.deadlineLabel
import com.aidaily.app.ui.hhmm
import com.aidaily.core.model.DeadlinePrecision
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailySectionHeader
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.SelectableChoice
import com.aidaily.core.model.Task
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@Composable
fun ManualTaskScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    prefill: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val prefillClean = prefill.trim()
    val prefillLines = prefillClean.lines().map { it.trim() }.filter { it.isNotBlank() }
    var title by rememberSaveable { mutableStateOf(prefillLines.firstOrNull()?.take(26).orEmpty()) }
    var detail by rememberSaveable { mutableStateOf(if (prefillLines.size > 1) prefillClean.take(800) else "") }
    var deadlineMode by rememberSaveable { mutableStateOf("NONE") }
    var date by remember { mutableStateOf(state.today) }
    var time by remember { mutableStateOf(LocalTime.of(15, 0)) }
    var location by rememberSaveable { mutableStateOf("") }
    var materials by rememberSaveable { mutableStateOf("") }
    var walkText by rememberSaveable { mutableStateOf("") }
    var queueText by rememberSaveable { mutableStateOf("0") }
    var handleText by rememberSaveable { mutableStateOf("15") }
    var remind by rememberSaveable { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    val deadline: LocalDateTime? = when (deadlineMode) {
        "NONE" -> null
        "DATE" -> date.atTime(23, 59)
        else -> date.atTime(time)
    }
    val precision = when (deadlineMode) {
        "NONE" -> DeadlinePrecision.NONE
        "DATE" -> DeadlinePrecision.DATE
        else -> DeadlinePrecision.DATE_TIME
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        BackHeader("记一件事", onBack, subtitle = "只需要标题；其他都可以以后补")
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
                .padding(horizontal = 20.dp).padding(bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            MutedText("想到什么先写下来。只填标题也能保存；想让它算出最晚出发，再补上日期、地点和用时。")
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(48); error = null },
                label = { Text("要做什么") },
                placeholder = { Text("例如：周五 15:00 交报销单") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                isError = error != null,
                supportingText = { if (error != null) Text(error!!) },
            )
            OutlinedTextField(
                value = detail,
                onValueChange = { detail = it.take(800) },
                label = { Text("补充说明（可选）") },
                placeholder = { Text("对方是谁、要带什么、在哪里办…") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 4,
            )

            DailySectionHeader(title = "什么时候到期", subtitle = "只有日期也可以；不会自动补成某个具体钟点。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectableChoice("不设截止", deadlineMode == "NONE", { deadlineMode = "NONE" }, Modifier.weight(1f))
                SelectableChoice("仅日期", deadlineMode == "DATE", { deadlineMode = "DATE" }, Modifier.weight(1f), DailyTone.Ochre)
                SelectableChoice("具体时间", deadlineMode == "TIME", { deadlineMode = "TIME" }, Modifier.weight(1f))
            }
            if (deadlineMode != "NONE") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietAction(
                        text = date.dateHeading(),
                        onClick = { showDatePicker(context, date) { date = it } },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Rounded.Event,
                    )
                    if (deadlineMode == "TIME") {
                        QuietAction(
                            text = time.hhmm(),
                            onClick = { showTimePicker(context, time) { time = it } },
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Schedule,
                        )
                    }
                }
                Text(
                    if (deadlineMode == "TIME") "截止：${date.monthValue}月${date.dayOfMonth}日 ${time.hhmm()}" else "截止：${date.monthValue}月${date.dayOfMonth}日（仅日期）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            DailySectionHeader(title = "补一点，就能算出最晚出发", subtitle = "都可以不填；用时由你确认，AI 不替你猜。")
            OutlinedTextField(value = location, onValueChange = { location = it.take(40) }, label = { Text("地点（可选）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = materials, onValueChange = { materials = it.take(120) }, label = { Text("要带的东西（可选，用逗号分开）") }, placeholder = { Text("例如：报销单，发票") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = walkText, onValueChange = { walkText = it.filter(Char::isDigit).take(3) }, label = { Text("步行分钟") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(value = queueText, onValueChange = { queueText = it.filter(Char::isDigit).take(3) }, label = { Text("排队分钟") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(value = handleText, onValueChange = { handleText = it.filter(Char::isDigit).take(3) }, label = { Text("办理分钟") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            }
            MutedText("不知道步行用时就留空，任务仍可保存为待办；要排进日程时系统会提示还缺哪一项。")
            if (deadlineMode == "TIME") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("到期时提醒我", style = MaterialTheme.typography.titleSmall)
                        Text("在 ${date.monthValue}月${date.dayOfMonth}日 ${time.hhmm()} 提醒；需要允许系统通知。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = remind, onCheckedChange = { remind = it })
                }
            }
            PrimaryAction(
                text = "记下来",
                onClick = {
                    val walk = walkText.toIntOrNull()
                    val handle = handleText.toIntOrNull()
                    when {
                        title.isBlank() -> error = "先写下要做什么。"
                        walkText.isNotBlank() && walk == null -> error = "步行分钟要填数字。"
                        handleText.isNotBlank() && handle == null -> error = "办理分钟要填数字。"
                        else -> {
                            error = null
                            viewModel.saveManualTask(
                                ManualTaskInput(
                                    title = title.trim(),
                                    detail = detail.trim(),
                                    deadline = deadline,
                                    deadlinePrecision = precision,
                                    location = location.trim().takeIf { it.isNotBlank() },
                                    materialsText = materials.trim(),
                                    walkMinutes = walk,
                                    queueMinutes = queueText.toIntOrNull() ?: 0,
                                    handlingMinutes = handle,
                                    reminderAtDeadline = remind && deadlineMode == "TIME",
                                ),
                            )
                        }
                    }
                },
                enabled = title.isNotBlank() && !state.busy,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.CheckCircle,
            )
            MutedText("保存后可以从今天页看到它；如果时间已经不允许，系统会直接说清楚差多少，而不是给一个会迟到的安排。")
        }
    }
}
