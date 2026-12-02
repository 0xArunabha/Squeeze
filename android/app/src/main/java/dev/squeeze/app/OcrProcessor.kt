package dev.squeeze.app

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OcrWordBox(
    val text: String,
    val leftNorm: Float,
    val topNorm: Float,
    val rightNorm: Float,
    val bottomNorm: Float,
)

data class OcrPageResult(
    val fullText: String,
    val words: List<OcrWordBox>,
)

object OcrProcessor {
    suspend fun recognizeBitmap(bitmap: Bitmap): OcrPageResult {
        var recognizer: TextRecognizer? = null
        return try {
            val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer = client
            val image = InputImage.fromBitmap(bitmap, 0)
            val visionText = client.process(image).awaitResult()
            extractPageResult(visionText, bitmap.width, bitmap.height)
        } finally {
            runCatching { recognizer?.close() }
        }
    }

    fun recognizeBitmapBlocking(bitmap: Bitmap): OcrPageResult {
        var recognizer: TextRecognizer? = null
        return try {
            val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer = client
            val image = InputImage.fromBitmap(bitmap, 0)
            val latch = java.util.concurrent.CountDownLatch(1)
            var result: Text? = null
            var error: Throwable? = null
            client.process(image)
                .addOnSuccessListener { txt ->
                    result = txt
                    latch.countDown()
                }
                .addOnFailureListener { err ->
                    error = err
                    latch.countDown()
                }
                .addOnCanceledListener {
                    latch.countDown()
                }
            latch.await(15, java.util.concurrent.TimeUnit.SECONDS)
            if (error != null) throw error!!
            val txt = result ?: return OcrPageResult("", emptyList())
            extractPageResult(txt, bitmap.width, bitmap.height)
        } catch (_: Throwable) {
            OcrPageResult("", emptyList())
        } finally {
            runCatching { recognizer?.close() }
        }
    }

    private fun extractPageResult(visionText: Text, width: Int, height: Int): OcrPageResult {
        val safeW = width.coerceAtLeast(1).toFloat()
        val safeH = height.coerceAtLeast(1).toFloat()
        val words = mutableListOf<OcrWordBox>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                for (element in line.elements) {
                    val clean = sanitizePdfLatinText(element.text)
                    val box = element.boundingBox
                    if (clean.isNotEmpty() && box != null && box.width() > 0 && box.height() > 0) {
                        words.add(
                            OcrWordBox(
                                text = clean,
                                leftNorm = (box.left / safeW).coerceIn(0f, 1f),
                                topNorm = (box.top / safeH).coerceIn(0f, 1f),
                                rightNorm = (box.right / safeW).coerceIn(0f, 1f),
                                bottomNorm = (box.bottom / safeH).coerceIn(0f, 1f),
                            ),
                        )
                    }
                }
            }
        }
        return OcrPageResult(
            fullText = visionText.text.trim(),
            words = words,
        )
    }

    fun sanitizePdfLatinText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '\u2018', '\u2019', '\u2032' -> sb.append('\'')
                '\u201C', '\u201D', '\u2033' -> sb.append('"')
                '\u2013', '\u2014', '\u2212' -> sb.append('-')
                '\u00A0' -> sb.append(' ')
                in '\u0020'..'\u007E' -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    fun escapePdfLiteralString(raw: String): String {
        val clean = sanitizePdfLatinText(raw)
        val sb = StringBuilder(clean.length + 8)
        for (ch in clean) {
            when (ch) {
                '\\', '(', ')' -> {
                    sb.append('\\')
                    sb.append(ch)
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Builds a clean filename slug from recognized document text (e.g. first heading/invoice line).
     */
    fun suggestDocumentTitle(rawText: String, fallbackPrefix: String = "scan"): String {
        val lines = rawText.lineSequence()
            .map { it.trim() }
            .filter { line ->
                val alnum = line.count { it.isLetterOrDigit() }
                alnum >= 4
            }
            .toList()

        if (lines.isEmpty()) return ""

        val preferred = lines.firstOrNull { line ->
            val lower = line.lowercase(Locale.US)
            "invoice" in lower || "receipt" in lower || "tax" in lower ||
                "statement" in lower || "bill" in lower || "report" in lower ||
                "certificate" in lower || "contract" in lower || "agreement" in lower ||
                "passport" in lower || "resume" in lower || "ticket" in lower
        } ?: lines.first()

        val slug = preferred
            .replace(Regex("[^A-Za-z0-9]+"), "_")
            .trim('_')
            .take(40)
            .trim('_')

        return if (slug.length >= 3) {
            slug
        } else {
            fallbackPrefix
        }
    }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }.addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }.addOnCanceledListener {
        cont.cancel()
    }
}
