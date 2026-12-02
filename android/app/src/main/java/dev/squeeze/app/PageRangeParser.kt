package dev.squeeze.app

object PageRangeParser {
    /**
     * Parses 1-based page specifications like "1-3, 5" into 0-based indices.
     * Blank input selects all pages [0 until totalPages].
     */
    fun parse(spec: String, totalPages: Int): List<Int> {
        require(totalPages > 0) { "PDF has no pages" }
        val trimmed = spec.trim()
        if (trimmed.isEmpty()) return (0 until totalPages).toList()

        val indices = mutableListOf<Int>()
        for (rawPart in trimmed.split(',')) {
            val part = rawPart.trim()
            if (part.isEmpty()) continue
            if ('-' in part) {
                val pieces = part.split('-', limit = 2)
                val startStr = pieces[0].trim()
                val endStr = pieces[1].trim()
                val start = if (startStr.isEmpty()) 1 else startStr.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid page number in '$part'")
                val end = if (endStr.isEmpty()) totalPages else endStr.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid page number in '$part'")
                require(start in 1..totalPages && end in start..totalPages) {
                    "Page range '$part' out of bounds for $totalPages-page PDF"
                }
                for (p in start..end) {
                    indices.add(p - 1)
                }
            } else {
                val pageNum = part.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid page number '$part'")
                require(pageNum in 1..totalPages) {
                    "Page $pageNum out of bounds for $totalPages-page PDF"
                }
                indices.add(pageNum - 1)
            }
        }
        require(indices.isNotEmpty()) { "No pages selected in '$spec'" }
        return indices
    }

    /**
     * Formats 0-based page indices back into compact 1-based ranges (e.g. "1-3, 5").
     * Returns "" when all pages are selected in exact ascending order.
     */
    fun formatIndices(indices: List<Int>, totalPages: Int): String {
        if (indices.isEmpty()) return ""
        if (indices.size == totalPages && indices.indices.all { indices[it] == it }) {
            return ""
        }
        val parts = mutableListOf<String>()
        var runStart = indices[0] + 1
        var runEnd = runStart
        for (i in 1 until indices.size) {
            val cur = indices[i] + 1
            if (cur == runEnd + 1) {
                runEnd = cur
            } else {
                parts.add(if (runStart == runEnd) "$runStart" else "$runStart-$runEnd")
                runStart = cur
                runEnd = cur
            }
        }
        parts.add(if (runStart == runEnd) "$runStart" else "$runStart-$runEnd")
        return parts.joinToString(", ")
    }
}
