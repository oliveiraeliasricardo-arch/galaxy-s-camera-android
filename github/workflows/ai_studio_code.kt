package com.galaxys.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

private val SamsungYellow = Color(0xFFFFD400)
private val SamsungRed = Color(0xFFFF3B30)

enum class CamMode(val label: String) {
    PORTRAIT("RETRATO"),
    PHOTO("FOTO"),
    VIDEO("VÍDEO"),
    PRO("PRO"),
    NIGHT("NOITE")
}

enum class AspectRatioOption(val label: String, val ratio: Float?) {
    R3_4("3:4", 3f / 4f),
    R9_16("9:16", 9f / 16f),
    R1_1("1:1", 1f),
    FULL("Full", null)
}

@Composable
fun GalaxyCameraScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermissions by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        hasPermissions = perms[Manifest.permission.CAMERA] == true
    }

    LaunchedEffect(Unit) {
        if (!hasPermissions) {
            val perms = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT <= 28) perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            permissionLauncher.launch(perms.toTypedArray())
        }
    }

    if (!hasPermissions) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = SamsungYellow, modifier = Modifier.size(64.dp))
                Text("Permissão de Câmera Necessária", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Button(
                    onClick = { permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                    colors = ButtonDefaults.buttonColors(containerColor = SamsungYellow, contentColor = Color.Black)
                ) {
                    Text("Permitir Câmera", fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }

    var currentMode by remember { mutableStateOf(CamMode.PHOTO) }
    var ratioIndex by remember { mutableIntStateOf(0) }
    var isBackCamera by remember { mutableStateOf(true) }
    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var torchEnabled by remember { mutableStateOf(false) }
    var showGrid by remember { mutableStateOf(false) }
    var timerSeconds by remember { mutableIntStateOf(0) }
    var countdownLeft by remember { mutableIntStateOf(0) }

    var currentZoom by remember { mutableFloatStateOf(1f) }
    var minZoom by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(10f) }

    var evIndex by remember { mutableIntStateOf(0) }
    var evMin by remember { mutableIntStateOf(-6) }
    var evMax by remember { mutableIntStateOf(6) }

    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var lastSavedUri by remember { mutableStateOf<Uri?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var recSeconds by remember { mutableIntStateOf(0) }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    // Rec timer
    LaunchedEffect(isRecording) {
        if (isRecording) {
            recSeconds = 0
            while (isRecording) {
                delay(1000)
                recSeconds++
            }
        }
    }

    // Auto-hide focus ring
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(2000)
            focusPoint = null
        }
    }

    // Bind CameraX
    LaunchedEffect(isBackCamera, currentMode) {
        val cameraProvider = ProcessCameraProvider.getInstance(context).get()
        val selector = if (isBackCamera) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA

        val preview = Preview.Builder().build().also {
            it.surfaceProvider = previewView.surfaceProvider
        }

        val imgCap = ImageCapture.Builder()
            .setCaptureMode(
                if (currentMode == CamMode.NIGHT) ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
            )
            .setFlashMode(flashMode)
            .build()

        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HIGHEST))
            .build()
        val vidCap = VideoCapture.withOutput(recorder)

        try {
            cameraProvider.unbindAll()
            val boundCamera = if (currentMode == CamMode.VIDEO) {
                cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, vidCap)
            } else {
                cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, imgCap)
            }

            camera = boundCamera
            imageCapture = imgCap
            videoCapture = vidCap

            boundCamera.cameraInfo.zoomState.value?.let { zs ->
                minZoom = zs.minZoomRatio
                maxZoom = zs.maxZoomRatio
                currentZoom = 1f.coerceIn(minZoom, maxZoom)
                boundCamera.cameraControl.setZoomRatio(currentZoom)
            }

            val expState = boundCamera.cameraInfo.exposureState
            if (expState.isExposureCompensationSupported) {
                evMin = expState.exposureCompensationRange.lower
                evMax = expState.exposureCompensationRange.upper
                evIndex = 0
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Erro ao abrir câmera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun takePhotoNow() {
        val imgCap = imageCapture ?: return
        imgCap.flashMode = flashMode

        val name = "GalaxyS_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}"
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GalaxySCamera")
            }
        }

        val outputOptions = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            contentValues
        ).build()

        imgCap.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    lastSavedUri = output.savedUri
                    Toast.makeText(context, "Foto salva na Galeria!", Toast.LENGTH_SHORT).show()
                }
                override fun onError(exc: ImageCaptureException) {
                    Toast.makeText(context, "Erro: ${exc.message}", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    fun toggleVideo() {
        if (isRecording) {
            activeRecording?.stop()
            activeRecording = null
            isRecording = false
            return
        }

        val vidCap = videoCapture ?: return
        val name = "GalaxyS_VID_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}"
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/GalaxySCamera")
            }
        }

        val mediaStoreOutput = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(contentValues).build()

        val hasAudio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        var pending = vidCap.output.prepareRecording(context, mediaStoreOutput)
        if (hasAudio) pending = pending.withAudioEnabled()

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            if (event is VideoRecordEvent.Finalize) {
                isRecording = false
                if (!event.hasError()) {
                    lastSavedUri = event.outputResults.outputUri
                    Toast.makeText(context, "Vídeo salvo na Galeria!", Toast.LENGTH_SHORT).show()
                }
            }
        }
        isRecording = true
    }

    // Countdown coroutine trigger
    LaunchedEffect(countdownLeft) {
        if (countdownLeft > 0) {
            delay(1000)
            if (countdownLeft == 1) {
                countdownLeft = 0
                takePhotoNow()
            } else {
                countdownLeft--
            }
        }
    }

    val currentRatio = AspectRatioOption.entries[ratioIndex]

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // TOP BAR
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Flash
                IconButton(onClick = {
                    if (currentMode == CamMode.VIDEO) {
                        torchEnabled = !torchEnabled
                        camera?.cameraControl?.enableTorch(torchEnabled)
                    } else {
                        flashMode = when (flashMode) {
                            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                            else -> ImageCapture.FLASH_MODE_OFF
                        }
                    }
                }) {
                    val activeFlash = torchEnabled || flashMode != ImageCapture.FLASH_MODE_OFF
                    Icon(
                        imageVector = when {
                            flashMode == ImageCapture.FLASH_MODE_AUTO -> Icons.Rounded.FlashAuto
                            activeFlash -> Icons.Rounded.FlashOn
                            else -> Icons.Rounded.FlashOff
                        },
                        contentDescription = "Flash",
                        tint = if (activeFlash) SamsungYellow else Color.White
                    )
                }

                // Timer
                TextButton(onClick = {
                    timerSeconds = when (timerSeconds) {
                        0 -> 2
                        2 -> 5
                        5 -> 10
                        else -> 0
                    }
                }) {
                    Icon(Icons.Rounded.Timer, contentDescription = "Timer", tint = if (timerSeconds > 0) SamsungYellow else Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (timerSeconds == 0) "Off" else "${timerSeconds}s", color = if (timerSeconds > 0) SamsungYellow else Color.White, fontWeight = FontWeight.Bold)
                }

                // Aspect Ratio
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.5.dp, Color.White, RoundedCornerShape(6.dp))
                        .clickable { ratioIndex = (ratioIndex + 1) % AspectRatioOption.entries.size }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(currentRatio.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                // Grid 3x3
                IconButton(onClick = { showGrid = !showGrid }) {
                    Icon(Icons.Rounded.GridOn, contentDescription = "Grade", tint = if (showGrid) SamsungYellow else Color.White)
                }
            }

            // VIEWFINDER
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val frameMod = if (currentRatio.ratio != null) {
                    Modifier.fillMaxWidth().aspectRatio(currentRatio.ratio).clip(RoundedCornerShape(18.dp))
                } else {
                    Modifier.fillMaxSize()
                }

                Box(
                    modifier = frameMod
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                focusPoint = offset
                                val point = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                                val action = FocusMeteringAction.Builder(point).build()
                                camera?.cameraControl?.startFocusAndMetering(action)
                            }
                        }
                        .pointerInput(minZoom, maxZoom) {
                            detectTransformGestures { _, _, zoomChange, _ ->
                                val newZoom = (currentZoom * zoomChange).coerceIn(minZoom, maxZoom)
                                currentZoom = newZoom
                                camera?.cameraControl?.setZoomRatio(newZoom)
                            }
                        }
                ) {
                    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

                    // 3x3 Grid
                    if (showGrid) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val lineColor = Color.White.copy(alpha = 0.35f)
                            drawLine(lineColor, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), 1.5f)
                            drawLine(lineColor, Offset(size.width * 2f / 3f, 0f), Offset(size.width * 2f / 3f, size.height), 1.5f)
                            drawLine(lineColor, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), 1.5f)
                            drawLine(lineColor, Offset(0f, size.height * 2f / 3f), Offset(size.width, size.height * 2f / 3f), 1.5f)
                        }
                    }

                    // Focus Ring
                    focusPoint?.let { pt ->
                        Box(
                            modifier = Modifier
                                .offset { IntOffset((pt.x - 36.dp.toPx()).roundToInt(), (pt.y - 36.dp.toPx()).roundToInt()) }
                                .size(72.dp)
                                .border(2.dp, SamsungYellow, CircleShape)
                        )
                    }
                }

                // Recording timer badge
                if (isRecording) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(Modifier.size(9.dp).background(SamsungRed, CircleShape))
                        Text(String.format("%02d:%02d", recSeconds / 60, recSeconds % 60), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }

                // Countdown text
                if (countdownLeft > 0) {
                    Text(countdownLeft.toString(), color = Color.White, fontSize = 84.sp, fontWeight = FontWeight.Bold)
                }
            }

            // PRO EXPOSURE BAR + ZOOM PILLS
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedVisibility(visible = currentMode == CamMode.PRO) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .background(Color(0xFF1A1A1A), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("EV $evIndex", color = SamsungYellow, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.width(46.dp))
                        Slider(
                            value = evIndex.toFloat(),
                            onValueChange = {
                                evIndex = it.roundToInt()
                                camera?.cameraControl?.setExposureCompensationIndex(evIndex)
                            },
                            valueRange = evMin.toFloat()..evMax.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = SamsungYellow, activeTrackColor = SamsungYellow),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Samsung Zoom Pills (0.6x, 1x, 3x, 10x)
                Row(
                    modifier = Modifier
                        .background(Color(0x88141414), RoundedCornerShape(24.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val zoomSteps = buildList {
                        if (minZoom < 0.85f) add(0.6f)
                        add(1f)
                        if (maxZoom >= 2.8f) add(3f)
                        if (maxZoom >= 9.5f) add(10f)
                    }

                    zoomSteps.forEach { target ->
                        val isSelected = kotlin.math.abs(currentZoom - target) < 0.25f ||
                            (target == zoomSteps.last() && currentZoom > target)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable {
                                    val clamped = target.coerceIn(minZoom, maxZoom)
                                    currentZoom = clamped
                                    camera?.cameraControl?.setZoomRatio(clamped)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            val label = if (isSelected) {
                                if (currentZoom >= 10f) "${currentZoom.roundToInt()}x"
                                else if (currentZoom < 1f) String.format(Locale.US, "%.1fx", currentZoom)
                                else "${String.format(Locale.US, "%.1f", currentZoom).removeSuffix(".0")}x"
                            } else {
                                if (target < 1f) "0.6" else target.toInt().toString()
                            }
                            Text(
                                text = label,
                                color = if (isSelected) SamsungYellow else Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // BOTTOM MODE CAROUSEL + SHUTTER
            Column(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp, top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CamMode.entries.forEach { mode ->
                        val active = currentMode == mode
                        Text(
                            text = mode.label,
                            color = if (active) SamsungYellow else Color.White.copy(alpha = 0.65f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable(enabled = !isRecording) { currentMode = mode }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Open Gallery Button
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF1C1C1E))
                            .border(1.5.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                            .clickable { openGallery(context, lastSavedUri) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = "Galeria", tint = Color.White)
                    }

                    // Shutter Button
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .clip(CircleShape)
                            .border(4.dp, Color.White, CircleShape)
                            .clickable {
                                if (currentMode == CamMode.VIDEO) {
                                    toggleVideo()
                                } else if (timerSeconds > 0) {
                                    countdownLeft = timerSeconds
                                } else {
                                    takePhotoNow()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val innerColor = if (currentMode == CamMode.VIDEO) SamsungRed else Color.White
                        val innerShape = if (isRecording) RoundedCornerShape(8.dp) else CircleShape
                        val innerSize = if (isRecording) 30.dp else 60.dp
                        Box(modifier = Modifier.size(innerSize).clip(innerShape).background(innerColor))
                    }

                    // Flip Camera Button
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable(enabled = !isRecording) { isBackCamera = !isBackCamera },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Cameraswitch, contentDescription = "Alternar", tint = Color.White)
                    }
                }
            }
        }
    }
}

private fun openGallery(context: Context, lastUri: Uri?) {
    val intent = if (lastUri != null) {
        Intent(Intent.ACTION_VIEW, lastUri).apply { addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    } else {
        Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
    }
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, "Nenhuma galeria encontrada", Toast.LENGTH_SHORT).show()
    }
}