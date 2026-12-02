package dev.squeeze.app

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.min

data class PdfJpegPage(
    val jpegBytes: ByteArray,
    val pixelWidth: Int,
    val pixelHeight: Int,
    val ocrWords: List<OcrWordBox> = emptyList(),
)

/**
 * Writes a compact PDF 1.4 document embedding JPEG payloads directly via /DCTDecode,
 * with optional invisible selectable OCR text layers (render mode 3 Tr) and diagonal watermarks.
 */
object PdfJpegWriter {
    fun write(pages: List<PdfJpegPage>, watermarkText: String = ""): ByteArray {
        require(pages.isNotEmpty()) { "At least one page is required" }

        val cleanWm = OcrProcessor.escapePdfLiteralString(watermarkText.trim())
        val hasOcr = pages.any { it.ocrWords.isNotEmpty() }
        val hasWatermark = cleanWm.isNotEmpty()
        val needsExtras = hasOcr || hasWatermark

        val out = ByteArrayOutputStream()
        fun writeAscii(text: String) {
            out.write(text.toByteArray(StandardCharsets.US_ASCII))
        }

        // PDF header + binary marker bytes
        writeAscii("%PDF-1.4\n")
        out.write(
            byteArrayOf(
                '%'.code.toByte(),
                0xE2.toByte(),
                0xE3.toByte(),
                0xCF.toByte(),
                0xD3.toByte(),
                '\n'.code.toByte(),
            ),
        )

        val fontObjId = 3
        val gsObjId = 4
        val pageStartObjId = if (needsExtras) 5 else 3
        val totalObjects = (pageStartObjId - 1) + pages.size * 3
        val offsets = LongArray(totalObjects + 1)

        fun beginObj(id: Int) {
            offsets[id] = out.size().toLong()
            writeAscii("$id 0 obj\n")
        }

        fun endObj() {
            writeAscii("\nendobj\n")
        }

        // 1: Catalog
        beginObj(1)
        writeAscii("<< /Type /Catalog /Pages 2 0 R >>")
        endObj()

        // 2: Pages
        val kids = (pages.indices).joinToString(" ") { "${pageStartObjId + it * 3} 0 R" }
        beginObj(2)
        writeAscii("<< /Type /Pages /Kids [ $kids ] /Count ${pages.size} >>")
        endObj()

        if (needsExtras) {
            // 3: Standard Type1 Helvetica font (zero embedded font overhead)
            beginObj(fontObjId)
            writeAscii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
            endObj()

            // 4: Semi-transparent graphic state for watermark overlay
            beginObj(gsObjId)
            writeAscii("<< /Type /ExtGState /ca 0.22 /CA 0.22 >>")
            endObj()
        }

        pages.forEachIndexed { index, page ->
            val pageId = pageStartObjId + index * 3
            val contentId = pageId + 1
            val imageId = pageId + 2

            val ptWidth: Double
            val ptHeight: Double
            if (page.pixelWidth >= page.pixelHeight) {
                ptWidth = 792.0
                ptHeight = 792.0 * (page.pixelHeight.toDouble() / page.pixelWidth.toDouble())
            } else {
                ptWidth = 595.0
                ptHeight = 595.0 * (page.pixelHeight.toDouble() / page.pixelWidth.toDouble())
            }
            val wStr = fmt(ptWidth)
            val hStr = fmt(ptHeight)

            beginObj(pageId)
            if (needsExtras) {
                writeAscii(
                    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $wStr $hStr] " +
                        "/Resources << /XObject << /Im0 $imageId 0 R >> " +
                        "/Font << /F1 $fontObjId 0 R >> " +
                        "/ExtGState << /GS1 $gsObjId 0 R >> >> " +
                        "/Contents $contentId 0 R >>",
                )
            } else {
                writeAscii(
                    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $wStr $hStr] " +
                        "/Resources << /XObject << /Im0 $imageId 0 R >> >> " +
                        "/Contents $contentId 0 R >>",
                )
            }
            endObj()

            val streamBuilder = StringBuilder(256 + page.ocrWords.size * 56)
            streamBuilder.append("q ").append(wStr).append(" 0 0 ").append(hStr).append(" 0 0 cm /Im0 Do Q")

            // Searchable invisible OCR layer positioned behind/over image using text render mode 3 Tr
            for (word in page.ocrWords) {
                val safeWord = OcrProcessor.escapePdfLiteralString(word.text)
                if (safeWord.isEmpty()) continue
                val x = word.leftNorm * ptWidth
                val boxW = ((word.rightNorm - word.leftNorm) * ptWidth).coerceAtLeast(4.0)
                val boxH = ((word.bottomNorm - word.topNorm) * ptHeight).coerceAtLeast(5.0)
                val fontSize = (boxH * 0.85).coerceIn(5.0, 72.0)
                val baselineY = (ptHeight - word.bottomNorm * ptHeight + boxH * 0.12).coerceIn(2.0, ptHeight - 2.0)
                val approxTextW = (safeWord.length.coerceAtLeast(1) * 0.52 * fontSize).coerceAtLeast(1.0)
                val tz = ((boxW / approxTextW) * 100.0).coerceIn(30.0, 260.0)
                streamBuilder.append("\nq BT 3 Tr /F1 ").append(fmt(fontSize))
                    .append(" Tf ").append(fmt(tz)).append(" Tz 1 0 0 1 ")
                    .append(fmt(x)).append(' ').append(fmt(baselineY))
                    .append(" Tm (").append(safeWord).append(") Tj ET Q")
            }

            if (hasWatermark) {
                val diag = hypot(ptWidth, ptHeight)
                val rawFontSize = (min(ptWidth, ptHeight) * 0.068).coerceIn(18.0, 48.0)
                val maxFitFont = (diag * 0.72) / (cleanWm.length.coerceAtLeast(1) * 0.52)
                val wmFontSize = min(rawFontSize, maxFitFont).coerceAtLeast(12.0)
                val wmWidth = cleanWm.length * 0.52 * wmFontSize
                val cos = 0.8192 // cos(35 deg)
                val sin = 0.5736 // sin(35 deg)
                val tx = ptWidth * 0.5 - (wmWidth * 0.5) * cos
                val ty = ptHeight * 0.5 - (wmWidth * 0.5) * sin
                streamBuilder.append("\nq /GS1 gs 0.25 0.25 0.25 rg BT /F1 ").append(fmt(wmFontSize))
                    .append(" Tf 0.8192 0.5736 -0.5736 0.8192 ")
                    .append(fmt(tx)).append(' ').append(fmt(ty))
                    .append(" Tm (").append(cleanWm).append(") Tj ET Q")
            }

            val streamBytes = streamBuilder.toString().toByteArray(StandardCharsets.US_ASCII)
            beginObj(contentId)
            writeAscii("<< /Length ${streamBytes.size} >>\nstream\n")
            out.write(streamBytes)
            writeAscii("\nendstream")
            endObj()

            beginObj(imageId)
            writeAscii(
                "<< /Type /XObject /Subtype /Image " +
                    "/Width ${page.pixelWidth} /Height ${page.pixelHeight} " +
                    "/ColorSpace /DeviceRGB /BitsPerComponent 8 " +
                    "/Filter /DCTDecode /Length ${page.jpegBytes.size} >>\nstream\n",
            )
            out.write(page.jpegBytes)
            writeAscii("\nendstream")
            endObj()
        }

        val xrefOffset = out.size().toLong()
        writeAscii("xref\n0 ${totalObjects + 1}\n")
        writeAscii("0000000000 65535 f \n")
        for (id in 1..totalObjects) {
            writeAscii(String.format(Locale.US, "%010d 00000 n \n", offsets[id]))
        }
        writeAscii("trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        return out.toByteArray()
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
}
