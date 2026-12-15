package com.aidaily.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.aidaily.app.ui.dateOnlyIfMidnight
import com.aidaily.core.model.Candidate
import com.aidaily.core.model.EvidenceField
import com.aidaily.core.model.SourceDraft
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.StatusPill

@Composable
fun BackHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = MaterialTheme.colorScheme.onSurface)
        }
        Column(modifier = Modifier.weight(1f).padding(start = 2.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        actions()
    }
}

@Composable
fun BrandMark(modifier: Modifier = Modifier, size: Int = 30) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary)
            .width(size.dp)
            .height(size.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "日",
            color = MaterialTheme.colorScheme.onPrimary,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun LabelValue(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
    }
}

@Composable
fun SourceEvidenceDialog(
    draft: SourceDraft?,
    candidate: Candidate,
    highlightQuote: String? = null,
    onDismiss: () -> Unit,
) {
    val quotes = candidate.evidence
    val fullText = draft?.rawText?.takeIf { it.isNotBlank() }
    val sourceSentAt = draft?.sourceSentAt
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 22.dp),
        title = {
            Column {
                Text("原句与依据", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "这些是你在截图里核对过的原文；有矛盾时以原句和你确认的字段为准。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (highlightQuote != null) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(12.dp),
                    ) {
                        Text("“$highlightQuote”", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                if (quotes.isNotEmpty()) {
                    Text("逐字段依据", style = MaterialTheme.typography.titleSmall)
                    quotes.forEach { evidence ->
                        Column {
                            Text(fieldLabel(evidence.field), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("“${evidence.quote}”", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (fullText != null) {
                    Text("收下的原文", style = MaterialTheme.typography.titleSmall)
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(12.dp),
                    ) {
                        Text(fullText, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (sourceSentAt != null) {
                        Text(
                            "原消息日期：${sourceSentAt.dateOnlyIfMidnight()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (quotes.isEmpty() && fullText == null) {
                    Text("这篇原文已经按你的要求删除，只保留了确认过的字段。", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("知道了") }
        },
    )
}

private fun fieldLabel(field: EvidenceField): String = when (field) {
    EvidenceField.TITLE -> "做什么"
    EvidenceField.OWNER -> "谁来做"
    EvidenceField.DEADLINE -> "哪天到期"
    EvidenceField.WINDOW -> "办理窗口"
    EvidenceField.LOCATION -> "地点"
    EvidenceField.MATERIALS -> "要带什么"
    EvidenceField.OTHER -> "其他"
}
