package dev.squeeze.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class TransformAndZipTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun cropRectNormalizesAndConvertsToPixelBounds() {
        assertTrue(CropRect().isFullFrame())
        val custom = CropRect(left = 0.25f, top = 0.1f, right = 0.75f, bottom = 0.6f)
        assertFalse(custom.isFullFrame())

        val bounds = custom.toPixelBounds(imgWidth = 1000, imgHeight = 800)
        assertEquals(250, bounds.x)
        assertEquals(80, bounds.y)
        assertEquals(500, bounds.width)
        assertEquals(400, bounds.height)
    }

    @Test
    fun zipExporterBundlesOutputsAndDeduplicatesNames() {
        val f1 = tmp.newFile("a.jpg").apply { writeText("first") }
        val f2 = tmp.newFile("b.jpg").apply { writeText("second") }
        val zipOut = File(tmp.root, "bundle.zip")

        ZipExporter.bundleOutputs(
            items = listOf(
                SqueezeResultItem(f1, displayName = "photo.jpg", mimeType = "image/jpeg", inputBytes = 10, outputBytes = 5),
                SqueezeResultItem(f2, displayName = "photo.jpg", mimeType = "image/jpeg", inputBytes = 10, outputBytes = 6),
            ),
            destZip = zipOut,
        )

        assertTrue(zipOut.exists())
        ZipFile(zipOut).use { zip ->
            val names = zip.entries().toList().map { it.name }.sorted()
            assertEquals(listOf("photo.jpg", "photo_2.jpg"), names)
            assertEquals("first", zip.getInputStream(zip.getEntry("photo.jpg")).bufferedReader().readText())
            assertEquals("second", zip.getInputStream(zip.getEntry("photo_2.jpg")).bufferedReader().readText())
        }
    }
}
