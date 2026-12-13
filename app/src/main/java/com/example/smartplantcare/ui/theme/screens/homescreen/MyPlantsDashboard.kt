package com.example.smartplantcare.ui.theme.screens.homescreen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.smartplantcare.iot.CropZoneConfig
import com.example.smartplantcare.iot.CropZonePhoto
import com.example.smartplantcare.iot.DeviceRole
import com.example.smartplantcare.iot.DeviceStatus
import com.example.smartplantcare.iot.DeviceTelemetry
import com.example.smartplantcare.iot.WeatherPolicy
import com.example.smartplantcare.iot.IotDomainLogic
import com.example.smartplantcare.iot.IrrigationModeSync
import com.example.smartplantcare.iot.LiveDeviceSnapshot
import com.example.smartplantcare.iot.MyPlantsSubPage
import com.example.smartplantcare.iot.MyPlantsUiState
import com.example.smartplantcare.iot.PendingCommandPhase
import com.example.smartplantcare.iot.SoilZoneTelemetry
import com.example.smartplantcare.util.NetworkMonitor
import kotlinx.coroutines.delay
import java.util.Locale

// ─── PAGE 3: Flagship Smart Botanical IoT Dashboard ──────────────────────────

@Composable
internal fun MyPlantsDashboardScreen(
    uiState: MyPlantsUiState,
    onSelectDevice: (String) -> Unit,
    onAddAnotherDevice: () -> Unit,
    onOpenSubPage: (MyPlantsSubPage) -> Unit,
    onSwitchMode: (String) -> Unit,
    onSwitchAutoIrrigation: (Boolean) -> Unit,
    onSelectPulseSec: (String, Int) -> Unit,
    onManualWater: (String) -> Unit,
    onEmergencyStop: () -> Unit,
    onClearEmergency: () -> Unit,
    onMuteBuzzer: () -> Unit,
    onRefreshWeather: () -> Unit = {},
    onEnablePhysicalLoads: () -> Unit = {},
    onResyncDevice: () -> Unit = {},
    onUploadCropPhoto: (String, Uri) -> Unit = { _, _ -> },
    onDeleteCropPhoto: (String) -> Unit = {}
) {
    val snapshot = uiState.liveSnapshot
    val role = uiState.activeRole

    if (snapshot == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BotanicalStyle.Background)
                .statusBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    color = HomeColors.ForestPrimary,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(36.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Syncing with your SmartPlantCare box...",
                    fontFamily = HomeInterFont,
                    fontSize = 14.sp, lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    color = HomeColors.TextSecondary
                )
            }
        }
        return
    }

    val status = snapshot.status
    val telemetry = snapshot.telemetry
    val config = snapshot.config
    val isOutdoor = config.mode.equals("OUTDOOR", ignoreCase = true)
    val isAutoIrrigation = status.autoIrrigationEnabled
    val irrigationModePending = IrrigationModeSync.isPending(snapshot)
    val hasCriticalAlert = snapshot.events.take(5).any { it.severity.equals("critical", true) }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(
        snapshot.deviceId,
        snapshot.receivedAtClientMs,
        snapshot.status.lastSeenAt,
        snapshot.telemetry.updatedAt
    ) {
        NetworkMonitor.refreshOnlineState()
        nowMs = System.currentTimeMillis()
        while (true) {
            delay(2_000L)
            NetworkMonitor.refreshOnlineState()
            nowMs = System.currentTimeMillis()
        }
    }
    val isPhoneOnline = uiState.isPhoneOnline
    val isCachedSnapshot = snapshot.isFromLocalCache
    val evalNowMs = if (!isPhoneOnline && uiState.phoneDisconnectedAtMs != null) {
        uiState.phoneDisconnectedAtMs
    } else {
        nowMs
    }
    val isDeviceOnline = !isCachedSnapshot && IotDomainLogic.isDeviceOnlineFresh(
        status = status,
        nowMs = evalNowMs,
        receivedAtClientMs = snapshot.receivedAtClientMs,
        telemetryUpdatedAt = telemetry.updatedAt
    )
    val resSysState = IotDomainLogic.resolvedReservoirSystemState(status, telemetry, config)

    val canManageCropPhotos = role.canControl
    var pendingPhotoCropSlug by remember { mutableStateOf<String?>(null) }
    var previewPhotoZone by remember { mutableStateOf<SoilZoneTelemetry?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { pickedUri ->
        val slug = pendingPhotoCropSlug
        pendingPhotoCropSlug = null
        if (pickedUri != null && slug != null && canManageCropPhotos) {
            onUploadCropPhoto(slug, pickedUri)
        }
    }

    fun launchCropPhotoPicker(slug: String) {
        if (!canManageCropPhotos) return
        pendingPhotoCropSlug = slug
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BotanicalStyle.Background)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 14.dp,
                bottom = HomeDimens.BottomBarClearance + 10.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Minimal Editorial Top App Bar
            item(key = "top_bar") {
                DashboardTopBar(
                    hasCriticalAlert = hasCriticalAlert,
                    isDeviceOnline = isDeviceOnline && isPhoneOnline,
                    onShareClick = { onOpenSubPage(MyPlantsSubPage.SHARE_PLANT) },
                    onLogClick = { onOpenSubPage(MyPlantsSubPage.EVENT_LOG) },
                    onSettingsClick = { onOpenSubPage(MyPlantsSubPage.DEVICE_SETTINGS) },
                    onAddBoxClick = onAddAnotherDevice
                )
            }

            // 2. Multi-Box Switcher Pills (Only shown if user has 2+ boxes)
            if (uiState.userDevices.size > 1) {
                item(key = "device_switcher") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(uiState.userDevices, key = { it.deviceId }) { link ->
                            val selected = link.deviceId == uiState.activeDeviceId
                            Surface(
                                color = if (selected) HomeColors.ForestPrimary else HomeColors.SurfaceWhite,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) HomeColors.ForestMedium else HomeColors.CardBorder
                                ),
                                shadowElevation = if (selected) 2.dp else 0.dp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { onSelectDevice(link.deviceId) }
                            ) {
                                Text(
                                    text = link.deviceId,
                                    fontFamily = HomeInterFont,
                                    fontSize = 13.sp, lineHeight = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) Color.White else HomeColors.TextPrimary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 3. Botanical Hero Card
            item(key = "hero_card") {
                BotanicalHeroCard(
                    snapshot = snapshot,
                    role = role,
                    isDeviceOnline = isDeviceOnline,
                    isPhoneOnline = isPhoneOnline,
                    nowMs = evalNowMs,
                    isOutdoor = isOutdoor,
                    isAutoIrrigation = isAutoIrrigation,
                    isSyncing = uiState.isSyncingDevice,
                    onResyncClick = onResyncDevice,
                    onLocationRefreshClick = onRefreshWeather
                )
            }

            // 4. Priority Live Status Banners (Offline / No Internet / Disconnected Mid-Watering)
            if (uiState.isWateringStatusUnknownDisconnected && (!isPhoneOnline || !isDeviceOnline)) {
                item(key = "banner_watering_unknown") {
                    InlineStatusBanner(
                        bg = HomeColors.WarningBg,
                        accent = HomeColors.WarningAmber,
                        icon = Icons.Filled.Warning,
                        title = "Connection Lost During Watering",
                        subtitle = "Live watering status is currently unknown while disconnected. Tap Refresh once reconnected to verify the device state."
                    )
                }
            }
            if (!isPhoneOnline) {
                item(key = "banner_no_internet") {
                    InlineStatusBanner(
                        bg = HomeColors.AlertBg,
                        accent = HomeColors.AlertRed,
                        icon = Icons.Filled.WifiOff,
                        title = "No Internet Connection",
                        subtitle = "Check your internet connection and tap Refresh to load live readings."
                    )
                }
            } else if (!isDeviceOnline) {
                item(key = "banner_offline") {
                    InlineStatusBanner(
                        bg = HomeColors.AlertBg,
                        accent = HomeColors.AlertRed,
                        icon = Icons.Filled.CloudOff,
                        title = "Device Offline",
                        subtitle = "Sensor and weather readings are paused. Check device power or Wi-Fi and tap Refresh."
                    )
                }
            }

            if (isDeviceOnline && isPhoneOnline) {
                if (!status.physicalLoadsEnabled && role.canControl) {
                    item(key = "banner_bench_safe") {
                        Surface(
                            color = HomeColors.WarningBg,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, HomeColors.WarningAmber.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Watering Output Paused",
                                        fontFamily = HomeInterFont,
                                        fontSize = 14.sp, lineHeight = 19.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = HomeColors.TextPrimary
                                    )
                                    Text(
                                        text = "Turn on watering output so your plant box can start delivering water.",
                                        fontFamily = HomeInterFont,
                                        fontSize = 12.5.sp,
                                        color = HomeColors.TextSecondary,
                                        lineHeight = 15.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Button(
                                    onClick = onEnablePhysicalLoads,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = HomeColors.ForestPrimary,
                                        contentColor = Color.White
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = "Enable",
                                        fontFamily = HomeInterFont,
                                        fontSize = 13.sp, lineHeight = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }

                if (status.emergencyStop || status.faultLockout) {
                    item(key = "banner_estop") {
                        EmergencyLockoutCard(
                            abortReason = status.lastAbortReason,
                            canControl = role.canControl,
                            onClearFault = onClearEmergency,
                            onMuteBuzzer = onMuteBuzzer
                        )
                    }
                }

                // Reservoir State Banners (Distinguish SENSOR_FAULT vs EMPTY / WAITING_FOR_REFILL vs REFILL_CONFIRMED)
                when (resSysState) {
                    "SENSOR_FAULT" -> {
                        item(key = "banner_res_fault") {
                            InlineStatusBanner(
                                bg = HomeColors.AlertBg,
                                accent = HomeColors.AlertRed,
                                icon = Icons.Filled.Warning,
                                title = "Reservoir Sensor Unavailable",
                                subtitle = "Unable to verify tank water level. Irrigation is safely blocked until the reservoir sensor recovers."
                            )
                        }
                    }
                    "WAITING_FOR_REFILL" -> {
                        item(key = "banner_res_wait_refill") {
                            InlineStatusBanner(
                                bg = HomeColors.AlertBg,
                                accent = HomeColors.AlertRed,
                                icon = Icons.Filled.WaterDrop,
                                title = "Waiting for Refill • Auto Irrigation Paused",
                                subtitle = "Automatic irrigation is paused. It will resume when sufficient water is available."
                            )
                        }
                    }
                    "EMPTY" -> {
                        item(key = "banner_res_empty") {
                            InlineStatusBanner(
                                bg = HomeColors.AlertBg,
                                accent = HomeColors.AlertRed,
                                icon = Icons.Filled.WaterDrop,
                                title = "Reservoir Empty",
                                subtitle = "Reservoir empty. Refill the water tank to enable irrigation."
                            )
                        }
                    }
                    "REFILL_CONFIRMED" -> {
                        item(key = "banner_res_refilled") {
                            val otherPause = when {
                                status.emergencyStop || status.faultLockout -> "emergency stop lockout"
                                isOutdoor && status.rainSuspensionActive -> "active rain suspension"
                                !status.physicalLoadsEnabled -> "paused watering output"
                                else -> null
                            }
                            InlineStatusBanner(
                                bg = HomeColors.SuccessBg,
                                accent = HomeColors.SuccessGreen,
                                icon = Icons.Filled.WaterDrop,
                                title = "Reservoir Refilled",
                                subtitle = if (otherPause == null) {
                                    "Water reservoir refilled. Irrigation is available again."
                                } else {
                                    "Water reservoir refilled, but irrigation remains paused due to $otherPause."
                                }
                            )
                        }
                    }
                }

            }

            // 5. Side-by-Side 2-Column Horizontal Smart Control Tiles (matching reference image)
            item(key = "smart_controls_bento") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmartControlTilesRow(
                    isAutoIrrigation = isAutoIrrigation,
                    isOutdoor = isOutdoor,
                    canControl = role.canControl && isDeviceOnline && isPhoneOnline,
                    onToggleAutoIrrigation = { onSwitchAutoIrrigation(!isAutoIrrigation) },
                    onToggleOutdoor = { onSwitchMode(if (isOutdoor) "INDOOR" else "OUTDOOR") }
                )
                if (irrigationModePending) {
                    Text(
                        text = "${if (config.autoIrrigationEnabled) "Automatic" else "Manual"} mode requested. Waiting for plant box confirmation.",
                        fontFamily = HomeInterFont,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = HomeColors.TextSecondary
                    )
                }
                }
            }

            // Crop zones
            item(key = "crops_section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DashboardSectionHeading(
                        title = "Crop Zones",
                        status = when {
                            !isDeviceOnline -> "Offline"
                            !isPhoneOnline -> "No Internet"
                            isAutoIrrigation -> "Auto Active"
                            else -> "Manual Mode"
                        }
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        telemetry.zones.forEach { zone ->
                            val cropCfg = config.cropConfig(zone.slug)
                            val baseLockReason = IotDomainLogic.manualWaterLockReason(role, snapshot, zone.slug)
                            val effectiveLockReason = when {
                                !isPhoneOnline -> "No internet connection"
                                !isDeviceOnline -> "Device offline"
                                else -> baseLockReason
                            }
                            val isZoneWatering = isDeviceOnline && IotDomainLogic.isHardwareWateringZone(snapshot, zone.slug)
                            val isZoneSoaking = isDeviceOnline && isPhoneOnline &&
                                status.isCropSoaking(zone.slug, IotDomainLogic.estimatedServerNowMs(nowMs))
                            val isZoneStarting = isDeviceOnline && !isZoneWatering && !isZoneSoaking && uiState.pendingWaterCrop == zone.slug &&
                                uiState.pendingCommandPhase != PendingCommandPhase.EXECUTING
                            val zoneCommandPhase = if (uiState.pendingWaterCrop == zone.slug) {
                                uiState.pendingCommandPhase
                            } else {
                                PendingCommandPhase.IDLE
                            }

                            val zonePhoto = snapshot.cropPhotos[zone.slug]
                            val isZonePhotoBusy = uiState.uploadingPhotoCropSlug == zone.slug

                            ProCropZoneCard(
                                zone = zone,
                                cropConfig = cropCfg,
                                cropPhoto = zonePhoto,
                                canManagePhoto = canManageCropPhotos,
                                isPhotoBusy = isZonePhotoBusy,
                                onPhotoClick = {
                                    if (zonePhoto != null && zonePhoto.url.isNotBlank()) {
                                        previewPhotoZone = zone
                                    } else if (canManageCropPhotos) {
                                        launchCropPhotoPicker(zone.slug)
                                    }
                                },
                                isDeviceOnline = isDeviceOnline && isPhoneOnline,
                                isAutoIrrigation = isAutoIrrigation,
                                isWateringThisZone = isZoneWatering,
                                isSoakingThisZone = isZoneSoaking,
                                soakEndsAtMs = status.cropSoakEndsAtMs(zone.slug),
                                isStartingThisZone = isZoneStarting,
                                pendingCommandPhase = zoneCommandPhase,
                                selectedPulseSec = uiState.selectedPulseSecByCrop[zone.slug] ?: 4,
                                lockReason = effectiveLockReason,
                                canControl = role.canControl,
                                isBusy = uiState.isSubmittingAction,
                                onSelectPulseSec = { sec -> onSelectPulseSec(zone.slug, sec) },
                                onWaterClick = { onManualWater(zone.slug) },
                                onStopClick = onEmergencyStop
                            )
                        }
                    }
                }
            }

            // Reservoir and Rain Guard
            item(key = "tank_weather_section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DashboardSectionHeading(
                        title = "Reservoir & Weather",
                        status = when {
                            !isDeviceOnline -> "Offline"
                            !isPhoneOnline -> "No Internet"
                            isOutdoor -> "Outdoor"
                            else -> "Indoor"
                        }
                    )

                    ReservoirWeatherCards(
                        snapshot = snapshot,
                        isDeviceOnline = isDeviceOnline,
                        isPhoneOnline = isPhoneOnline,
                        nowMs = IotDomainLogic.estimatedServerNowMs(nowMs),
                        isOwner = IotDomainLogic.canRequestDeviceLocationPermission(role),
                        isRefreshing = uiState.isRefreshingWeather,
                        onRefreshWeather = onRefreshWeather
                    )
                }
            }

            // 8. 7-Day Historical Monitoring & Irrigation Records Entry Card
            item(key = "history_records_entry") {
                HistoryRecordsEntryCard(
                    onClick = { onOpenSubPage(MyPlantsSubPage.HISTORY_MONITORING) }
                )
            }
        }

        val activePreviewZone = previewPhotoZone
        if (activePreviewZone != null) {
            val activePhoto = snapshot.cropPhotos[activePreviewZone.slug]
            if (activePhoto != null && activePhoto.url.isNotBlank()) {
                CropZonePhotoPreviewDialog(
                    cropName = activePreviewZone.displayName,
                    cropPhoto = activePhoto,
                    canManagePhoto = canManageCropPhotos,
                    onChangePhoto = {
                        previewPhotoZone = null
                        launchCropPhotoPicker(activePreviewZone.slug)
                    },
                    onRemovePhoto = {
                        val slug = activePreviewZone.slug
                        previewPhotoZone = null
                        onDeleteCropPhoto(slug)
                    },
                    onDismiss = { previewPhotoZone = null }
                )
            } else {
                previewPhotoZone = null
            }
        }
    }
}

// ─── 1. Minimal Editorial Top App Bar ────────────────────────────────────────

@Composable
private fun DashboardTopBar(
    hasCriticalAlert: Boolean,
    isDeviceOnline: Boolean,
    onShareClick: () -> Unit,
    onLogClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onAddBoxClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Text(
                text = "My Plants",
                fontFamily = HomeInterFont,
                fontSize = 25.sp, lineHeight = 34.sp,
                fontWeight = FontWeight.Bold,
                color = HomeColors.TextPrimary,
                letterSpacing = (-0.4).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (isDeviceOnline) HomeColors.EmeraldAccent else HomeColors.TextMuted)
                )
                Text(
                    text = "SMART IOT GARDEN",
                    fontFamily = HomeInterFont,
                    fontSize = 10.5.sp, lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    color = HomeColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            TopBarActionButton(
                icon = Icons.Filled.Add,
                contentDescription = "Pair New Box",
                onClick = onAddBoxClick
            )
            TopBarActionButton(
                icon = Icons.Filled.Share,
                contentDescription = "Share My Plant",
                onClick = onShareClick
            )
            Box {
                TopBarActionButton(
                    icon = Icons.Filled.Notifications,
                    contentDescription = "Device Alerts",
                    onClick = onLogClick
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 7.dp, end = 7.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                hasCriticalAlert -> HomeColors.AlertRed
                                isDeviceOnline -> HomeColors.SuccessGreen
                                else -> HomeColors.TextMuted
                            }
                        )
                )
            }
            TopBarActionButton(
                icon = Icons.Filled.Tune,
                contentDescription = "Settings",
                onClick = onSettingsClick
            )
        }
    }
}

@Composable
private fun TopBarActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        color = HomeColors.SurfaceWhite,
        shape = RoundedCornerShape(13.dp),
        border = BorderStroke(1.dp, HomeColors.SoftMintStrong),
        shadowElevation = 1.dp,
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(13.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = HomeColors.ForestPrimary,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

// ─── 2. Botanical Hero Card (Matching Uploaded Reference Image) ──────────────

@Composable
private fun BotanicalHeroCard(
    snapshot: LiveDeviceSnapshot,
    role: DeviceRole,
    isDeviceOnline: Boolean,
    isPhoneOnline: Boolean = true,
    nowMs: Long,
    isOutdoor: Boolean,
    isAutoIrrigation: Boolean,
    isSyncing: Boolean,
    onResyncClick: () -> Unit,
    onLocationRefreshClick: () -> Unit
) {
    BotanicalSummaryCard(snapshot, isDeviceOnline && isPhoneOnline && !snapshot.isFromLocalCache,
        true, nowMs, isSyncing, onAction = onResyncClick, onRefresh = onLocationRefreshClick)
}

@Composable
private fun HeroClimateDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(32.dp)
            .background(Color.White.copy(alpha = 0.22f))
    )
}

@Composable
private fun HeroClimateCell(
    icon: ImageVector,
    label: String,
    value: String,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            fontFamily = HomeInterFont,
            fontSize = 12.5.sp, lineHeight = 17.sp,
            color = Color.White.copy(alpha = 0.88f),
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = dotColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = value,
                fontFamily = HomeInterFont,
                fontSize = 16.5.sp, lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

// ─── 3. Side-by-Side 2-Column Horizontal Smart Control Cards (Matching Image) ─

@Composable
private fun SmartControlTilesRow(
    isAutoIrrigation: Boolean,
    isOutdoor: Boolean,
    canControl: Boolean,
    onToggleAutoIrrigation: () -> Unit,
    onToggleOutdoor: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SmartModeHorizontalTile(
            valueTitle = if (isAutoIrrigation) "Automatic Care" else "Manual Watering",
            subtitle = if (isAutoIrrigation) "Auto by soil level" else "Tap any crop to water",
            icon = if (isAutoIrrigation) Icons.Filled.AutoAwesome else Icons.Filled.WaterDrop,
            isTintedCard = true,
            enabled = canControl,
            onClick = onToggleAutoIrrigation,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        )

        SmartModeHorizontalTile(
            valueTitle = if (isOutdoor) "Outdoor Mode" else "Indoor Mode",
            subtitle = if (isOutdoor) "Uses rain sensor" else "Rain protection off",
            icon = if (isOutdoor) Icons.Filled.WbSunny else Icons.Filled.Home,
            isTintedCard = false,
            enabled = canControl,
            onClick = onToggleOutdoor,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        )
    }
}

@Composable
private fun SmartModeHorizontalTile(
    valueTitle: String,
    subtitle: String,
    icon: ImageVector,
    isTintedCard: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(color = if (isTintedCard) HomeColors.TintedCardBg else HomeColors.SurfaceWhite,
        shape = RoundedCornerShape(16.dp), border = BorderStroke(0.7.dp, if (isTintedCard) HomeColors.TintedCardBorder else BotanicalStyle.Border),
        modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled, onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            BotanicalIconTile(icon, Modifier.size(34.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(valueTitle, fontFamily = HomeInterFont, fontSize = 13.sp, lineHeight = 18.sp,
                    fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink)
                Text(subtitle, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp, color = BotanicalStyle.Muted)
            }
            Icon(Icons.Filled.ChevronRight, null, Modifier.size(16.dp), tint = BotanicalStyle.Ink)
        }
    }
}

// ─── 4. Priority Live Banners (Emergency / Active Watering / Weather) ────────

@Composable
private fun EmergencyLockoutCard(
    abortReason: String,
    canControl: Boolean,
    onClearFault: () -> Unit,
    onMuteBuzzer: () -> Unit
) {
    Surface(
        color = HomeColors.AlertBg,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.5.dp, HomeColors.AlertRed),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(HomeColors.AlertRed.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.PowerSettingsNew,
                        contentDescription = null,
                        tint = HomeColors.AlertRed,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "System Locked — Outputs OFF",
                        fontFamily = HomeInterFont,
                        fontSize = 15.sp, lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = HomeColors.AlertRed
                    )
                    Text(
                        text = abortReason,
                        fontFamily = HomeInterFont,
                        fontSize = 13.sp, lineHeight = 18.sp,
                        color = HomeColors.TextSecondary
                    )
                }
            }
            if (canControl) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onClearFault,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HomeColors.AlertRed,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Clear Lock",
                            fontFamily = HomeInterFont,
                            fontSize = 13.sp, lineHeight = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                    OutlinedButton(
                        onClick = onMuteBuzzer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, HomeColors.AlertRed),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.VolumeOff,
                            null,
                            tint = HomeColors.AlertRed,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Mute Buzzer", fontFamily = HomeInterFont, fontSize = 13.sp, lineHeight = 18.sp, color = HomeColors.AlertRed)
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineStatusBanner(
    bg: Color,
    accent: Color,
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = HomeInterFont,
                    fontSize = 14.sp, lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = HomeColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontFamily = HomeInterFont,
                    fontSize = 12.5.sp,
                    color = HomeColors.TextSecondary,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

// Crop zone card

@Composable
internal fun ProCropZoneCard(
    zone: SoilZoneTelemetry,
    cropConfig: CropZoneConfig,
    cropPhoto: CropZonePhoto?,
    canManagePhoto: Boolean,
    isPhotoBusy: Boolean,
    onPhotoClick: () -> Unit,
    isDeviceOnline: Boolean,
    isAutoIrrigation: Boolean,
    isWateringThisZone: Boolean,
    isSoakingThisZone: Boolean,
    isStartingThisZone: Boolean,
    pendingCommandPhase: PendingCommandPhase = PendingCommandPhase.IDLE,
    selectedPulseSec: Int,
    lockReason: String?,
    canControl: Boolean,
    isBusy: Boolean,
    onSelectPulseSec: (Int) -> Unit,
    onWaterClick: () -> Unit,
    onStopClick: () -> Unit,
    soakEndsAtMs: Long? = null
) {
    val moisture = zone.pct?.takeIf { isDeviceOnline && zone.valid && it in 0f..100f }
    val progress by animateFloatAsState(
        targetValue = (moisture ?: 0f) / 100f,
        label = "soil_moisture_${zone.slug}"
    )
    val commandInProgress = isStartingThisZone || isWateringThisZone
    val commandLabel = when {
        isWateringThisZone || pendingCommandPhase == PendingCommandPhase.EXECUTING -> "Watering"
        pendingCommandPhase == PendingCommandPhase.SUBMITTING -> "Sending"
        pendingCommandPhase == PendingCommandPhase.SENT_WAITING_ACK -> "Connecting"
        else -> "Starting"
    }
    val (zoneStatus, statusColor) = when {
        !isDeviceOnline -> null to HomeColors.NavInactive
        commandInProgress -> commandLabel to HomeColors.WaterBlue
        !cropConfig.enabled -> "Disabled" to HomeColors.NavInactive
        moisture == null -> null to HomeColors.NavInactive
        zone.needsWater -> "Needs water" to HomeColors.WarningAmber
        else -> "Optimal" to dashboardGreen
    }
    val canStart = isDeviceOnline && lockReason == null && !isBusy && !commandInProgress && !isSoakingThisZone
    val colors = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale

    Surface(
        color = colors.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (commandInProgress && isDeviceOnline) HomeColors.WaterBlue else colors.onSurface.copy(alpha = 0.14f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        BoxWithConstraints(Modifier.padding(14.dp)) {
            val sideBySide = maxWidth >= 264.dp * fontScale
            val inlineControls = maxWidth >= 282.dp * fontScale
            val plant: @Composable (Modifier) -> Unit = { modifier ->
                Row(
                    modifier = modifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                            .clickable(
                                enabled = !isPhotoBusy && (cropPhoto != null || canManagePhoto),
                                onClick = onPhotoClick
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        BotanicalCropPhoto(zone.slug, cropPhoto?.url, Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)))
                        if (isPhotoBusy) {
                            CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            zone.displayName,
                            fontFamily = HomeInterFont,
                            fontSize = 16.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface
                        )
                        if (isDeviceOnline && isSoakingThisZone && !commandInProgress) {
                            CropSoakingStatus(soakEndsAtMs)
                        } else if (zoneStatus != null) {
                            DashboardStatusLine(zoneStatus, statusColor)
                        }
                    }
                }
            }
            val reading: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, horizontalAlignment = if (sideBySide) Alignment.End else Alignment.Start) {
                    val value = when {
                        !isDeviceOnline -> "Offline"
                        moisture == null -> "Unavailable"
                        else -> sensorPercentageText(moisture, available = true)
                    }
                    val valueSize = when {
                        moisture == null -> 16.sp
                        sideBySide -> 32.sp
                        else -> 28.sp
                    }
                    Text(
                        value,
                        style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                        fontFamily = HomeInterFont,
                        fontSize = valueSize,
                        lineHeight = valueSize * 1.2f,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface
                    )
                    Text("Soil moisture", fontFamily = HomeInterFont, fontSize = 12.sp,
                        lineHeight = 16.sp, color = colors.onSurfaceVariant)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (sideBySide) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        plant(Modifier.weight(3f))
                        reading(Modifier.weight(2f))
                    }
                } else {
                    plant(Modifier.fillMaxWidth())
                    reading(Modifier.fillMaxWidth())
                }

                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (moisture != null) {
                        Box(
                            Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                                .background(colors.onSurface.copy(alpha = 0.12f))
                        ) {
                            Box(
                                Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight()
                                    .background(if (zone.needsWater) HomeColors.WarningAmber else dashboardGreen)
                            )
                        }
                    }
                    val startTarget = cropConfig.startPct.toInt()
                    val stopTarget = cropConfig.stopPct.toInt()
                    Text(
                        if (isAutoIrrigation) "Auto watering · Start ≤$startTarget% · Stop $stopTarget%"
                        else "Target $startTarget–$stopTarget%",
                        fontFamily = HomeInterFont,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.onSurfaceVariant
                    )
                }

                if (canControl) {
                    HorizontalDivider(color = colors.onSurface.copy(alpha = 0.12f))
                    val water: @Composable (Modifier) -> Unit = { modifier ->
                        Button(
                            onClick = onWaterClick,
                            enabled = canStart,
                            modifier = modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HomeColors.ForestPrimary,
                                contentColor = Color.White,
                                disabledContainerColor = colors.onSurface.copy(alpha = 0.08f),
                                disabledContentColor = colors.onSurfaceVariant
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text("Water ${zone.displayName}", fontFamily = HomeInterFont, fontSize = 14.sp,
                                lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (isAutoIrrigation) {
                        water(Modifier.fillMaxWidth())
                    } else {
                        val durations: @Composable (Modifier) -> Unit = { modifier ->
                            CropPulseOptions(
                                selectedSeconds = selectedPulseSec,
                                enabled = !commandInProgress && !isSoakingThisZone,
                                onSelect = onSelectPulseSec,
                                modifier = modifier
                            )
                        }
                        if (inlineControls) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                durations(Modifier.width(148.dp * fontScale.coerceAtLeast(1f)))
                                water(Modifier.weight(1f))
                            }
                        } else {
                            durations(Modifier.fillMaxWidth())
                            water(Modifier.fillMaxWidth())
                        }
                    }

                    if (commandInProgress) {
                        // Keep Stop separate from Start so a second tap on Start cannot stop the pump.
                        Button(
                            onClick = onStopClick,
                            enabled = isDeviceOnline,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HomeColors.AlertRed,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Filled.PowerSettingsNew, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Stop watering now", fontFamily = HomeInterFont, fontSize = 14.sp,
                                lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else if (lockReason != null && isDeviceOnline && !isSoakingThisZone) {
                        Text(lockReason, fontFamily = HomeInterFont, fontSize = 13.sp,
                            lineHeight = 18.sp, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun CropSoakingStatus(endsAtMs: Long?) {
    if (endsAtMs == null) {
        DashboardStatusLine("Soaking", dashboardGreen)
        return
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var seconds by remember(endsAtMs) {
        mutableLongStateOf(((endsAtMs - IotDomainLogic.estimatedServerNowMs()).coerceAtLeast(0L) + 999) / 1000)
    }
    LaunchedEffect(endsAtMs, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val remainingMs = endsAtMs - IotDomainLogic.estimatedServerNowMs()
                seconds = (remainingMs.coerceAtLeast(0L) + 999) / 1000
                if (remainingMs <= 0L) break
                delay((remainingMs - 1) % 1000 + 1)
            }
        }
    }
    DashboardStatusLine("Soaking", dashboardGreen)
    if (seconds > 0L) {
        Text(
            String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60),
            fontFamily = HomeInterFont,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 13.dp)
        )
    }
}

@Composable
private fun CropPulseOptions(
    selectedSeconds: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.selectableGroup().clip(RoundedCornerShape(10.dp))
            .background(colors.onSurface.copy(alpha = 0.05f)),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        listOf(4, 8, 12).forEach { seconds ->
            val selected = selectedSeconds == seconds
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (selected) colors.primaryContainer else Color.Transparent)
                    .selectable(
                        selected = selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(seconds) }
                    )
                    .padding(horizontal = 2.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "${seconds}s",
                    fontFamily = HomeInterFont,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
                )
            }
        }
    }
}

private val dashboardGreen: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        MaterialTheme.colorScheme.secondary
    } else {
        BotanicalStyle.Green
    }

@Composable
private fun DashboardStatusLine(text: String, indicatorColor: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(indicatorColor))
        Text(text, fontFamily = HomeInterFont, fontSize = 13.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun CropZonePhotoPreviewDialog(
    cropName: String,
    cropPhoto: CropZonePhoto,
    canManagePhoto: Boolean,
    onChangePhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = HomeColors.SurfaceWhite,
            border = BorderStroke(1.dp, HomeColors.CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "$cropName Photo",
                            fontFamily = HomeInterFont,
                            fontSize = 17.sp, lineHeight = 23.sp,
                            fontWeight = FontWeight.Bold,
                            color = HomeColors.TextPrimary
                        )
                        if (cropPhoto.updatedByName.isNotBlank()) {
                            Text(
                                text = "Updated by ${cropPhoto.updatedByName}",
                                fontFamily = HomeInterFont,
                                fontSize = 13.sp, lineHeight = 18.sp,
                                color = HomeColors.TextSecondary
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close",
                            tint = HomeColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(cropPhoto.url)
                        .crossfade(true)
                        .build(),
                    contentDescription = "$cropName plant photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, HomeColors.CardBorder, RoundedCornerShape(18.dp))
                )

                if (canManagePhoto) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRemovePhoto,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, HomeColors.AlertRed.copy(alpha = 0.35f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = HomeColors.AlertRed),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Remove",
                                fontFamily = HomeInterFont,
                                fontSize = 14.sp, lineHeight = 19.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Button(
                            onClick = onChangePhoto,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HomeColors.ForestPrimary,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1.25f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PhotoCamera,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Change Photo",
                                fontFamily = HomeInterFont,
                                fontSize = 14.sp, lineHeight = 19.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Cards stack before live labels or scaled text can squeeze each other out. */
@Composable
internal fun ReservoirWeatherCards(
    snapshot: LiveDeviceSnapshot,
    isDeviceOnline: Boolean,
    isOwner: Boolean,
    isRefreshing: Boolean,
    onRefreshWeather: () -> Unit,
    modifier: Modifier = Modifier,
    isPhoneOnline: Boolean = true,
    nowMs: Long = IotDomainLogic.estimatedServerNowMs()
) {
    val tank: @Composable (Modifier) -> Unit = { modifier ->
        ReservoirBentoCard(snapshot.telemetry, snapshot.status, snapshot.config,
            isDeviceOnline && isPhoneOnline, modifier)
    }
    val rain: @Composable (Modifier) -> Unit = { modifier ->
        RainGuardCard(snapshot, isDeviceOnline, isPhoneOnline, isOwner, isRefreshing, nowMs,
            onRefreshWeather, modifier)
    }
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth < 450.dp * fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tank(Modifier.fillMaxWidth())
                rain(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                tank(Modifier.weight(2f))
                rain(Modifier.weight(3f))
            }
        }
    }
}

@Composable
private fun ReservoirBentoCard(
    telemetry: DeviceTelemetry,
    status: DeviceStatus,
    config: com.example.smartplantcare.iot.DeviceConfig,
    isDeviceOnline: Boolean,
    modifier: Modifier = Modifier
) {
    val valid = isDeviceOnline && telemetry.reservoirValid && telemetry.reservoirPct != null &&
        telemetry.reservoirPct.isFinite() && telemetry.reservoirPct in 0f..100f
    val fillPct = if (valid) ((telemetry.reservoirPct ?: 0f) / 100f).coerceIn(0f, 1f) else 0f
    val animatedFill by animateFloatAsState(
        targetValue = fillPct,
        animationSpec = tween(700, easing = FastOutSlowInEasing),
        label = "tank_fill"
    )
    val resSysState = IotDomainLogic.resolvedReservoirSystemState(status, telemetry, config)

    val (statusLabel, badgeBg, badgeFg, liquidColor) = if (!isDeviceOnline) {
        Quad("Offline", HomeColors.PlaceholderBg, HomeColors.TextSecondary, HomeColors.NavInactive)
    } else if (!valid) {
        Quad("Sensor unavailable", HomeColors.AlertBg, HomeColors.AlertRed, HomeColors.AlertRed)
    } else {
        when (resSysState) {
            "NORMAL" -> Quad("Water Available", HomeColors.SuccessBg, HomeColors.SuccessGreen, Color(0xFF0284C7))
            "REFILL_CONFIRMED" -> Quad("Reservoir Refilled", HomeColors.SuccessBg, HomeColors.SuccessGreen, Color(0xFF0284C7))
            "LOW_WATER" -> Quad("Low Water Level", HomeColors.WarningBg, HomeColors.WarningAmber, HomeColors.WarningAmber)
            "WAITING_FOR_REFILL" -> Quad("Waiting for Refill", HomeColors.AlertBg, HomeColors.AlertRed, HomeColors.AlertRed)
            "EMPTY" -> Quad("Reservoir Empty", HomeColors.AlertBg, HomeColors.AlertRed, HomeColors.AlertRed)
            else -> Quad("Sensor Unavailable", HomeColors.AlertBg, HomeColors.AlertRed, HomeColors.AlertRed)
        }
    }


    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)),
        shadowElevation = 1.dp, modifier = modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotanicalIconTile(Icons.Outlined.WaterDrop, Modifier.size(30.dp))
                Text("Water Tank", fontFamily = HomeInterFont, fontSize = 15.sp, lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            }
            Text(sensorPercentageText(telemetry.reservoirPct, valid), fontFamily = HomeInterFont,
                fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))) {
                Box(Modifier.fillMaxWidth(animatedFill).fillMaxHeight().background(liquidColor))
            }
            Surface(color = badgeBg, shape = RoundedCornerShape(9.dp), modifier = Modifier.fillMaxWidth()) {
                Text(statusLabel, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold, color = badgeFg,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
            }
            Text(when {
                !isDeviceOnline -> "Waiting for live data"
                !valid -> "Check tank sensor"
                resSysState == "EMPTY" -> "Refill needed"
                resSysState == "WAITING_FOR_REFILL" -> "Auto paused"
                resSysState == "LOW_WATER" -> "Refill soon"
                resSysState == "REFILL_CONFIRMED" -> "Water restored"
                else -> "Water level good"
            }, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun RainGuardCard(
    snapshot: LiveDeviceSnapshot,
    isDeviceOnline: Boolean,
    isPhoneOnline: Boolean,
    isOwner: Boolean,
    isRefreshing: Boolean,
    nowMs: Long,
    onRefreshWeather: () -> Unit,
    modifier: Modifier = Modifier
) {
    val status = snapshot.status
    val telemetry = snapshot.telemetry
    val config = snapshot.config
    val weather = snapshot.weather
    val hasLiveDevice = isDeviceOnline && isPhoneOnline
    val isOutdoor = if (hasLiveDevice) status.isOutdoor else config.mode.equals("OUTDOOR", ignoreCase = true)
    val integrationState = IotDomainLogic.resolvedRainIntegrationState(status, telemetry, weather, config)
    val isSuspended = status.rainSuspensionActive
    val wet = telemetry.rainRawWet || telemetry.rainWetConfirmed
    val forecastFresh = WeatherPolicy.isFresh(weather, nowMs)
    val forecastExpired = weather.rainProbabilityPct in 0..100 &&
        weather.fetchedAt > 1_700_000_000_000L && nowMs >= weather.fetchedAt &&
        (nowMs - weather.fetchedAt >= WeatherPolicy.MAX_AGE_MS ||
            weather.validUntil in (weather.fetchedAt + 1)..nowMs)
    val forecastStatus = when {
        !isPhoneOnline -> "Phone offline"
        isRefreshing -> "Refreshing forecast"
        forecastFresh -> null
        forecastExpired -> "Forecast outdated"
        hasLiveDevice && status.weatherUnavailableFault -> "Weather service unavailable"
        else -> "Forecast unavailable"
    }
    val location = snapshot.meta.locationName.ifBlank { weather.locationName }
    val (sensorStatus, sensorColor) = when {
        !hasLiveDevice -> "Offline" to HomeColors.NavInactive
        !telemetry.rainValid -> "Unavailable" to HomeColors.AlertRed
        wet -> "Wet" to HomeColors.WaterBlue
        else -> "Dry" to dashboardGreen
    }
    val (guardStatus, guardColor) = when {
        !isOutdoor -> "Inactive in Indoor mode" to HomeColors.NavInactive
        !hasLiveDevice -> "Protection status offline" to HomeColors.NavInactive
        isSuspended -> "Irrigation suspended" to HomeColors.WaterBlue
        else -> "Protection active" to dashboardGreen
    }
    val protectionDetail = when {
        !hasLiveDevice || !isOutdoor -> null
        isSuspended && status.rainRecoveryRemainingSec > 0 -> {
            val remaining = status.rainRecoveryRemainingSec
            String.format(Locale.US, "Dry recovery · %02d:%02d remaining", remaining / 60, remaining % 60)
        }
        isSuspended -> "Resumes after 5 continuous dry minutes."
        !telemetry.rainValid -> null
        !forecastFresh || integrationState == "OFFLINE_FALLBACK" ->
            if (wet) null else "Local automatic watering remains available while the sensor is dry."
        wet && integrationState == "SPLASH_WARNING" ->
            "Possible splash. Irrigation remains available."
        !wet && weather.rainProbabilityPct >= config.rainThresholdPct ->
            "High rain chance. Waiting for the sensor to detect rain."
        else -> null
    }
    val fontScale = LocalDensity.current.fontScale

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)),
        modifier = modifier
    ) {
        BoxWithConstraints(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            val showMetricsSideBySide = maxWidth >= 280.dp * fontScale
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Cloud, null, Modifier.size(20.dp), tint = dashboardGreen)
                    Text("Rain Guard", fontFamily = HomeInterFont, fontSize = 16.sp, lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    IconButton(onClick = onRefreshWeather, enabled = isPhoneOnline && !isRefreshing) {
                        if (isRefreshing) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = dashboardGreen, strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, "Refresh rain forecast", Modifier.size(22.dp))
                        }
                    }
                }
                val forecast: @Composable (Modifier) -> Unit = { forecastModifier ->
                    Column(forecastModifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val forecastLabel = if (weather.windowHours in 1..24) {
                            val hours = weather.windowHours
                            "Rain forecast · next $hours ${if (hours == 1) "hour" else "hours"}"
                        } else "Rain forecast"
                        Text(forecastLabel, fontFamily = HomeInterFont, fontSize = 13.sp,
                            lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (isPhoneOnline && forecastFresh) {
                            Text("${weather.rainProbabilityPct}%", fontFamily = HomeInterFont,
                                fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface)
                        }
                        if (forecastStatus != null) {
                            Text(forecastStatus, fontFamily = HomeInterFont, fontSize = 13.sp,
                                lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        }
                        if (location.isNotBlank() || (!forecastFresh && hasLiveDevice && !isRefreshing)) {
                            Text(
                                location.ifBlank { if (isOwner) "Refresh to set a location" else "Waiting for owner to set a location" },
                                fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 17.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                val sensor: @Composable (Modifier) -> Unit = { sensorModifier ->
                    Column(sensorModifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Rain sensor", fontFamily = HomeInterFont, fontSize = 13.sp,
                            lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        DashboardStatusLine(sensorStatus, sensorColor)
                    }
                }
                if (showMetricsSideBySide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        forecast(Modifier.weight(3f))
                        sensor(Modifier.weight(2f))
                    }
                } else {
                    forecast(Modifier.fillMaxWidth())
                    sensor(Modifier.fillMaxWidth())
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                DashboardStatusLine(guardStatus, guardColor)
                if (protectionDetail != null) {
                    Text(protectionDetail, fontFamily = HomeInterFont, fontSize = 13.sp,
                        lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

// ─── 7. 7-Day History & Irrigation Records Entry Card ───────────────────────

@Composable
private fun HistoryRecordsEntryCard(
    onClick: () -> Unit
) {
    Surface(
        color = HomeColors.SurfaceWhite,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(0.7.dp, BotanicalStyle.Border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(HomeColors.SoftMint),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ShowChart,
                    contentDescription = "7-Day History & Records",
                    tint = HomeColors.ForestPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "7-Day History & Records",
                        fontFamily = HomeInterFont,
                        fontSize = 15.5.sp, lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = HomeColors.TextPrimary,
                        maxLines = 2,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        color = HomeColors.SoftMint,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "PHT",
                            fontFamily = HomeInterFont,
                            fontSize = 12.sp, lineHeight = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = HomeColors.ForestPrimary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "By-hour & by-minute sensor graphs, offline gaps & watering logs",
                    fontFamily = HomeInterFont,
                    fontSize = 13.sp, lineHeight = 18.sp,
                    color = HomeColors.TextSecondary,
                    maxLines = 2
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = "Open 7-Day History",
                tint = HomeColors.ForestPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

// ─── Shared Helpers ──────────────────────────────────────────────────────────

@Composable
private fun DashboardSectionHeading(title: String, status: String) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val titleText: @Composable (Modifier) -> Unit = { modifier ->
            Text(title, modifier, fontFamily = HomeInterFont, fontSize = 18.sp,
                lineHeight = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
        val statusText: @Composable () -> Unit = {
            Text(status, fontFamily = HomeInterFont, fontSize = 13.sp,
                lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (maxWidth >= 290.dp * fontScale) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                titleText(Modifier.weight(1f))
                statusText()
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                titleText(Modifier.fillMaxWidth())
                statusText()
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private fun formatRelativeAge(timestampMs: Long, fallbackClientMs: Long, nowMs: Long): String {
    val effectiveMs = when {
        timestampMs >= 1_700_000_000_000L -> timestampMs
        fallbackClientMs >= 1_700_000_000_000L -> fallbackClientMs
        else -> return "Synced live"
    }
    val diffSec = ((nowMs - effectiveMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60 -> "Synced ${diffSec}s ago"
        diffSec < 3600 -> "Synced ${diffSec / 60}m ago"
        else -> "Last seen ${diffSec / 3600}h ago"
    }
}
