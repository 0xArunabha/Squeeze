package dev.squeeze.app

import java.util.Locale

/**
 * Groups ordered PDF pages into chunks that stay within a target byte ceiling.
 */
object PdfChunkPlanner {
    fun planChunks(
        pageByteEstimates: List<Long>,
        maxBytes: Long,
        containerOverheadBytes: Long = 12_000L,
    ): List<List<Int>> {
        if (pageByteEstimates.isEmpty()) return emptyList()
        if (maxBytes <= 0L) return listOf(pageByteEstimates.indices.toList())

        val overhead = containerOverheadBytes.coerceAtMost(maxBytes / 4L)
        val chunks = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var currentSum = overhead

        pageByteEstimates.forEachIndexed { idx, rawSize ->
            val est = rawSize.coerceAtLeast(1L)
            if (current.isNotEmpty() && currentSum + est > maxBytes) {
                chunks.add(current)
                current = mutableListOf(idx)
                currentSum = overhead + est
            } else {
                current.add(idx)
                currentSum += est
            }
        }
        if (current.isNotEmpty()) {
            chunks.add(current)
        }
        return chunks
    }

    fun formatPartFileName(stem: String, partNumber: Int, totalParts: Int): String =
        if (totalParts <= 1) {
            "$stem.pdf"
        } else {
            "${stem}_part${String.format(Locale.US, "%02d", partNumber)}.pdf"
        }
}
