package dev.squeeze.app

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ZipExporter {
    fun bundleOutputs(items: List<SqueezeResultItem>, destZip: File): File {
        require(items.isNotEmpty()) { "No output files to zip" }
        destZip.parentFile?.mkdirs()

        val usedNames = HashSet<String>()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(destZip))).use { zos ->
            val buffer = ByteArray(16 * 1024)
            for (item in items) {
                if (!item.outputFile.exists()) continue
                val entryName = uniqueEntryName(item.displayName, usedNames)
                usedNames.add(entryName)
                zos.putNextEntry(ZipEntry(entryName))
                BufferedInputStream(FileInputStream(item.outputFile)).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        zos.write(buffer, 0, read)
                    }
                }
                zos.closeEntry()
            }
        }
        return destZip
    }

    private fun uniqueEntryName(rawName: String, used: Set<String>): String {
        if (rawName !in used) return rawName
        val stem = rawName.substringBeforeLast('.')
        val ext = rawName.substringAfterLast('.', "")
        var idx = 2
        while (true) {
            val candidate = if (ext.isEmpty()) "${stem}_$idx" else "${stem}_$idx.$ext"
            if (candidate !in used) return candidate
            idx++
        }
    }
}
