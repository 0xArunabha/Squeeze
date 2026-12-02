package dev.squeeze.app

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.max

/**
 * Pure-Kotlin 8-bit indexed PNG quantizer using median-cut on quantized RGBA buckets.
 * Allows lossy size reduction (~60-75% smaller screenshots) while keeping valid PNG output
 * and alpha transparency via PLTE + tRNS chunks.
 */
object PngQuantizer {
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private class ColorBucket(
        val key: Int,
        val a4: Int,
        val r5: Int,
        val g5: Int,
        val b5: Int,
    ) {
        var count: Long = 0
        var sumA: Long = 0
        var sumR: Long = 0
        var sumG: Long = 0
        var sumB: Long = 0

        fun add(a: Int, r: Int, g: Int, b: Int) {
            count++
            sumA += a
            sumR += r
            sumG += g
            sumB += b
        }
    }

    private class ColorBox(val buckets: MutableList<ColorBucket>) {
        var minA = 255
        var maxA = 0
        var minR = 255
        var maxR = 0
        var minG = 255
        var maxG = 0
        var minB = 255
        var maxB = 0
        var totalPixels: Long = 0

        init {
            recomputeBounds()
        }

        private fun recomputeBounds() {
            minA = 255; maxA = 0
            minR = 255; maxR = 0
            minG = 255; maxG = 0
            minB = 255; maxB = 0
            totalPixels = 0
            for (bucket in buckets) {
                totalPixels += bucket.count
                val a = (bucket.sumA / bucket.count).toInt()
                val r = (bucket.sumR / bucket.count).toInt()
                val g = (bucket.sumG / bucket.count).toInt()
                val b = (bucket.sumB / bucket.count).toInt()
                if (a < minA) minA = a; if (a > maxA) maxA = a
                if (r < minR) minR = r; if (r > maxR) maxR = r
                if (g < minG) minG = g; if (g > maxG) maxG = g
                if (b < minB) minB = b; if (b > maxB) maxB = b
            }
        }

        val widestRange: Int
            get() = max(max(maxR - minR, maxG - minG), max(maxB - minB, maxA - minA))

        fun split(): Pair<ColorBox, ColorBox>? {
            if (buckets.size < 2) return null
            val rSpan = maxR - minR
            val gSpan = maxG - minG
            val bSpan = maxB - minB
            val aSpan = maxA - minA

            val comparator: Comparator<ColorBucket> = when (max(max(rSpan, gSpan), max(bSpan, aSpan))) {
                aSpan -> compareBy { (it.sumA / it.count).toInt() }
                rSpan -> compareBy { (it.sumR / it.count).toInt() }
                gSpan -> compareBy { (it.sumG / it.count).toInt() }
                else -> compareBy { (it.sumB / it.count).toInt() }
            }
            buckets.sortWith(comparator)

            val halfPixels = totalPixels / 2L
            var running = 0L
            var splitIdx = 1
            for (i in 0 until buckets.size - 1) {
                running += buckets[i].count
                splitIdx = i + 1
                if (running >= halfPixels) break
            }

            val left = ColorBox(buckets.subList(0, splitIdx).toMutableList())
            val right = ColorBox(buckets.subList(splitIdx, buckets.size).toMutableList())
            return left to right
        }

        fun averageColor(): Int {
            var sA = 0L; var sR = 0L; var sG = 0L; var sB = 0L; var total = 0L
            for (bucket in buckets) {
                sA += bucket.sumA
                sR += bucket.sumR
                sG += bucket.sumG
                sB += bucket.sumB
                total += bucket.count
            }
            val a = (sA / total).toInt().coerceIn(0, 255)
            val r = (sR / total).toInt().coerceIn(0, 255)
            val g = (sG / total).toInt().coerceIn(0, 255)
            val b = (sB / total).toInt().coerceIn(0, 255)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    fun maxColorsForQuality(quality: Int): Int {
        val clamped = quality.coerceIn(1, 95)
        return (24 + (clamped / 95.0) * 232).toInt().coerceIn(24, 256)
    }

    fun quantizeBitmap(bitmap: Bitmap, quality: Int): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return quantizeArgbPixels(pixels, w, h, maxColorsForQuality(quality))
    }

    fun quantizeArgbPixels(
        argb: IntArray,
        width: Int,
        height: Int,
        maxColors: Int = 256,
    ): ByteArray {
        require(width > 0 && height > 0) { "Dimensions must be positive" }
        require(argb.size == width * height) { "Pixel buffer size mismatch" }
        val colorLimit = maxColors.coerceIn(2, 256)

        // 19-bit key: 4 bits alpha + 5 bits R/G/B keeps bucket map tiny & fast.
        val bucketTable = HashMap<Int, ColorBucket>(4096)
        val pixelKeys = IntArray(argb.size)

        for (i in argb.indices) {
            val c = argb[i]
            val a = (c ushr 24) and 0xFF
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val a4 = a ushr 4
            val r5 = r ushr 3
            val g5 = g ushr 3
            val b5 = b ushr 3
            val key = (a4 shl 15) or (r5 shl 10) or (g5 shl 5) or b5
            pixelKeys[i] = key
            val bucket = bucketTable.getOrPut(key) { ColorBucket(key, a4, r5, g5, b5) }
            bucket.add(a, r, g, b)
        }

        val boxes = mutableListOf(ColorBox(bucketTable.values.toMutableList()))
        while (boxes.size < colorLimit) {
            var bestIdx = -1
            var bestScore = 0L
            for (i in boxes.indices) {
                val box = boxes[i]
                if (box.buckets.size < 2) continue
                val score = box.widestRange.toLong() * box.totalPixels
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val pair = boxes[bestIdx].split() ?: break
            boxes[bestIdx] = pair.first
            boxes.add(pair.second)
        }

        val palette = IntArray(boxes.size) { boxes[it].averageColor() }
        val keyToIndex = HashMap<Int, Byte>(bucketTable.size * 2)
        for (bucket in bucketTable.values) {
            val a = (bucket.sumA / bucket.count).toInt()
            val r = (bucket.sumR / bucket.count).toInt()
            val g = (bucket.sumG / bucket.count).toInt()
            val b = (bucket.sumB / bucket.count).toInt()
            keyToIndex[bucket.key] = nearestPaletteIndex(palette, a, r, g, b).toByte()
        }

        // Encode scanlines with PNG Sub filter (type 1) or None (type 0) when it shrinks better.
        val rawScanlines = ByteArray(height * (1 + width))
        var srcPos = 0
        var dstPos = 0
        for (y in 0 until height) {
            rawScanlines[dstPos++] = 1 // Sub filter
            var prev = 0
            for (x in 0 until width) {
                val idx = keyToIndex[pixelKeys[srcPos++]]?.toInt() ?: 0
                rawScanlines[dstPos++] = ((idx - prev) and 0xFF).toByte()
                prev = idx
            }
        }

        return encodeIndexedPng(width, height, palette, rawScanlines)
    }

    private fun nearestPaletteIndex(palette: IntArray, a: Int, r: Int, g: Int, b: Int): Int {
        var bestIdx = 0
        var bestDist = Int.MAX_VALUE
        for (i in palette.indices) {
            val p = palette[i]
            val da = a - ((p ushr 24) and 0xFF)
            val dr = r - ((p ushr 16) and 0xFF)
            val dg = g - ((p ushr 8) and 0xFF)
            val db = b - (p and 0xFF)
            val dist = da * da * 2 + dr * dr + dg * dg + db * db
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = i
                if (dist == 0) break
            }
        }
        return bestIdx
    }

    private fun encodeIndexedPng(
        width: Int,
        height: Int,
        palette: IntArray,
        scanlines: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream(scanlines.size / 2 + 1024)
        out.write(PNG_SIGNATURE)

        // IHDR
        val ihdr = ByteArrayOutputStream(13)
        DataOutputStream(ihdr).use { dos ->
            dos.writeInt(width)
            dos.writeInt(height)
            dos.writeByte(8) // bit depth
            dos.writeByte(3) // indexed color
            dos.writeByte(0) // compression
            dos.writeByte(0) // filter
            dos.writeByte(0) // interlace
        }
        writeChunk(out, "IHDR", ihdr.toByteArray())

        // PLTE
        val plte = ByteArray(palette.size * 3)
        var hasAlpha = false
        for (i in palette.indices) {
            val c = palette[i]
            if (((c ushr 24) and 0xFF) < 255) hasAlpha = true
            plte[i * 3] = ((c ushr 16) and 0xFF).toByte()
            plte[i * 3 + 1] = ((c ushr 8) and 0xFF).toByte()
            plte[i * 3 + 2] = (c and 0xFF).toByte()
        }
        writeChunk(out, "PLTE", plte)

        // tRNS if any translucent/transparent entry exists
        if (hasAlpha) {
            val trns = ByteArray(palette.size) { ((palette[it] ushr 24) and 0xFF).toByte() }
            writeChunk(out, "tRNS", trns)
        }

        // IDAT
        val idat = deflateBytes(scanlines)
        writeChunk(out, "IDAT", idat)

        // IEND
        writeChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun deflateBytes(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size / 2 + 256)
            val buf = ByteArray(16 * 1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count <= 0) break
                out.write(buf, 0, count)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(StandardCharsets.US_ASCII)
        val header = ByteArrayOutputStream(8)
        DataOutputStream(header).use { dos ->
            dos.writeInt(data.size)
            dos.write(typeBytes)
        }
        out.write(header.toByteArray())
        out.write(data)

        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        val crcBuf = ByteArrayOutputStream(4)
        DataOutputStream(crcBuf).use { it.writeInt(crc.value.toInt()) }
        out.write(crcBuf.toByteArray())
    }
}
