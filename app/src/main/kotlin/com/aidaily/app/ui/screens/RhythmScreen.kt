package com.aidaily.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aidaily.app.domain.isOptionalByRhythm
import com.aidaily.app.ui.AppUiState
import com.aidaily.app.ui.AppViewModel
import com.aidaily.app.ui.hhmm
import com.aidaily.core.model.BlockKind
import com.aidaily.core.model.RhythmMode
import com.aidaily.core.model.TaskStatus
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailySectionHeader
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.Hairline
import com.aidaily.core.ui.components.IconBubble
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.components.SmallIconButton
import com.aidaily.core.ui.components.StatusPill
import com.aidaily.core.ui.theme.DailyPalette

@Composable
fun RhythmScreen(
    state: AppUiState,
    viewModel: AppViewModel,
    onOpenSettings: () -> Unit,
) {
    val currentMode = state.rhythm.modeFor(state.today)
    var selectedMode by rememberSaveable(state.today, currentMode) { mutableStateOf(currentMode) }
    val currentCap = state.rhythm.optionalCapFor(currentMode)
    val selectedCap = state.rhythm.optionalCapFor(selectedMode)
    val today = state.today
    val fixedBlocksCount = state.blocks.count { it.date == today && it.kind != BlockKind.TASK }
    val lockedRestCount = state.blocks.count { it.date == today && it.kind == BlockKind.REST && it.locked }
    val optionalScheduled = state.tasks.count { task ->
        task.isActive && task.isOptionalByRhythm() &&
            state.blocks.any { it.taskId == task.id && it.kind == BlockKind.TASK && it.date == today }
    }
    val hardScheduled = state.tasks.count { task ->
        task.isActive && !task.isOptionalByRhythm() &&
            state.blocks.any { it.taskId == task.id && it.kind == BlockKind.TASK && it.date == today }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, bottom = 120.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("节奏", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(5.dp))
                Text("今天，用多少力气生活", style = MaterialTheme.typography.headlineLarge)
            }
            SmallIconButton(Icons.Rounded.Settings, "设置", onOpenSettings)
        }
        Spacer(Modifier.height(7.dp))
        MutedText("安排不是越满越好。先选今天的节奏，看清它会影响什么，再决定。选的是上限与留白，不是降低重要事情的标准。")
        Spacer(Modifier.height(18.dp))

        state.rhythm.todayMode?.let { todayOverride ->
            DailyCard(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                borderColor = Color.Transparent,
                contentPadding = PaddingValues(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("今天正在用「${AppViewModel.modeLabel(todayOverride)}」", style = MaterialTheme.typography.titleSmall)
                        Text("明天会自动恢复默认「${AppViewModel.modeLabel(state.rhythm.defaultMode)}」。", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { viewModel.clearTodayRhythm() }) { Text("恢复默认") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        DailySectionHeader(title = "先选今天的节奏", subtitle = "默认「${AppViewModel.modeLabel(state.rhythm.defaultMode)}」；改动只影响你的可选事项与留白。")
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RhythmMode.entries.forEach { mode ->
                ModeOptionCard(
                    mode = mode,
                    selected = selectedMode == mode,
                    isCurrent = currentMode == mode,
                    onSelect = { selectedMode = mode },
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        DailySectionHeader(title = "如果选「${AppViewModel.modeLabel(selectedMode)}」", subtitle = "先看影响，再点采用。现在已确认的安排不会被自动撤回。")
        Spacer(Modifier.height(10.dp))
        DailyCard(contentPadding = PaddingValues(18.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                ImpactLine(
                    icon = Icons.Rounded.Spa,
                    title = "可选事项上限",
                    value = if (currentCap == selectedCap) "$selectedCap 件" else "$currentCap → $selectedCap 件",
                    emphasized = currentCap != selectedCap,
                )
                ImpactLine(
                    icon = Icons.Rounded.Lock,
                    title = "硬约束与锁定安排",
                    value = "$fixedBlocksCount 段固定安排、$hardScheduled 件硬截止已安排，全部保留",
                )
                ImpactLine(
                    icon = Icons.Rounded.WbSunny,
                    title = "今天已占用的可选事项",
                    value = "$optionalScheduled / $selectedCap 件",
                    emphasized = selectedCap in 1..optionalScheduled,
                )
                Hairline()
                when (selectedMode) {
                    RhythmMode.NORMAL -> Text(
                        "按现在的节奏安排，不额外减少可选事项。达到上限后，再新增可选事项时，会提示你先完成一件或换节奏。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    RhythmMode.EASY -> Text(
                        "把可选事项上限收紧到 $selectedCap 件，给今天留出更多余量。$lockedRestCount 段受保护的休息和所有硬截止照常保留；已采用的安排不会自动撤销，超出上限时由你决定是否放回一件。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    RhythmMode.FOCUS -> Text(
                        "可选事项上限放宽到 $selectedCap 件，较长的连续空档优先留给一件重要的事；不会把碎片空档硬拼成一项任务。已锁定的课程、会议与休息仍在原位。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (optionalScheduled > selectedCap) {
                    Text(
                        "注意：今天已占用的可选事项超过新上限 $optionalScheduled 件。系统不会替你撤下；你可以到计划里决定保留哪几件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (selectedMode == RhythmMode.EASY) {
                    Text(
                        "“轻松”不是少做重要的事。有明确截止、锁定安排和已经约好的承诺，仍然按规则保留。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        DailySectionHeader(title = "把上限改成你习惯的数", subtitle = "这只是示例初值，随时可改；不是替你决定今天该做多少。")
        Spacer(Modifier.height(10.dp))
        DailyCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            Column {
                CapStepperRow("照常", state.rhythm.normalOptionalCap, onChange = { viewModel.updateOptionalCap(RhythmMode.NORMAL, it) })
                Hairline()
                CapStepperRow("轻松", state.rhythm.easyOptionalCap, onChange = { viewModel.updateOptionalCap(RhythmMode.EASY, it) })
                Hairline()
                CapStepperRow("集中", state.rhythm.focusOptionalCap, onChange = { viewModel.updateOptionalCap(RhythmMode.FOCUS, it) })
            }
        }

        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryAction(
                text = "仅今天用「${AppViewModel.modeLabel(selectedMode)}」",
                onClick = { viewModel.applyRhythm(selectedMode, onlyToday = true) },
                modifier = Modifier.weight(1f),
            )
            QuietAction(
                text = "设为默认",
                onClick = { viewModel.applyRhythm(selectedMode, onlyToday = false) },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "“仅今天”到次日自动恢复默认；若你在收件箱里补记了别人的承诺，它们不会被这条偏好改写成你的任务。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeOptionCard(
    mode: RhythmMode,
    selected: Boolean,
    isCurrent: Boolean,
    onSelect: () -> Unit,
) {
    val icon: ImageVector = when (mode) {
        RhythmMode.NORMAL -> Icons.Rounded.WbSunny
        RhythmMode.EASY -> Icons.Rounded.Spa
        RhythmMode.FOCUS -> Icons.Rounded.Bolt
    }
    val title = when (mode) {
        RhythmMode.NORMAL -> "照常"
        RhythmMode.EASY -> "轻松"
        RhythmMode.FOCUS -> "集中"
    }
    val description = when (mode) {
        RhythmMode.NORMAL -> "按平时的节奏，能做的事和空隙都留着。"
        RhythmMode.EASY -> "少排一点可选事项，给今天留缓冲和余地。"
        RhythmMode.FOCUS -> "把较长的一整段留给重要的事，减少切换。"
    }
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    val content = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val border = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
    DailyCard(
        onClick = onSelect,
        containerColor = container,
        contentColor = content,
        borderColor = border,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBubble(icon, tone = if (selected) DailyTone.Pine else DailyTone.Neutral, size = 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    if (isCurrent) {
                        Spacer(Modifier.width(8.dp))
                        StatusPill("当前", tone = DailyTone.Pine)
                    }
                }
                Text(description, style = MaterialTheme.typography.bodySmall, color = content.copy(alpha = 0.76f))
            }
            RadioButton(selected = selected, onClick = onSelect)
        }
    }
}

@Composable
private fun ImpactLine(icon: ImageVector, title: String, value: String, emphasized: Boolean = false) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp).size(20.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                color = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (emphasized) FontWeight.Bold else FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CapStepperRow(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = { onChange(value - 1) }, enabled = value > 0, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.Remove, contentDescription = "减少${label}上限")
        }
        Text("$value 件", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 4.dp))
        IconButton(onClick = { onChange(value + 1) }, enabled = value < 8, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.Add, contentDescription = "增加${label}上限")
        }
    }
}
