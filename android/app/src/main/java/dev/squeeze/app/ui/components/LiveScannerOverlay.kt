package dev.squeeze.app.ui.components

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.squeeze.app.DocumentQuad
import dev.squeeze.app.DocumentScanner
import dev.squeeze.app.InputStaging
import dev.squeeze.app.QuadPoint
import dev.squeeze.app.ScanFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class ScannedPageDraft(
    val file: File,
    val detectedQuad: DocumentQuad,
    val scanFilter: ScanFilter,
    val thumb: Bitmap?,
)

@Composable
fun LiveScannerOverlay(
    initialFilter: ScanFilter,
    onFallbackSystemCamera: () -> Unit,
    onFinishPages: (List<ScannedPageDraft>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var backSwipeProgress by remember { mutableFloatStateOf(0f) }
    val drafts = remember { mutableStateListOf<ScannedPageDraft>() }
    var activeFilter by remember { mutableStateOf(initialFilter) }
    var autoSnapEnabled by remember { mutableStateOf(true) }
    var showGrid by remember { mutableStateOf(true) }
    var torchEnabled by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    var liveQuad by remember { mutableStateOf(DocumentQuad()) }
    var frameAspect by remember { mutableFloatStateOf(3f / 4f) }
    var hasSteadyPage by remember { mutableStateOf(false) }
    var steadyProgress by remember { mutableFloatStateOf(0f) }
    var lastSnapTimeMs by remember { mutableLongStateOf(0L) }

    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var inspectingIndex by remember { mutableStateOf<Int?>(null) }
    var stableHitsState by remember { mutableIntStateOf(0) }
    var prevCandidateMain by remember { mutableStateOf(DocumentQuad()) }
    val latestAutoSnap by rememberUpdatedState(autoSnapEnabled)
    val latestInspecting by rememberUpdatedState(inspectingIndex != null)
    val shutterFlash = remember { Animatable(0f) }

    val smoothTlX by animateFloatAsState(liveQuad.tl.x, spring(stiffness = Spring.StiffnessLow), label = "tlx")
    val smoothTlY by animateFloatAsState(liveQuad.tl.y, spring(stiffness = Spring.StiffnessLow), label = "tly")
    val smoothTrX by animateFloatAsState(liveQuad.tr.x, spring(stiffness = Spring.StiffnessLow), label = "trx")
    val smoothTrY by animateFloatAsState(liveQuad.tr.y, spring(stiffness = Spring.StiffnessLow), label = "try")
    val smoothBrX by animateFloatAsState(liveQuad.br.x, spring(stiffness = Spring.StiffnessLow), label = "brx")
    val smoothBrY by animateFloatAsState(liveQuad.br.y, spring(stiffness = Spring.StiffnessLow), label = "bry")
    val smoothBlX by animateFloatAsState(liveQuad.bl.x, spring(stiffness = Spring.StiffnessLow), label = "blx")
    val smoothBlY by animateFloatAsState(liveQuad.bl.y, spring(stiffness = Spring.StiffnessLow), label = "bly")

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    fun cleanupDrafts() {
        drafts.forEach { d ->
            runCatching { d.file.delete() }
        }
        drafts.clear()
    }

    PredictiveBackHandler { progress ->
        try {
            progress.collect { backEvent ->
                backSwipeProgress = backEvent.progress
            }
            cleanupDrafts()
            onDismiss()
        } catch (_: CancellationException) {
            backSwipeProgress = 0f
        }
    }

    fun capturePage() {
        val capture = imageCapture ?: return
        if (isCapturing) return
        isCapturing = true
        stableHitsState = 0
        steadyProgress = 0f
        lastSnapTimeMs = SystemClock.elapsedRealtime()
        val outFile = InputStaging.createCameraCaptureFile(context)
        val outputOptions = ImageCapture.OutputFileOptions.Builder(outFile).build()
        val mainExec = ContextCompat.getMainExecutor(context)

        scope.launch {
            shutterFlash.snapTo(0.65f)
            shutterFlash.animateTo(0f, animationSpec = tween(220))
        }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)

        capture.takePicture(
            outputOptions,
            mainExec,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    lastSnapTimeMs = SystemClock.elapsedRealtime()
                    stableHitsState = 0
                    steadyProgress = 0f
                    scope.launch {
                        val (quad, thumb) = withContext(Dispatchers.IO) {
                            val loaded = loadFilePreviewBitmap(
                                file = outFile,
                                isPdf = false,
                                maxDim = 480,
                            )
                            val det = loaded?.let { DocumentScanner.detectDocumentWithConfidence(it) }
                            val detected = if (det != null && det.detected) det.quad else DocumentQuad()
                            val mini = loadFilePreviewBitmap(
                                file = outFile,
                                isPdf = false,
                                maxDim = 140,
                                cropQuad = detected,
                                scanFilter = activeFilter,
                            )
                            loaded?.recycle()
                            detected to mini
                        }
                        drafts.add(
                            ScannedPageDraft(
                                file = outFile,
                                detectedQuad = quad,
                                scanFilter = activeFilter,
                                thumb = thumb,
                            ),
                        )
                        isCapturing = false
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    runCatching { outFile.delete() }
                    isCapturing = false
                    Toast.makeText(context, "Capture failed: ${exception.message}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    LaunchedEffect(torchEnabled, boundCamera) {
        boundCamera?.cameraControl?.enableTorch(torchEnabled)
    }

    DisposableEffect(lifecycleOwner) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        var providerRef: ProcessCameraProvider? = null
        var lastAnalyzedMs = 0L

        cameraProviderFuture.addListener(
            {
                try {
                    val provider = cameraProviderFuture.get()
                    providerRef = provider

                    val resSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .build()

                    val previewUseCase = Preview.Builder()
                        .setResolutionSelector(resSelector)
                        .build()
                        .also { it.surfaceProvider = previewView.surfaceProvider }

                    val captureUseCase = ImageCapture.Builder()
                        .setResolutionSelector(resSelector)
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .build()

                    val analysisUseCase = ImageAnalysis.Builder()
                        .setResolutionSelector(resSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysisUseCase.setAnalyzer(analysisExecutor) { imageProxy ->
                        try {
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastAnalyzedMs < 200L) return@setAnalyzer
                            lastAnalyzedMs = now

                            val rawBmp = imageProxy.toBitmap()
                            val rotDeg = imageProxy.imageInfo.rotationDegrees
                            val upright = try {
                                downscaleAndRotate(rawBmp, rotDeg, maxDim = 180)
                            } finally {
                                if (!rawBmp.isRecycled) rawBmp.recycle()
                            }
                            val aspect = upright.width.toFloat() / upright.height.coerceAtLeast(1).toFloat()
                            val detection = try {
                                DocumentScanner.detectDocumentWithConfidence(upright)
                            } finally {
                                upright.recycle()
                            }

                            mainExecutor.execute {
                                frameAspect = aspect.coerceIn(0.45f, 2.2f)
                                val paused = latestInspecting || isCapturing
                                val foundPaper = detection.detected && detection.confidence >= 0.45f
                                hasSteadyPage = foundPaper
                                if (foundPaper) {
                                    liveQuad = detection.quad
                                } else {
                                    liveQuad = DocumentQuad(
                                        QuadPoint(0.05f, 0.05f),
                                        QuadPoint(0.95f, 0.05f),
                                        QuadPoint(0.95f, 0.95f),
                                        QuadPoint(0.05f, 0.95f),
                                    )
                                }

                                val cooledDown = SystemClock.elapsedRealtime() - lastSnapTimeMs > 1800L
                                if (!latestAutoSnap || paused || !foundPaper || !cooledDown) {
                                    stableHitsState = 0
                                    steadyProgress = 0f
                                    prevCandidateMain = detection.quad
                                    return@execute
                                }

                                val delta = maxCornerDelta(prevCandidateMain, detection.quad)
                                prevCandidateMain = detection.quad
                                val nextHits = if (delta < 0.032f) {
                                    (stableHitsState + 1).coerceAtMost(5)
                                } else {
                                    0
                                }
                                stableHitsState = nextHits
                                val nextProgress = (nextHits / 5f).coerceIn(0f, 1f)
                                steadyProgress = nextProgress

                                if (nextProgress >= 1f) {
                                    stableHitsState = 0
                                    steadyProgress = 0f
                                    capturePage()
                                }
                            }
                        } catch (_: Throwable) {
                            // Ignore malformed single frame
                        } finally {
                            imageProxy.close()
                        }
                    }

                    provider.unbindAll()
                    val cam = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        previewUseCase,
                        captureUseCase,
                        analysisUseCase,
                    )
                    boundCamera = cam
                    imageCapture = captureUseCase
                    cameraError = null
                } catch (err: Throwable) {
                    cameraError = err.message ?: "Unable to start camera preview"
                }
            },
            mainExecutor,
        )

        onDispose {
            runCatching { providerRef?.unbindAll() }
            runCatching { analysisExecutor.shutdownNow() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val scale = 1f - backSwipeProgress * 0.12f
                scaleX = scale
                scaleY = scale
                alpha = 1f - backSwipeProgress * 0.35f
            }
            .background(Color(0xFF070A0D)),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top HUD controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        cleanupDrafts()
                        onDismiss()
                    },
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close scanner", tint = Color.White)
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (autoSnapEnabled) Color(0xFF0B7A70) else Color(0xFF1E262E),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { autoSnapEnabled = !autoSnapEnabled },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            if (autoSnapEnabled) "Auto-Snap On" else "Manual Snap",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }
                }

                Row {
                    IconButton(onClick = { showGrid = !showGrid }) {
                        Icon(
                            if (showGrid) Icons.Rounded.GridOn else Icons.Rounded.GridOff,
                            contentDescription = "Toggle grid",
                            tint = Color.White,
                        )
                    }
                    if (boundCamera?.cameraInfo?.hasFlashUnit() == true) {
                        IconButton(onClick = { torchEnabled = !torchEnabled }) {
                            Icon(
                                if (torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                contentDescription = "Toggle torch",
                                tint = if (torchEnabled) Color(0xFFFFD54F) else Color.White,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            cleanupDrafts()
                            onFallbackSystemCamera()
                        },
                    ) {
                        Icon(
                            Icons.Rounded.PhotoCamera,
                            contentDescription = "Use system camera",
                            tint = Color.White,
                        )
                    }
                }
            }

            // Camera Viewfinder + Live Paper Quad
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                val err = cameraError
                if (err != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Text(
                            err,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(
                            onClick = {
                                cleanupDrafts()
                                onFallbackSystemCamera()
                            },
                        ) {
                            Icon(Icons.Rounded.CameraAlt, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Open System Camera")
                        }
                    }
                } else {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Aspect-matched quad overlay matching PreviewView FIT_CENTER bounds
                    val quadPath = remember { Path() }
                    val accent = Color(0xFF4FD8C8)
                    val borderStroke = if (hasSteadyPage) accent else Color.White.copy(alpha = 0.5f)
                    Canvas(
                        modifier = Modifier.aspectRatio(frameAspect),
                    ) {
                        if (showGrid) {
                            val gridColor = Color.White.copy(alpha = 0.2f)
                            drawLine(gridColor, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), 1.dp.toPx())
                            drawLine(gridColor, Offset(size.width * 2f / 3f, 0f), Offset(size.width * 2f / 3f, size.height), 1.dp.toPx())
                            drawLine(gridColor, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), 1.dp.toPx())
                            drawLine(gridColor, Offset(0f, size.height * 2f / 3f), Offset(size.width, size.height * 2f / 3f), 1.dp.toPx())
                        }

                        if (hasSteadyPage) {
                            val pTL = Offset(smoothTlX * size.width, smoothTlY * size.height)
                            val pTR = Offset(smoothTrX * size.width, smoothTrY * size.height)
                            val pBR = Offset(smoothBrX * size.width, smoothBrY * size.height)
                            val pBL = Offset(smoothBlX * size.width, smoothBlY * size.height)

                            quadPath.reset()
                            quadPath.moveTo(pTL.x, pTL.y)
                            quadPath.lineTo(pTR.x, pTR.y)
                            quadPath.lineTo(pBR.x, pBR.y)
                            quadPath.lineTo(pBL.x, pBL.y)
                            quadPath.close()

                            clipPath(quadPath, clipOp = ClipOp.Difference) {
                                drawRect(Color.Black.copy(alpha = 0.42f))
                            }
                            drawPath(quadPath, color = borderStroke, style = Stroke(width = 2.6.dp.toPx()))
                            listOf(pTL, pTR, pBR, pBL).forEach { corner ->
                                drawCircle(color = accent, radius = 6.dp.toPx(), center = corner)
                            }
                        }
                    }

                    // Shutter flash feedback
                    if (shutterFlash.value > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White.copy(alpha = shutterFlash.value)),
                        )
                    }

                    // Helper hint pill
                    Surface(
                        color = Color.Black.copy(alpha = 0.56f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp),
                    ) {
                        Text(
                            text = when {
                                isCapturing -> "Capturing page..."
                                hasSteadyPage && autoSnapEnabled && steadyProgress > 0.35f -> "Hold steady — auto-snapping..."
                                hasSteadyPage -> "Page detected • Tap shutter to scan"
                                else -> "Aim document inside frame"
                            },
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Live Filter Selector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ScanFilter.entries.forEach { sf ->
                    FilterChip(
                        selected = activeFilter == sf,
                        onClick = { activeFilter = sf },
                        label = { Text(sf.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = Color(0xFF161D24),
                            labelColor = Color(0xFFE2E8F0),
                            selectedContainerColor = Color(0xFF0B7A70),
                            selectedLabelColor = Color.White,
                        ),
                    )
                }
            }

            // Captured Multi-Page Filmstrip
            AnimatedVisibility(
                visible = drafts.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(drafts, key = { _, d -> d.file.absolutePath }) { idx, draft ->
                        Box(
                            modifier = Modifier
                                .size(56.dp, 72.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1C242C))
                                .border(1.dp, Color(0xFF4FD8C8), RoundedCornerShape(10.dp))
                                .clickable { inspectingIndex = idx },
                        ) {
                            draft.thumb?.let { bmp ->
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Page ${idx + 1}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Surface(
                                color = Color.Black.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(3.dp),
                            ) {
                                Text(
                                    "${idx + 1}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                            Surface(
                                color = Color.Black.copy(alpha = 0.72f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(18.dp)
                                    .clickable {
                                        val removed = drafts.removeAt(idx)
                                        runCatching { removed.file.delete() }
                                    },
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Remove page",
                                    tint = Color.White,
                                    modifier = Modifier.padding(2.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Shutter + Finish Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.width(96.dp)) {
                    Text(
                        "${drafts.size} page${if (drafts.size == 1) "" else "s"}",
                        color = Color(0xFFCBD5E1),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                // Shutter button with steady-lock progress ring
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(80.dp),
                ) {
                    if (steadyProgress > 0f && autoSnapEnabled) {
                        CircularProgressIndicator(
                            progress = { steadyProgress },
                            color = Color(0xFF4FD8C8),
                            trackColor = Color.White.copy(alpha = 0.18f),
                            strokeWidth = 3.5.dp,
                            modifier = Modifier.size(78.dp),
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .tactilePress(enabled = !isCapturing && cameraError == null, pressedScale = 0.90f) {
                                capturePage()
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(4.dp)
                                .fillMaxSize()
                                .border(2.dp, Color(0xFF0B7A70), CircleShape),
                        )
                    }
                }

                Box(
                    modifier = Modifier.width(96.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Button(
                        onClick = {
                            val result = drafts.toList()
                            drafts.clear()
                            onFinishPages(result)
                        },
                        enabled = drafts.isNotEmpty() && !isCapturing,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF0B7A70),
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Done", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Page inspector & retake sheet inside scanner
        val inspectIdx = inspectingIndex
        val inspectedDraft = if (inspectIdx != null && inspectIdx in drafts.indices) drafts[inspectIdx] else null
        if (inspectIdx != null && inspectedDraft != null) {
            var fullBmp by remember(inspectedDraft.file) { mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(inspectedDraft.file, inspectedDraft.scanFilter) {
                fullBmp = withContext(Dispatchers.IO) {
                    loadFilePreviewBitmap(
                        file = inspectedDraft.file,
                        isPdf = false,
                        maxDim = 1100,
                        cropQuad = inspectedDraft.detectedQuad,
                        scanFilter = inspectedDraft.scanFilter,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(18.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Page ${inspectIdx + 1} of ${drafts.size}",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        IconButton(onClick = { inspectingIndex = null }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close preview", tint = Color.White)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFF14191F)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = fullBmp
                        if (bmp != null && !bmp.isRecycled) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Scanned page ${inspectIdx + 1}",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            CircularProgressIndicator(color = Color(0xFF4FD8C8))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                val removed = drafts.removeAt(inspectIdx)
                                runCatching { removed.file.delete() }
                                inspectingIndex = null
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF334155),
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("Retake page")
                        }
                        Button(
                            onClick = { inspectingIndex = null },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF0B7A70),
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("Keep page", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

private fun downscaleAndRotate(src: Bitmap, rotationDegrees: Int, maxDim: Int): Bitmap {
    val longest = max(src.width, src.height).coerceAtLeast(1)
    val scale = if (longest > maxDim) maxDim.toFloat() / longest else 1f
    val matrix = Matrix().apply {
        if (scale != 1f) postScale(scale, scale)
        if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
    }
    return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
}

private fun maxCornerDelta(a: DocumentQuad, b: DocumentQuad): Float = maxOf(
    abs(a.tl.x - b.tl.x),
    abs(a.tl.y - b.tl.y),
    abs(a.tr.x - b.tr.x),
    abs(a.tr.y - b.tr.y),
    abs(a.br.x - b.br.x),
    abs(a.br.y - b.br.y),
    abs(a.bl.x - b.bl.x),
    abs(a.bl.y - b.bl.y),
)
