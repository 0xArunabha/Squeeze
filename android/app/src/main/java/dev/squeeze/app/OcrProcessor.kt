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
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    val failed: Boolean = false,
    val errorMessage: String? = null,
)

class OcrSession : AutoCloseable {
    @Volatile
    private var client: TextRecognizer? = null
    private var initError: Throwable? = null

    private fun getOrInitClient(): TextRecognizer? {
        if (initError != null) return null
        client?.let { return it }
        return synchronized(this) {
            client?.let { return it }
            try {
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { client = it }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Error) {
                throw err
            } catch (ex: Exception) {
                initError = ex
                null
            }
        }
    }

    fun recognizeBlocking(
        bitmap: Bitmap,
        isCancelled: () -> Boolean = { false },
    ): OcrPageResult {
        if (isCancelled()) throw CancellationException("Cancelled by user")
        val activeClient = getOrInitClient()
            ?: return OcrPageResult(
                fullText = "",
                words = emptyList(),
                failed = true,
                errorMessage = initError?.message ?: "OCR initialization failed",
            )
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val latch = CountDownLatch(1)
            var result: Text? = null
            var error: Throwable? = null
            activeClient.process(image)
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

            val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            while (true) {
                if (isCancelled()) throw CancellationException("Cancelled by user")
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
                if (remainingMs <= 0L) {
                    return OcrPageResult(
                        fullText = "",
                        words = emptyList(),
                        failed = true,
                        errorMessage = "OCR timed out",
                    )
                }
                if (latch.await(minOf(200L, remainingMs), TimeUnit.MILLISECONDS)) break
            }

            error?.let { err ->
                if (err is CancellationException) throw err
                if (err is Error) throw err
                return OcrPageResult(
                    fullText = "",
                    words = emptyList(),
                    failed = true,
                    errorMessage = err.message ?: err.javaClass.simpleName,
                )
            }
            val txt = result ?: return OcrPageResult(
                fullText = "",
                words = emptyList(),
                failed = true,
                errorMessage = "OCR cancelled or empty",
            )
            OcrProcessor.extractPageResult(txt, bitmap.width, bitmap.height)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Error) {
            throw err
        } catch (ex: Exception) {
            OcrPageResult(
                fullText = "",
                words = emptyList(),
                failed = true,
                errorMessage = ex.message ?: ex.javaClass.simpleName,
            )
        }
    }

    override fun close() {
        val active = client
        client = null
        if (active != null) {
            runCatching { active.close() }
        }
    }
}

object OcrProcessor {
    fun openSession(): OcrSession = OcrSession()

    suspend fun recognizeBitmap(bitmap: Bitmap): OcrPageResult {
        var recognizer: TextRecognizer? = null
        return try {
            val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer = client
            val image = InputImage.fromBitmap(bitmap, 0)
            val visionText = client.process(image).awaitResult()
            extractPageResult(visionText, bitmap.width, bitmap.height)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Error) {
            throw err
        } finally {
            runCatching { recognizer?.close() }
        }
    }

    fun recognizeBitmapBlocking(
        bitmap: Bitmap,
        session: OcrSession? = null,
        isCancelled: () -> Boolean = { false },
    ): OcrPageResult {
        if (session != null) {
            return session.recognizeBlocking(bitmap, isCancelled)
        }
        return openSession().use { temp ->
            temp.recognizeBlocking(bitmap, isCancelled)
        }
    }

    internal fun extractPageResult(visionText: Text, width: Int, height: Int): OcrPageResult {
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
