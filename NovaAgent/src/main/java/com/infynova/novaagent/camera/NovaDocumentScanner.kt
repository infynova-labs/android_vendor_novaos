package com.infynova.novaagent.camera

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.perception.RealVoiceAndOcrEngine
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import com.infynova.novaagent.ui.theme.rememberNovaHaptics
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.Executor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NovaDocumentScanner(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember {
        context.applicationContext as NovaAgentApplication
    }
    val activity = remember(context) { context.findActivity() }
    val engine = remember(activity) {
        activity?.let { RealVoiceAndOcrEngine(it, context) }
    }
    val scope = rememberCoroutineScope()
    val haptics = rememberNovaHaptics()
    val lifecycleOwner = context.findLifecycleOwner()
    var cameraPermissionGranted by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    var surfaceView by remember { mutableStateOf<SurfaceView?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraPermissionGranted = granted
        if (!granted) status = "Camera permission is required to scan documents."
    }

    LaunchedEffect(cameraPermissionGranted, surfaceView, lifecycleOwner) {
        if (!cameraPermissionGranted || surfaceView == null || lifecycleOwner == null) {
            imageCapture = null
            return@LaunchedEffect
        }
        var provider: ProcessCameraProvider? = null
        var bridge: CameraSurfaceBridge? = null
        try {
            val cameraProvider = withContext(Dispatchers.IO) {
                ProcessCameraProvider.getInstance(context).get()
            }
            provider = cameraProvider
            val surface = requireNotNull(surfaceView)
            val cameraBridge = CameraSurfaceBridge(surface, mainThreadExecutor())
            bridge = cameraBridge
            val preview = Preview.Builder().build().apply {
                setSurfaceProvider(mainThreadExecutor(), cameraBridge::provide)
            }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setTargetRotation(surface.display?.rotation ?: Surface.ROTATION_0)
                .build()
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                capture
            )
            imageCapture = capture
            status = null
            kotlinx.coroutines.awaitCancellation()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            imageCapture = null
            status = "Camera could not start: ${error.message ?: "unavailable."}"
        } finally {
            imageCapture = null
            bridge?.close()
            provider?.unbindAll()
        }
    }

    DisposableEffect(Unit) {
        onDispose { engine?.cancelListening() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("DOCUMENT SCANNER", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "Auto-crop and enhance on-device. OCR stays local; the processed scan is saved to Pictures/NovaOS Scans.",
            style = NovaTypography.bodySmall,
            color = SlateMuted
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .border(1.dp, HairlineStroke, RoundedCornerShape(24.dp))
                .background(CarbonElevated, RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (cameraPermissionGranted) {
                AndroidView(
                    factory = { viewContext ->
                        SurfaceView(viewContext).also { surfaceView = it }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp)
                )
                DocumentGuide(Modifier.fillMaxSize())
                if (imageCapture == null && !scanning) {
                    CircularProgressIndicator(color = ElectricCyan)
                }
            } else {
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                ) {
                    Text("ALLOW CAMERA", color = ObsidianCanvas)
                }
            }
            if (scanning) {
                CircularProgressIndicator(color = ElectricCyan)
            }
        }

        status?.let {
            Text(
                it,
                style = NovaTypography.bodySmall,
                color = if (it.startsWith("Saved")) ElectricCyan else SensorAmber
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "DOCUMENT / BILL MODE",
                style = NovaTypography.labelSmall,
                color = ElectricCyan
            )
            Button(
                onClick = {
                    val capture = imageCapture
                    if (capture == null || scanning) {
                        status = "Camera is still starting. Try again in a moment."
                        return@Button
                    }
                    if (KillSwitchController.isActive.value) {
                        status = "Scanning is paused by the Instinct kill switch."
                        return@Button
                    }
                    haptics(HapticType.ACTION_EXECUTE)
                    scanning = true
                    status = "Capturing and indexing locally…"
                    scope.launch {
                        val raw = File(context.cacheDir, "nova-scan-${UUID.randomUUID()}.jpg")
                        var processed: File? = null
                        try {
                            capture.takePicture(
                                ImageCapture.OutputFileOptions.Builder(raw).build(),
                                mainThreadExecutor(),
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(
                                        outputFileResults: ImageCapture.OutputFileResults
                                    ) {
                                        scope.launch {
                                            try {
                                                val activeEngine = engine
                                                    ?: error("Scanner activity is unavailable.")
                                                processed = withContext(Dispatchers.IO) {
                                                    prepareDocumentImage(raw, context.cacheDir)
                                                }
                                                var galleryError: String? = null
                                                val galleryUri = try {
                                                    withContext(Dispatchers.IO) {
                                                        copyToGallery(
                                                            context,
                                                            requireNotNull(processed)
                                                        )
                                                    }
                                                } catch (error: CancellationException) {
                                                    throw error
                                                } catch (error: Exception) {
                                                    galleryError =
                                                        error.message ?: "Android rejected the gallery save."
                                                    null
                                                }
                                                val result = try {
                                                    activeEngine.recognizeScreenshotAndSave(
                                                        uri = Uri.fromFile(requireNotNull(processed)),
                                                        displayName = "NovaOS document scan",
                                                        memoryVault = application.memoryVault
                                                    )
                                                } catch (error: CancellationException) {
                                                    throw error
                                                } catch (error: Exception) {
                                                    status = if (galleryUri != null) {
                                                        "Scan image saved; offline OCR failed: " +
                                                            (error.message ?: "recognition unavailable.")
                                                    } else {
                                                        "Scan was not saved or indexed: " +
                                                            (error.message ?: "OCR failed.") +
                                                            " Gallery error: ${galleryError.orEmpty()}"
                                                    }
                                                    null
                                                }
                                                if (result != null) {
                                                    status = if (galleryUri != null) {
                                                        "Saved and indexed offline. ${result.piiMaskedCount} sensitive value(s) masked."
                                                    } else {
                                                        "OCR is indexed in Capture Space; scan image was not saved: " +
                                                            galleryError.orEmpty()
                                                    }
                                                }
                                            } catch (error: CancellationException) {
                                                throw error
                                            } catch (error: Exception) {
                                                status = "Scan was not indexed: ${error.message ?: "OCR failed."}"
                                            } finally {
                                                scanning = false
                                                raw.delete()
                                                processed?.delete()
                                            }
                                        }
                                    }

                                    override fun onError(error: ImageCaptureException) {
                                        scanning = false
                                        status = "Camera capture failed: ${error.message ?: "try again."}"
                                        raw.delete()
                                    }
                                }
                            )
                        } catch (error: Exception) {
                            scanning = false
                            status = "Camera capture failed: ${error.message ?: "try again."}"
                            raw.delete()
                        }
                    }
                },
                enabled = cameraPermissionGranted && !scanning,
                shape = CircleShape,
                contentPadding = PaddingValues(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    disabledContainerColor = HairlineStroke
                )
            ) {
                Text(
                    if (scanning) "SCANNING" else "SCAN",
                    style = NovaTypography.labelMedium,
                    color = ObsidianCanvas
                )
            }
        }
    }
}

@Composable
private fun DocumentGuide(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val width = size.width * 0.78f
        val height = size.height * 0.62f
        val left = (size.width - width) / 2f
        val top = (size.height - height) / 2f
        drawRoundRect(
            color = ElectricCyan,
            topLeft = androidx.compose.ui.geometry.Offset(left, top),
            size = androidx.compose.ui.geometry.Size(width, height),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(22.dp.toPx()),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
        drawContext.canvas.nativeCanvas.drawText(
            "ALIGN DOCUMENT",
            size.width / 2f,
            top - 14.dp.toPx(),
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 12.dp.toPx()
                textAlign = android.graphics.Paint.Align.CENTER
                letterSpacing = 2f
            }
        )
    }
}

private suspend fun prepareDocumentImage(source: File, cacheDirectory: File): File =
    withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalStateException("Captured image is invalid.")
        }
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > MAX_DECODE_EDGE ||
            bounds.outHeight / sampleSize > MAX_DECODE_EDGE
        ) {
            sampleSize *= 2
        }
        val sourceBitmap = BitmapFactory.decodeFile(
            source.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: throw IllegalStateException("Captured image could not be decoded.")
        try {
            val oriented = orientBitmap(sourceBitmap, source)
            try {
                val crop = findPaperBounds(oriented)
                val document = Bitmap.createBitmap(
                    oriented,
                    crop.left,
                    crop.top,
                    crop.width(),
                    crop.height()
                )
                try {
                    val enhanced = enhanceForText(document)
                    try {
                        val output = File(cacheDirectory, "nova-scan-${UUID.randomUUID()}.png")
                        FileOutputStream(output).use { stream ->
                            check(enhanced.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                                "Enhanced image could not be written."
                            }
                            stream.fd.sync()
                        }
                        output
                    } finally {
                        enhanced.recycle()
                    }
                } finally {
                    document.recycle()
                }
            } finally {
                if (oriented !== sourceBitmap) oriented.recycle()
            }
        } finally {
            sourceBitmap.recycle()
        }
    }

private fun orientBitmap(source: Bitmap, file: File): Bitmap {
    val orientation = try {
        androidx.exifinterface.media.ExifInterface(file.absolutePath)
            .getAttributeInt(
                androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
            )
    } catch (error: java.io.IOException) {
        androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
    }
    val matrix = Matrix()
    when (orientation) {
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
            matrix.preScale(-1f, 1f)
        androidx.exifinterface.media.ExifInterface.ORIENTATION_FLIP_VERTICAL ->
            matrix.preScale(1f, -1f)
        else -> return source
    }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private fun findPaperBounds(bitmap: Bitmap): android.graphics.Rect {
    val step = (minOf(bitmap.width, bitmap.height) / 500).coerceAtLeast(1)
    var left = bitmap.width
    var top = bitmap.height
    var right = -1
    var bottom = -1
    var candidates = 0
    for (y in 0 until bitmap.height step step) {
        for (x in 0 until bitmap.width step step) {
            val pixel = bitmap.getPixel(x, y)
            val luminance = (
                Color.red(pixel) * 0.299f +
                    Color.green(pixel) * 0.587f +
                    Color.blue(pixel) * 0.114f
                ).toInt()
            if (luminance >= PAPER_LUMINANCE_THRESHOLD) {
                candidates++
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x)
                bottom = maxOf(bottom, y)
            }
        }
    }
    val candidateArea = if (right >= left && bottom >= top) {
        (right - left + step) * (bottom - top + step)
    } else {
        0
    }
    val imageArea = bitmap.width * bitmap.height
    if (
        candidates < MIN_PAPER_SAMPLES ||
        candidateArea < imageArea * MIN_PAPER_AREA ||
        candidateArea > imageArea * MAX_PAPER_AREA
    ) {
        return android.graphics.Rect(0, 0, bitmap.width, bitmap.height)
    }
    val padX = (right - left) / 80
    val padY = (bottom - top) / 80
    return android.graphics.Rect(
        (left - padX).coerceAtLeast(0),
        (top - padY).coerceAtLeast(0),
        (right + step + padX).coerceAtMost(bitmap.width),
        (bottom + step + padY).coerceAtMost(bitmap.height)
    )
}

private fun enhanceForText(source: Bitmap): Bitmap {
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val row = IntArray(source.width)
    for (y in 0 until source.height) {
        source.getPixels(row, 0, source.width, 0, y, source.width, 1)
        for (x in row.indices) {
            val pixel = row[x]
            val luminance = (
                Color.red(pixel) * 0.299f +
                    Color.green(pixel) * 0.587f +
                    Color.blue(pixel) * 0.114f
                )
            val enhanced = ((luminance - 128f) * TEXT_CONTRAST + 128f)
                .toInt()
                .coerceIn(0, 255)
            row[x] = Color.rgb(enhanced, enhanced, enhanced)
        }
        output.setPixels(row, 0, source.width, 0, y, source.width, 1)
    }
    return output
}

private suspend fun copyToGallery(context: Context, source: File): Uri =
    withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "NovaOS_Scan_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(
                MediaStore.Images.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_PICTURES}/NovaOS Scans"
            )
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Android did not create a gallery image.")
        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Gallery image stream is unavailable.")
            val complete = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            check(resolver.update(uri, complete, null, null) > 0) {
                "Gallery image could not be finalized."
            }
            uri
        } catch (error: Exception) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

private fun Context.findLifecycleOwner(): LifecycleOwner? {
    var current: Context = this
    while (true) {
        if (current is LifecycleOwner) return current
        current = (current as? ContextWrapper)?.baseContext ?: return null
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (true) {
        if (current is Activity) return current
        current = (current as? ContextWrapper)?.baseContext ?: return null
    }
}

private fun mainThreadExecutor(): Executor = Executor { command ->
    Handler(Looper.getMainLooper()).post(command)
}

private class CameraSurfaceBridge(
    private val view: SurfaceView,
    private val executor: Executor
) : SurfaceHolder.Callback {
    private var pendingRequest: SurfaceRequest? = null

    init {
        view.holder.addCallback(this)
    }

    fun provide(request: SurfaceRequest) {
        pendingRequest?.willNotProvideSurface()
        pendingRequest = request
        provideIfReady()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        provideIfReady()
    }

    override fun surfaceChanged(
        holder: SurfaceHolder,
        format: Int,
        width: Int,
        height: Int
    ) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        pendingRequest?.willNotProvideSurface()
        pendingRequest = null
    }

    fun close() {
        view.holder.removeCallback(this)
        pendingRequest?.willNotProvideSurface()
        pendingRequest = null
    }

    private fun provideIfReady() {
        val request = pendingRequest ?: return
        val surface = view.holder.surface
        if (!surface.isValid) return
        request.provideSurface(surface, executor) {
            if (pendingRequest === request) pendingRequest = null
        }
    }
}

private const val MAX_DECODE_EDGE = 2_400
private const val PAPER_LUMINANCE_THRESHOLD = 175
private const val MIN_PAPER_SAMPLES = 20
private const val MIN_PAPER_AREA = 0.18f
private const val MAX_PAPER_AREA = 0.98f
private const val TEXT_CONTRAST = 1.38f
