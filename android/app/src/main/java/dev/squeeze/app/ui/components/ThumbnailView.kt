package dev.squeeze.app.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.squeeze.app.CropRect
import dev.squeeze.app.DocumentQuad
import dev.squeeze.app.InputKind
import dev.squeeze.app.ScanFilter
import dev.squeeze.app.SqueezeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

private object ThumbnailCache {
    private val cache = object : LruCache<String, Bitmap>(64) {}

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        if (cache.get(key) == null) {
            cache.put(key, bitmap)
        }
    }
}

@Composable
fun MediaThumbnail(
    file: File,
    isPdf: Boolean,
    isLocked: Boolean = false,
    rotationDegrees: Int = 0,
    cropQuad: DocumentQuad = DocumentQuad(),
    scanFilter: ScanFilter = ScanFilter.NONE,
    redactions: List<CropRect> = emptyList(),
    size: Dp = 52.dp,
    modifier: Modifier = Modifier,
) {
    val redactHash = remember(redactions) { redactions.hashCode() }
    val cacheKey = remember(file.absolutePath, file.lastModified(), isPdf, isLocked, rotationDegrees, cropQuad, scanFilter, redactHash) {
        "${file.absolutePath}@${file.lastModified()}#$isPdf#$isLocked#$rotationDegrees#${cropQuad.tl.x},${cropQuad.tl.y},${cropQuad.br.x},${cropQuad.br.y}#${scanFilter.name}#$redactHash"
    }
    var bitmap by remember(cacheKey) { mutableStateOf(ThumbnailCache.get(cacheKey)) }

    LaunchedEffect(cacheKey) {
        if (bitmap != null || isLocked) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            loadFilePreviewBitmap(
                file = file,
                isPdf = isPdf,
                maxDim = 180,
                rotationDegrees = rotationDegrees,
                cropQuad = cropQuad,
                scanFilter = scanFilter,
                redactions = redactions,
            )
        }
        if (loaded != null) {
            ThumbnailCache.put(cacheKey, loaded)
            bitmap = loaded
        }
    }

    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val current = bitmap
        val imgAlpha by animateFloatAsState(
            targetValue = if (current != null && !current.isRecycled) 1f else 0f,
            animationSpec = tween(durationMillis = 180),
            label = "thumbFade",
        )
        Icon(
            imageVector = when {
                isLocked -> Icons.Rounded.Lock
                isPdf -> Icons.Rounded.PictureAsPdf
                else -> Icons.Rounded.Image
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 1f - imgAlpha),
            modifier = Modifier.size(22.dp),
        )
        if (current != null && !current.isRecycled) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = imgAlpha },
            )
        }
    }
}

fun loadFilePreviewBitmap(
    file: File,
    isPdf: Boolean,
    maxDim: Int,
    rotationDegrees: Int = 0,
    cropQuad: DocumentQuad = DocumentQuad(),
    scanFilter: ScanFilter = ScanFilter.NONE,
    redactions: List<CropRect> = emptyList(),
): Bitmap? {
    if (!file.exists()) return null
    return runCatching {
        if (isPdf) {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val longest = max(page.width, page.height).coerceAtLeast(1)
                        val scale = maxDim.toFloat() / longest.toFloat()
                        val w = max(1, (page.width * scale).roundToInt())
                        val h = max(1, (page.height * scale).roundToInt())
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                            bmp.eraseColor(AndroidColor.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                }
            }
        } else {
            SqueezeEngine.decodeTransformedBitmap(
                file = file,
                maxDim = maxDim,
                userRotationDegrees = rotationDegrees,
                cropQuad = cropQuad,
                scanFilter = scanFilter,
                redactions = redactions,
            )
        }
    }.getOrNull()
}

fun InputKind.isPdf(): Boolean = this == InputKind.PDF
