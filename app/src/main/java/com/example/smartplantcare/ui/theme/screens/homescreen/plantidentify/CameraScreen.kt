package com.example.smartplantcare.ui.theme.screens.homescreen.plantidentify

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.smartplantcare.plantnetnetwork.PlantIdentificationUsage
import com.example.smartplantcare.plantnetnetwork.PlantIdentificationUsageRepository.Companion.DAILY_LIMIT
import com.example.smartplantcare.ui.theme.DefaultAppearanceScope
import com.example.smartplantcare.ui.theme.screens.homescreen.HomeColors
import com.example.smartplantcare.ui.theme.screens.homescreen.HomeInterFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale

private val SemiTransparentBlack = Color.Black.copy(alpha = 0.48f)

@Composable
fun PlantIdentifyScreen(
    onBack: () -> Unit = {},
    isGuest: Boolean = false,
    onNavigateToLogin: () -> Unit = {},
    onNavigateToSignUp: () -> Unit = {}
) {
    var showAuthDialog by remember(isGuest) { mutableStateOf(isGuest) }

    if (showAuthDialog) {
        DefaultAppearanceScope {
            PlantIdentificationAuthDialog(
                onSignIn = onNavigateToLogin,
                onCreateAccount = onNavigateToSignUp,
                onDismiss = onBack
            )
        }
        return
    }

    val context = LocalContext.current.applicationContext
    val viewModel: PlantIdentifyViewModel = viewModel(
        factory = object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(PlantIdentifyViewModel::class.java)) {
                    return PlantIdentifyViewModel(context) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class")
            }
        }
    )

    val uiState = viewModel.uiState
    val usage = viewModel.usage
    var lastCapturedFile by remember { mutableStateOf<File?>(null) }

    when (uiState) {
        is IdentifyUiState.Idle -> {
            DefaultAppearanceScope {
                CameraScreen(
                    onImageReady = { file ->
                        lastCapturedFile = file
                        viewModel.identifyPlant(file)
                    },
                    onBack = onBack,
                    usage = usage,
                    dailyLimit = DAILY_LIMIT
                )
            }
        }
        is IdentifyUiState.Scanning -> {
            DefaultAppearanceScope {
                ScanningAnimationScreen(imageFile = lastCapturedFile)
            }
        }
        is IdentifyUiState.Result -> {
            PlantResultScreen(
                topMatch = uiState.topMatch,
                allResults = uiState.allResults,
                onCaptureAnother = { viewModel.resetToIdle() },
                onBack = onBack,
                usage = usage,
                dailyLimit = DAILY_LIMIT
            )
        }
        is IdentifyUiState.Error -> {
            ErrorScreen(
                message = uiState.message,
                onRetry = { viewModel.resetToIdle() },
                onBack = onBack
            )
        }
    }
}

@Composable
fun CameraScreen(
    onImageReady: (File) -> Unit,
    onBack: () -> Unit,
    usage: PlantIdentificationUsage? = null,
    dailyLimit: Int = 20
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isFlashOn by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var permissionRequested by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCameraPermission = isGranted
        permissionRequested = true
        if (!isGranted) {
            val isPermanentlyDenied = activity == null ||
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
            if (isPermanentlyDenied) {
                showSettingsDialog = true
            } else {
                onBack()
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                hasCameraPermission = granted
                if (granted) {
                    showSettingsDialog = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !permissionRequested) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            isCapturing = true
            coroutineScope.launch(Dispatchers.IO) {
                val file = uriToFile(context, it)
                withContext(Dispatchers.Main) {
                    isCapturing = false
                    if (file != null) onImageReady(file)
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                camera?.cameraControl?.enableTorch(false)
            } catch (_: Exception) {
            }
        }
    }

    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            title = {
                Text(
                    text = "Camera Permission Required",
                    fontFamily = HomeInterFont,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "This feature requires Camera permission to identify plants. Please enable Camera access from your device settings.",
                    fontFamily = HomeInterFont
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSettingsDialog = false
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = HomeColors.ForestPrimary)
                ) {
                    Text("Open Settings", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showSettingsDialog = false
                        onBack()
                    }
                ) {
                    Text("Cancel", color = HomeColors.TextSecondary)
                }
            },
            containerColor = HomeColors.SurfaceWhite,
            shape = RoundedCornerShape(22.dp)
        )
        return
    }

    if (!hasCameraPermission && !showSettingsDialog) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Camera Access Needed",
                    fontFamily = HomeInterFont,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "Allow camera permission to identify plants, or return to the previous screen.",
                    fontFamily = HomeInterFont,
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = 0.78f),
                    textAlign = TextAlign.Center
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = onBack) {
                        Text("Back", color = Color.White)
                    }
                    Button(
                        onClick = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                        colors = ButtonDefaults.buttonColors(containerColor = HomeColors.ForestPrimary)
                    ) {
                        Text("Allow Camera", color = Color.White)
                    }
                }
            }
        }
        return
    }

    val configuration = LocalConfiguration.current
    val overlaySize = if (configuration.screenHeightDp < 720) 200.dp else 260.dp
    val hasFlashUnit = camera?.cameraInfo?.hasFlashUnit() == true

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidViewCameraPreview(
            onCameraReady = { cam, capture ->
                camera = cam
                imageCapture = capture
            },
            lifecycleOwner = lifecycleOwner
        )

        IdentifyCutoutOverlay(boxSize = overlaySize)

        // Subtle top & bottom gradient scrims for crisp readability in sunlight
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent)
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                    )
                )
        )

        ScanViewfinderOverlay(
            overlaySize = overlaySize,
            modifier = Modifier.align(Alignment.Center)
        )

        // Top Bar + Usage Pill
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircleIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack
                )

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        color = SemiTransparentBlack,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
                    ) {
                        Text(
                            text = "Plant Species Identifier",
                            fontFamily = HomeInterFont,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.size(44.dp))
            }

            usage?.let { u ->
                UsageBanner(
                    usedCount = u.identifyCount.toInt(),
                    dailyLimit = dailyLimit,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 22.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                color = SemiTransparentBlack,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
            ) {
                Text(
                    text = "Center the leaf or plant inside the square  •  Pinch to zoom",
                    fontFamily = HomeInterFont,
                    color = Color.White,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CircleIconButton(
                        icon = Icons.Filled.PhotoLibrary,
                        contentDescription = "Upload from gallery",
                        size = 52.dp,
                        enabled = !isCapturing,
                        onClick = { galleryLauncher.launch("image/*") }
                    )
                    Text(
                        text = "Gallery",
                        fontFamily = HomeInterFont,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                ShutterButton(
                    isCapturing = isCapturing,
                    enabled = imageCapture != null && !isCapturing,
                    onClick = {
                        if (!isCapturing && imageCapture != null) {
                            isCapturing = true
                            if (isFlashOn) {
                                isFlashOn = false
                                runCatching { camera?.cameraControl?.enableTorch(false) }
                            }
                            captureImage(
                                context = context,
                                imageCapture = imageCapture,
                                onImageSaved = { file ->
                                    isCapturing = false
                                    onImageReady(file)
                                },
                                onCaptureError = {
                                    isCapturing = false
                                }
                            )
                        }
                    }
                )

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CircleIconButton(
                        icon = if (isFlashOn) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                        contentDescription = "Toggle flash",
                        size = 52.dp,
                        enabled = hasFlashUnit && !isCapturing,
                        iconTint = when {
                            !hasFlashUnit -> Color.White.copy(alpha = 0.35f)
                            isFlashOn -> Color(0xFFFFEB3B)
                            else -> Color.White
                        },
                        onClick = {
                            if (hasFlashUnit) {
                                isFlashOn = !isFlashOn
                                camera?.cameraControl?.enableTorch(isFlashOn)
                            }
                        }
                    )
                    Text(
                        text = if (isFlashOn) "Flash On" else "Flash",
                        fontFamily = HomeInterFont,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isFlashOn) Color(0xFFFFEB3B) else Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ShutterButton(
    isCapturing: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(82.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.22f))
            .border(2.5.dp, Color.White.copy(alpha = 0.85f), CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled && !isCapturing,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(HomeColors.ForestMedium, HomeColors.ForestPrimary)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isCapturing) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(26.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.PhotoCamera,
                    contentDescription = "Capture Photo",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}

@Composable
private fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    size: Dp = 44.dp,
    enabled: Boolean = true,
    iconTint: Color = Color.White,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(SemiTransparentBlack)
            .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription, tint = iconTint)
    }
}

@Composable
private fun IdentifyCutoutOverlay(boxSize: Dp) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val boxPx = boxSize.toPx()
        val left = (size.width - boxPx) / 2f
        val top = (size.height - boxPx) / 2f
        val cornerPx = 22.dp.toPx()

        val cutoutPath = Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(left, top, left + boxPx, top + boxPx),
                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                )
            )
        }
        clipPath(cutoutPath, clipOp = ClipOp.Difference) {
            drawRect(Color.Black.copy(alpha = 0.45f))
        }
    }
}

@Composable
private fun ScanViewfinderOverlay(
    overlaySize: Dp,
    modifier: Modifier = Modifier
) {
    val color = HomeColors.MintGlow
    Canvas(modifier = modifier.size(overlaySize)) {
        val cornerLength = 34.dp.toPx()
        val strokeWidth = 4.dp.toPx()
        val w = size.width
        val h = size.height

        drawLine(color, Offset(0f, 0f), Offset(cornerLength, 0f), strokeWidth, cap = StrokeCap.Round)
        drawLine(color, Offset(0f, 0f), Offset(0f, cornerLength), strokeWidth, cap = StrokeCap.Round)
        drawLine(color, Offset(w, 0f), Offset(w - cornerLength, 0f), strokeWidth, cap = StrokeCap.Round)
        drawLine(color, Offset(w, 0f), Offset(w, cornerLength), strokeWidth, cap = StrokeCap.Round)
        drawLine(color, Offset(0f, h), Offset(cornerLength, h), strokeWidth, cap = StrokeCap.Round)
        drawLine(color, Offset(0f, h), Offset(0f, h - cornerLength), strokeWidth, cap = StrokeCap.Round)
        drawLine(color, Offset(w, h), Offset(w - cornerLength, h), strokeWidth, cap = StrokeCap.Round)
        drawLine(color, Offset(w, h), Offset(w, h - cornerLength), strokeWidth, cap = StrokeCap.Round)
    }
}

@Composable
private fun AndroidViewCameraPreview(
    onCameraReady: (Camera, ImageCapture) -> Unit,
    lifecycleOwner: LifecycleOwner
) {
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var isDisposed by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed = true
            try {
                cameraProvider?.unbindAll()
            } catch (_: Exception) {
            }
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener({
                if (isDisposed) return@addListener
                try {
                    val provider = cameraProviderFuture.get()
                    if (isDisposed) return@addListener
                    cameraProvider = provider
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val imageCapture = ImageCapture.Builder()
                        .setTargetResolution(android.util.Size(1600, 1200))
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .build()
                    provider.unbindAll()
                    val cam = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageCapture
                    )
                    val scaleGestureDetector = ScaleGestureDetector(
                        ctx,
                        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            override fun onScale(detector: ScaleGestureDetector): Boolean {
                                val zoomState = cam.cameraInfo.zoomState.value ?: return false
                                cam.cameraControl.setZoomRatio((zoomState.zoomRatio * detector.scaleFactor)
                                    .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio))
                                return true
                            }
                        }
                    )
                    previewView.setOnTouchListener { v, event ->
                        scaleGestureDetector.onTouchEvent(event)
                        if (event.action == MotionEvent.ACTION_UP) {
                            v.performClick()
                        }
                        true
                    }
                    onCameraReady(cam, imageCapture)
                } catch (e: Exception) {
                    android.util.Log.e("PlantCamera", "Camera init failed", e)
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        }
    )
}

private fun captureImage(
    context: Context,
    imageCapture: ImageCapture?,
    onImageSaved: (File) -> Unit,
    onCaptureError: () -> Unit = {}
) {
    val capture = imageCapture ?: run {
        onCaptureError()
        return
    }
    val fileName = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + "_plant.jpg"
    val outputFile = File(context.cacheDir, fileName)
    val mainExecutor = ContextCompat.getMainExecutor(context)
    val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()
    try {
        capture.takePicture(
            outputOptions,
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    mainExecutor.execute { onImageSaved(outputFile) }
                }

                override fun onError(exception: ImageCaptureException) {
                    outputFile.delete()
                    android.util.Log.e("PlantCamera", "Image capture error", exception)
                    mainExecutor.execute { onCaptureError() }
                }
            }
        )
    } catch (e: Exception) {
        outputFile.delete()
        android.util.Log.e("LeafCamera", "Unable to start capture", e)
        mainExecutor.execute { onCaptureError() }
    }
}

private suspend fun uriToFile(context: Context, uri: Uri): File? {
    return try {
        val fileName = "upload_" + System.currentTimeMillis() + "_plant.jpg"
        val outputFile = File(context.cacheDir, fileName)
        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            FileOutputStream(outputFile).use { output -> inputStream.copyTo(output) }
        } ?: return null
        outputFile
    } catch (e: Exception) {
        android.util.Log.e("PlantCamera", "Error converting URI to file", e)
        null
    }
}
