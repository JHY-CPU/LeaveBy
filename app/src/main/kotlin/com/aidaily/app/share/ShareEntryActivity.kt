package com.aidaily.app.share

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.aidaily.app.DailyApplication
import com.aidaily.app.reminder.NotificationHelper
import com.aidaily.app.ui.components.BackHeader
import com.aidaily.app.ui.components.BrandMark
import com.aidaily.core.model.DraftLine
import com.aidaily.core.model.ExtractionState
import com.aidaily.core.model.SourceKind
import com.aidaily.core.ui.components.DailyCard
import com.aidaily.core.ui.components.DailyTone
import com.aidaily.core.ui.components.IconBubble
import com.aidaily.core.ui.components.MutedText
import com.aidaily.core.ui.components.PrimaryAction
import com.aidaily.core.ui.components.QuietAction
import com.aidaily.core.ui.theme.DailyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/**
 * 系统分享入口：先把内容预览给用户，点「先收下」时才在来源 URI 仍可读时复制到应用私有目录。
 * 成功后回到原应用；内容在收件箱里可以继续核对。图片只在本机识字，不上传。
 */
class ShareEntryActivity : ComponentActivity() {
    private var sharedText: String? = null
    private var sharedImage: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action != Intent.ACTION_SEND) {
            finish()
            return
        }
        sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        sharedImage = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (sharedText.isNullOrBlank() && sharedImage == null) {
            Toast.makeText(this, "这次分享没有可收下的文字或图片。", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        setContent {
            DailyTheme {
                SharePreview(
                    text = sharedText,
                    image = sharedImage,
                    onCancel = { finish() },
                    onSave = { onSaveClicked() },
                )
            }
        }
    }

    private fun onSaveClicked() {
        val container = (application as DailyApplication).container
        val text = sharedText
        val image = sharedImage
        val onSaved = {
            Toast.makeText(this, "已收下到日常，稍后可以核对。", Toast.LENGTH_SHORT).show()
            finish()
        }
        lifecycleScope.launch {
            try {
                if (!text.isNullOrBlank()) {
                    withContext(Dispatchers.IO) {
                        container.repository.createDraftFromText(
                            rawText = text,
                            sourceLabel = "分享的文字",
                            sourceKind = SourceKind.SHARED_TEXT,
                            now = LocalDateTime.now(),
                        )
                    }
                } else if (image != null) {
                    val draftId = withContext(Dispatchers.IO) {
                        container.repository.importImageDraft(image, LocalDateTime.now(), sourceLabel = "分享的图片")
                    }
                    if (draftId != null) {
                        withContext(Dispatchers.IO) {
                            val draft = container.repository.readSnapshot().drafts.firstOrNull { it.id == draftId }
                            val path = draft?.attachmentPath
                            if (path != null) {
                                runCatching {
                                    val lines: List<DraftLine> = container.ocr.recognize(path)
                                    if (lines.isNotEmpty()) {
                                        container.repository.updateDraftLines(draftId, lines, LocalDateTime.now())
                                    } else {
                                        container.repository.updateDraftExtractionState(draftId, ExtractionState.NOT_REQUESTED, LocalDateTime.now())
                                    }
                                }
                            }
                        }
                    } else {
                        Toast.makeText(this@ShareEntryActivity, "图片没有读进来，可能来源已经失效。请重新分享，或到日常里从相册选图。", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                }
                onSaved()
            } catch (_: Exception) {
                Toast.makeText(this@ShareEntryActivity, "没有收进来，内容可能已经失效。请重新分享，或到日常里选图。", Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
private fun SharePreview(text: String?, image: Uri?, onCancel: () -> Unit, onSave: () -> Unit) {
    var saving by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding(),
    ) {
        BackHeader("收下到日常", onCancel, subtitle = "先收下，稍后核对")
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MutedText("只会保存到这台手机；点「先收下」后回到原来的应用，之后在收件箱里慢慢核对。")
            if (text != null) {
                DailyCard(contentPadding = PaddingValues(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBubble(Icons.Rounded.Inventory2, tone = DailyTone.Ochre, size = 36.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("分享的文字", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(text.take(1500), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (image != null) {
                AsyncImage(
                    model = image,
                    contentDescription = "分享的图片",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                MutedText("图片会复制到应用私有目录并在本机识字；不会自动上传。取件码等私密信息默认只留在本机。")
            }
            PrimaryAction(
                text = if (saving) "正在收下…" else "先收下",
                onClick = {
                    saving = true
                    onSave()
                },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.CheckCircle,
            )
            QuietAction("取消", onCancel, Modifier.fillMaxWidth())
        }
    }
}
