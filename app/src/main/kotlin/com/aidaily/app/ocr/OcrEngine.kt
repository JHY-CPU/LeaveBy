package com.aidaily.app.ocr

import android.content.Context
import android.net.Uri
import com.aidaily.core.model.DraftLine
import com.aidaily.core.model.TextBox
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 端侧中文识字。比赛包内置模型，首次安装飞行模式下也能运行。 */
interface OcrEngine {
    suspend fun recognize(imagePath: String): List<DraftLine>
}

class MlKitOcrEngine(private val context: Context) : OcrEngine {
    override suspend fun recognize(imagePath: String): List<DraftLine> = suspendCancellableCoroutine { continuation ->
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        val image = try {
            InputImage.fromFilePath(context, Uri.fromFile(File(imagePath)))
        } catch (error: Exception) {
            recognizer.close()
            continuation.resumeWithException(error)
            return@suspendCancellableCoroutine
        }
        continuation.invokeOnCancellation { runCatching { recognizer.close() } }
        recognizer.process(image)
            .addOnSuccessListener { result ->
                val lines = result.textBlocks
                    .sortedWith(compareBy({ it.boundingBox?.top ?: Int.MAX_VALUE }, { it.boundingBox?.left ?: Int.MAX_VALUE }))
                    .flatMap { block ->
                        block.lines.sortedWith(compareBy({ it.boundingBox?.top ?: Int.MAX_VALUE }, { it.boundingBox?.left ?: Int.MAX_VALUE }))
                    }
                    .mapNotNull { line ->
                        val text = line.text.trim()
                        if (text.isBlank()) return@mapNotNull null
                        val box = line.boundingBox?.let { TextBox(it.left, it.top, it.right, it.bottom) }
                        text to box
                    }
                    .mapIndexed { index, (text, box) -> DraftLine(index = index, text = text, selected = true, box = box) }
                runCatching { recognizer.close() }
                if (continuation.isActive) continuation.resume(lines)
            }
            .addOnFailureListener { error ->
                runCatching { recognizer.close() }
                if (continuation.isActive) continuation.resumeWithException(error)
            }
    }
}
