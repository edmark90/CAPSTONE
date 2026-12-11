package com.example.smartplantcare.ui.theme.screens.homescreen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.smartplantcare.iot.CropZoneConfig
import com.example.smartplantcare.iot.CropZonePhoto
import com.example.smartplantcare.iot.DeviceRole
import com.example.smartplantcare.iot.DeviceStatus
import com.example.smartplantcare.iot.DeviceTelemetry
import com.example.smartplantcare.iot.DeviceWeather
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
    val weather = snapshot.weather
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
    val rainIntState = IotDomainLogic.resolvedRainIntegrationState(status, telemetry, weather, config)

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

                // Rain & Weather Integration Banners (Scenarios A-E)
                if (isOutdoor) {
                    when (rainIntState) {
                        "RAIN_SUSPENDED" -> {
                            item(key = "banner_rain_pause") {
                                val remSec = status.rainRecoveryRemainingSec
                                val subText = if (remSec > 0) {
                                    val mins = remSec / 60
                                    val secs = remSec % 60
                                    String.format(
                                        Locale.US,
                                        "Dry recovery timer: %02d:%02d remaining before resuming.",
                                        mins,
                                        secs
                                    )
                                } else {
                                    "Rain confirmed (≥${config.rainThresholdPct}% & wet sensor). Resumes after 5 continuous dry minutes."
                                }
                                InlineStatusBanner(
                                    bg = HomeColors.WaterBg,
                                    accent = HomeColors.WaterBlue,
                                    icon = Icons.Filled.Cloud,
                                    title = "Rain Confirmed • Irrigation Paused",
                                    subtitle = subText
                                )
                            }
                        }
                        "OFFLINE_RAIN_SUSPENDED" -> {
                            item(key = "banner_rain_offline_pause") {
                                InlineStatusBanner(
                                    bg = HomeColors.WaterBg,
                                    accent = HomeColors.WaterBlue,
                                    icon = Icons.Filled.CloudOff,
                                    title = "Rain Sensor Wet (Offline) • Irrigation Paused",
                                    subtitle = "Forecast unavailable while rain sensor is wet. Paused conservatively until continuously dry for 5 minutes."
                                )
                            }
                        }
                        "SPLASH_WARNING" -> {
                            item(key = "banner_rain_splash") {
                                InlineStatusBanner(
                                    bg = HomeColors.WarningBg,
                                    accent = HomeColors.WarningAmber,
                                    icon = Icons.Filled.Warning,
                                    title = "Splash Detected (Low Rain Forecast)",
                                    subtitle = "Rain sensor is wet while forecast is below ${config.rainThresholdPct}%. Check for splashing; irrigation remains available."
                                )
                            }
                        }
                        "RAIN_MONITORING" -> {
                            item(key = "banner_weather_advisory") {
                                InlineStatusBanner(
                                    bg = HomeColors.WarningBg,
                                    accent = HomeColors.WarningAmber,
                                    icon = Icons.Filled.Cloud,
                                    title = "High Rain Chance (≥${config.rainThresholdPct}%) • Waiting Confirmation",
                                    subtitle = "Rain sensor is dry — automatic watering remains ready until physical wetness is confirmed."
                                )
                            }
                        }
                        "OFFLINE_FALLBACK" -> {
                            item(key = "banner_weather_fault") {
                                InlineStatusBanner(
                                    bg = HomeColors.WarningBg,
                                    accent = HomeColors.WarningAmber,
                                    icon = Icons.Filled.CloudOff,
                                    title = "Weather Offline • Local Auto Ready",
                                    subtitle = "Weather forecast unavailable. Safe local automatic watering continues while the rain sensor is dry."
                                )
                            }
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

            // 6. Crop Zones Section (Header + Sleek Horizontal Zone Cards matching image)
            item(key = "crops_section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionTitleRow(
                        title = "Crop Zones",
                        trailingIcon = if (isAutoIrrigation) Icons.Filled.AutoAwesome else Icons.Filled.TouchApp,
                        trailingLabel = when {
                            !isDeviceOnline -> "Offline"
                            !isPhoneOnline -> "No Internet"
                            isAutoIrrigation -> "Auto Active"
                            else -> "Manual Mode"
                        },
                        trailingIconTint = HomeColors.ForestPrimary,
                        trailingFg = HomeColors.TextPrimary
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
                            val isZoneSoaking = isDeviceOnline && status.isInSoakSettle && status.activeValve == zone.slug
                            val isZoneStarting = isDeviceOnline && !isZoneWatering && uiState.pendingWaterCrop == zone.slug &&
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

            // 7. Reservoir & Weather Section (Header + 2-Column Bento Grid matching image)
            item(key = "tank_weather_section") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionTitleRow(
                        title = "Reservoir & Weather",
                        trailingIcon = if (isOutdoor) Icons.Filled.WbSunny else Icons.Filled.Home,
                        trailingLabel = when {
                            !isDeviceOnline -> "Offline"
                            isOutdoor -> "Outdoor"
                            else -> "Indoor"
                        },
                        trailingIconTint = HomeColors.ForestPrimary,
                        trailingFg = HomeColors.TextPrimary
                    )

                    ReservoirWeatherCards(
                        snapshot = snapshot,
                        isDeviceOnline = isDeviceOnline,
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
            subtitle = if (isOutdoor) "Rain guard active" else "Rain sensor pause off",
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

// ─── 5. Pro Crop Zone Card (Professional 2-Tier Botanical Telemetry Card) ────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProCropZoneCard(
    zone: SoilZoneTelemetry,
    cropConfig: CropZoneConfig,
    cropPhoto: CropZonePhoto?,
    canManagePhoto: Boolean,
    isPhotoBusy: Boolean,
    onPhotoClick: () -> Unit,
    isDeviceOnline: Boolean,
    isCachedData: Boolean = false,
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
    onStopClick: () -> Unit
) {
    val validMoisture = isDeviceOnline && zone.valid && zone.pct != null
    val moistureFraction = if (validMoisture) ((zone.pct ?: 0f) / 100f).coerceIn(0f, 1f) else 0f
    val animatedSweep by animateFloatAsState(
        targetValue = moistureFraction,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "soil_ring_${zone.slug}"
    )

    val phaseBadgeLabel = when (pendingCommandPhase) {
        PendingCommandPhase.SUBMITTING -> "Sending"
        PendingCommandPhase.SENT_WAITING_ACK -> "Connecting"
        PendingCommandPhase.ACKNOWLEDGED -> "Starting"
        PendingCommandPhase.EXECUTING -> "Watering"
        PendingCommandPhase.IDLE -> "Starting"
    }
    val phaseButtonLabel = when (pendingCommandPhase) {
        PendingCommandPhase.SUBMITTING -> "Sending..."
        PendingCommandPhase.SENT_WAITING_ACK -> "Connecting..."
        PendingCommandPhase.ACKNOWLEDGED -> "Starting..."
        PendingCommandPhase.EXECUTING -> "Watering..."
        PendingCommandPhase.IDLE -> "Starting..."
    }

    val (statusLabel, badgeBg, badgeFg, accentColor) = when {
        !isDeviceOnline -> Quad("Offline", HomeColors.PlaceholderBg, HomeColors.TextSecondary, HomeColors.NavInactive)
        isWateringThisZone -> Quad("Watering", HomeColors.WaterBg, HomeColors.WaterBlue, HomeColors.WaterBlue)
        isStartingThisZone -> Quad(phaseBadgeLabel, HomeColors.WaterBg, HomeColors.WaterBlue, HomeColors.WaterBlue)
        isSoakingThisZone -> Quad("Soaking", HomeColors.SoftMint, HomeColors.ForestPrimary, HomeColors.EmeraldAccent)
        !cropConfig.enabled -> Quad("Disabled", HomeColors.PlaceholderBg, HomeColors.TextMuted, HomeColors.TextMuted)
        !zone.valid -> Quad("Sensor issue", Color(0xFFFEE2E2), HomeColors.AlertRed, HomeColors.AlertRed)
        zone.needsWater -> Quad("Needs Water", HomeColors.WarningBg, HomeColors.WarningAmber, HomeColors.WarningAmber)
        else -> Quad("Optimal", HomeColors.SuccessBg, HomeColors.SuccessGreen, HomeColors.EmeraldAccent)
    }

    val cardBg by animateColorAsState(
        targetValue = if (isWateringThisZone) HomeColors.WaterBg else HomeColors.SurfaceWhite,
        animationSpec = tween(300),
        label = "crop_bg_${zone.slug}"
    )

    val canTapWater = lockReason == null && !isBusy && !isStartingThisZone && !isWateringThisZone && !isSoakingThisZone
    val context = LocalContext.current

    val compactActions = LocalConfiguration.current.screenWidthDp < 420 || LocalDensity.current.fontScale > 1.2f
    val waterAction: @Composable () -> Unit = {
                    val stopping = isWateringThisZone || isStartingThisZone
                    Surface(color = if (stopping) HomeColors.AlertBg else BotanicalStyle.Mint, shape = CircleShape,
                        modifier = Modifier.clip(CircleShape).clickable(enabled = if (stopping) isDeviceOnline else canTapWater,
                            onClick = if (stopping) onStopClick else onWaterClick)) {
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(if (stopping) Icons.Filled.PowerSettingsNew else Icons.Filled.WaterDrop, null,
                                Modifier.size(15.dp), tint = if (stopping) HomeColors.AlertRed else BotanicalStyle.Green)
                            Text(if (stopping) "Stop" else if (isSoakingThisZone) "Soaking" else "Water ${zone.displayName}",
                                fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
                                color = if (stopping) HomeColors.AlertRed else BotanicalStyle.Green)
                        }
                    }
    }
    Surface(
        color = cardBg,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            width = if (isWateringThisZone || isStartingThisZone) 1.5.dp else 1.dp,
            color = if (isWateringThisZone || isStartingThisZone) HomeColors.WaterBlue else HomeColors.CardBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(13.dp))
                    .clickable(enabled = !isPhotoBusy && (cropPhoto != null || canManagePhoto), onClick = onPhotoClick)) {
                    BotanicalCropPhoto(zone.slug, cropPhoto?.url, Modifier.fillMaxSize())
                    if (isPhotoBusy) CircularProgressIndicator(Modifier.align(Alignment.Center).size(20.dp), color = Color.White, strokeWidth = 2.dp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(zone.displayName, fontFamily = HomeInterFont, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink)
                        Surface(color = if (!isDeviceOnline) BotanicalStyle.Track else badgeBg, shape = CircleShape) {
                            Text(statusLabel, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
                                color = badgeFg, modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp))
                        }
                    }
                    Text(if (isAutoIrrigation) "Auto dry ≤${cropConfig.startPct.toInt()}% → stop ${cropConfig.stopPct.toInt()}%"
                        else "Target ${cropConfig.startPct.toInt()}–${cropConfig.stopPct.toInt()}% moisture",
                        fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp, color = BotanicalStyle.Muted)
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(BotanicalStyle.Track)) {
                        Box(Modifier.fillMaxWidth(if (validMoisture) animatedSweep.coerceIn(0.01f, 1f) else cropConfig.startPct / 100f)
                            .fillMaxHeight().clip(CircleShape).background(BotanicalStyle.Green))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (validMoisture) "Soil Moisture: ${zone.pct?.toInt()}%" else "Soil Moisture: --",
                            fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp, color = BotanicalStyle.Muted)
                        Text("Target: ${cropConfig.startPct.toInt()}–${cropConfig.stopPct.toInt()}%",
                            fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp, color = BotanicalStyle.Muted)
                    }
                }
                if (canControl && isAutoIrrigation && !compactActions) {
                    waterAction()
                    Icon(Icons.Filled.ChevronRight, null, Modifier.size(14.dp), tint = BotanicalStyle.Muted)
                }
            }
            if (canControl && isAutoIrrigation && compactActions) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { waterAction() }
            }
            // ── Bottom Tier: Full-Size Watering Controls ──────────────────────────
            if (canControl && !isAutoIrrigation) {
                Spacer(modifier = Modifier.height(14.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(HomeColors.DividerLine)
                )

                Spacer(modifier = Modifier.height(12.dp))

                if (!isAutoIrrigation) {
                    // Manual Mode: Dedicated Start Watering button + separate immediate Stop button
                    // so accidental double-tapping Start can NEVER trigger Stop, while Stop is 0ms available!
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackControls = maxWidth < 310.dp
                        val startBtnBg = when {
                            isStartingThisZone || isWateringThisZone -> HomeColors.WaterBlue
                            else -> HomeColors.ForestPrimary
                        }

                        if (stackControls) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(42.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(BotanicalStyle.Background)
                                        .padding(3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    listOf(4, 8, 12).forEach { sec ->
                                        val chosen = selectedPulseSec == sec
                                        Surface(
                                            color = if (chosen) HomeColors.ForestPrimary else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(enabled = !isWateringThisZone && !isStartingThisZone) { onSelectPulseSec(sec) }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = "${sec}s",
                                                    fontFamily = HomeInterFont,
                                                    fontSize = 14.sp, lineHeight = 19.sp,
                                                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.SemiBold,
                                                    color = if (chosen) Color.White else HomeColors.TextSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                                Button(
                                    onClick = onWaterClick,
                                    enabled = canTapWater,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 44.dp),
                                    shape = RoundedCornerShape(13.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = startBtnBg,
                                        contentColor = Color.White,
                                        disabledContainerColor = if (isWateringThisZone || isStartingThisZone) HomeColors.WaterBg else if (isSoakingThisZone) HomeColors.SoftMint else HomeColors.PlaceholderBg,
                                        disabledContentColor = if (isWateringThisZone || isStartingThisZone) HomeColors.WaterBlue else if (isSoakingThisZone) HomeColors.ForestPrimary else HomeColors.TextSecondary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    if (isStartingThisZone || isWateringThisZone) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 2.dp,
                                            color = HomeColors.WaterBlue
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (isSoakingThisZone) Icons.Outlined.WaterDrop else Icons.Filled.WaterDrop,
                                            contentDescription = null,
                                            tint = if (canTapWater) Color.White else if (isSoakingThisZone) HomeColors.ForestPrimary else HomeColors.TextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = when {
                                            isWateringThisZone -> "Watering ${zone.displayName}..."
                                            isStartingThisZone -> phaseButtonLabel
                                            isSoakingThisZone -> "Soaking • Soil Absorbing"
                                            else -> "Water ${zone.displayName}"
                                        },
                                        fontFamily = HomeInterFont,
                                        fontSize = 14.sp, lineHeight = 19.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(BotanicalStyle.Background)
                                        .padding(3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    listOf(4, 8, 12).forEach { sec ->
                                        val chosen = selectedPulseSec == sec
                                        Surface(
                                            color = if (chosen) HomeColors.ForestPrimary else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(enabled = !isSoakingThisZone && !isWateringThisZone && !isStartingThisZone) { onSelectPulseSec(sec) }
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 10.dp)
                                            ) {
                                                Text(
                                                    text = "${sec}s",
                                                    fontFamily = HomeInterFont,
                                                    fontSize = 13.5.sp, lineHeight = 18.sp,
                                                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.SemiBold,
                                                    color = if (chosen) Color.White else HomeColors.TextSecondary
                                                )
                                            }
                                        }
                                    }
                                }

                                Button(
                                    onClick = onWaterClick,
                                    enabled = canTapWater,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 44.dp),
                                    shape = RoundedCornerShape(13.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = startBtnBg,
                                        contentColor = Color.White,
                                        disabledContainerColor = if (isWateringThisZone || isStartingThisZone) HomeColors.WaterBg else if (isSoakingThisZone) HomeColors.SoftMint else HomeColors.PlaceholderBg,
                                        disabledContentColor = if (isWateringThisZone || isStartingThisZone) HomeColors.WaterBlue else if (isSoakingThisZone) HomeColors.ForestPrimary else HomeColors.TextSecondary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                                ) {
                                    if (isStartingThisZone || isWateringThisZone) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 2.dp,
                                            color = HomeColors.WaterBlue
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (isSoakingThisZone) Icons.Outlined.WaterDrop else Icons.Filled.WaterDrop,
                                            contentDescription = null,
                                            tint = if (canTapWater) Color.White else if (isSoakingThisZone) HomeColors.ForestPrimary else HomeColors.TextSecondary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = when {
                                            isWateringThisZone -> "Watering..."
                                            isStartingThisZone -> phaseButtonLabel
                                            isSoakingThisZone -> "Soaking"
                                            else -> "Water ${zone.displayName}"
                                        },
                                        fontFamily = HomeInterFont,
                                        fontSize = 13.5.sp, lineHeight = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // Separate, dedicated Stop Watering button — 0ms immediately available whenever starting/watering!
                    if (isWateringThisZone || isStartingThisZone) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = onStopClick,
                            enabled = isDeviceOnline,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 42.dp),
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HomeColors.AlertRed,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PowerSettingsNew,
                                contentDescription = "Stop Watering",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Stop Watering Now",
                                fontFamily = HomeInterFont,
                                fontSize = 14.sp, lineHeight = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    } else if (lockReason != null && isDeviceOnline && !isSoakingThisZone) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = lockReason,
                            fontFamily = HomeInterFont,
                            fontSize = 13.sp, lineHeight = 18.sp,
                            color = HomeColors.AlertRed
                        )
                    } else if (isSoakingThisZone) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Soil is absorbing water — manual watering pauses briefly for ${zone.displayName}.",
                            fontFamily = HomeInterFont,
                            fontSize = 13.sp, lineHeight = 18.sp,
                            color = HomeColors.ForestMedium
                        )
                    }
                } else {
                    // Auto Mode: Status summary + separate dedicated Start Water & Stop buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = when {
                                isWateringThisZone -> "Actively watering ${zone.displayName}..."
                                isStartingThisZone -> "$phaseButtonLabel ${zone.displayName}"
                                isSoakingThisZone -> "Soaking • Soil absorbing water"
                                lockReason != null && isDeviceOnline -> lockReason
                                else -> "Automatic moisture care active"
                            },
                            fontFamily = HomeInterFont,
                            fontSize = 13.sp, lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = when {
                                isWateringThisZone || isStartingThisZone -> HomeColors.WaterBlue
                                isSoakingThisZone -> HomeColors.ForestPrimary
                                lockReason != null && isDeviceOnline -> HomeColors.AlertRed
                                else -> HomeColors.TextSecondary
                            },
                            maxLines = 2,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )

                        if (isWateringThisZone || isStartingThisZone) {
                            Button(
                                onClick = onStopClick,
                                enabled = isDeviceOnline,
                                modifier = Modifier.defaultMinSize(minHeight = 42.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = HomeColors.AlertRed,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PowerSettingsNew,
                                    contentDescription = "Stop Watering",
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Stop",
                                    fontFamily = HomeInterFont,
                                    fontSize = 13.5.sp, lineHeight = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        } else {
                            Button(
                                onClick = onWaterClick,
                                enabled = canTapWater,
                                modifier = Modifier.defaultMinSize(minHeight = 42.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = HomeColors.ForestPrimary,
                                    contentColor = Color.White,
                                    disabledContainerColor = if (isSoakingThisZone) HomeColors.SoftMint else HomeColors.PlaceholderBg,
                                    disabledContentColor = if (isSoakingThisZone) HomeColors.ForestPrimary else HomeColors.TextSecondary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isSoakingThisZone) Icons.Outlined.WaterDrop else Icons.Filled.WaterDrop,
                                    contentDescription = null,
                                    tint = if (canTapWater) Color.White else if (isSoakingThisZone) HomeColors.ForestPrimary else HomeColors.TextSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (isSoakingThisZone) "Soaking" else "Water ${zone.displayName}",
                                    fontFamily = HomeInterFont,
                                    fontSize = 13.5.sp, lineHeight = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canTapWater) Color.White else if (isSoakingThisZone) HomeColors.ForestPrimary else HomeColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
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

@Composable
private fun CircularMoistureRing(
    progress: Float,
    ringColor: Color,
    isPulsingWater: Boolean = false,
    valueText: String,
    ringSize: Dp = 56.dp
) {
    val ripple = if (isPulsingWater) {
        val infinite = rememberInfiniteTransition(label = "ring_ripple")
        val v by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "ring_ripple_v"
        )
        v
    } else {
        0f
    }

    Box(
        modifier = Modifier.size(ringSize),
        contentAlignment = Alignment.Center
    ) {
        val ringTrackColor = HomeColors.PlaceholderBg
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (isPulsingWater) {
                drawCircle(
                    color = HomeColors.WaterBlue.copy(alpha = (1f - ripple) * 0.24f),
                    radius = (size.minDimension / 2f) * (0.72f + 0.28f * ripple)
                )
            }
            val strokePx = 5.5.dp.toPx()
            val inset = strokePx / 2f
            val arcDim = size.minDimension - strokePx
            val topLeft = Offset(inset, inset)
            val arcSize = androidx.compose.ui.geometry.Size(arcDim, arcDim)

            drawArc(
                color = ringTrackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = strokePx,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            )
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = 360f * progress.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = strokePx,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )
            )
        }
        Text(
            text = valueText,
            fontFamily = HomeInterFont,
            fontSize = 14.sp, lineHeight = 19.sp,
            fontWeight = FontWeight.Bold,
            color = HomeColors.TextPrimary
        )
    }
}

// ─── 6. 2-Column Bento Cards: Water Tank & Rain Guard (Matching Image) ───────

/** Cards stack before live labels or scaled text can squeeze each other out. */
@Composable
internal fun ReservoirWeatherCards(
    snapshot: LiveDeviceSnapshot,
    isDeviceOnline: Boolean,
    isOwner: Boolean,
    isRefreshing: Boolean,
    onRefreshWeather: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tank: @Composable (Modifier) -> Unit = { cardModifier ->
        ReservoirBentoCard(snapshot.telemetry, snapshot.status, snapshot.config, isDeviceOnline, modifier = cardModifier)
    }
    val rain: @Composable (Modifier) -> Unit = { cardModifier ->
        WeatherRainBentoCard(snapshot.config.mode.equals("OUTDOOR", true), isOwner, isDeviceOnline,
            snapshot.status, snapshot.telemetry, snapshot.weather, snapshot.meta.locationName,
            snapshot.config.rainThresholdPct, isRefreshing, onRefreshWeather, cardModifier)
    }
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth < 340.dp || fontScale > 1.2f) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tank(Modifier.fillMaxWidth())
                rain(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                tank(Modifier.weight(1f).fillMaxHeight())
                rain(Modifier.weight(1f).fillMaxHeight())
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


    Surface(color = Color.White, shape = RoundedCornerShape(18.dp), border = BorderStroke(0.7.dp, BotanicalStyle.Border),
        shadowElevation = 1.dp, modifier = modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotanicalIconTile(Icons.Outlined.WaterDrop, Modifier.size(30.dp))
                Text("Water Tank", fontFamily = HomeInterFont, fontSize = 15.sp, lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink, modifier = Modifier.weight(1f))
            }
            Text(sensorPercentageText(telemetry.reservoirPct, valid), fontFamily = HomeInterFont,
                fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink, maxLines = 1)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(BotanicalStyle.Track)) {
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
            }, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 17.sp, color = BotanicalStyle.Muted)
        }
    }
}

@Composable
private fun WeatherRainBentoCard(
    isOutdoor: Boolean,
    isOwner: Boolean,
    isDeviceOnline: Boolean,
    status: DeviceStatus,
    telemetry: DeviceTelemetry,
    weather: DeviceWeather,
    fallbackLocationName: String,
    rainThresholdPct: Int,
    isRefreshing: Boolean,
    onRefreshWeather: () -> Unit,
    modifier: Modifier = Modifier
) {
    val validForecast = com.example.smartplantcare.iot.WeatherPolicy.isFresh(weather, IotDomainLogic.estimatedServerNowMs())
    val forecastHigh = validForecast && weather.rainProbabilityPct >= rainThresholdPct
    val displayLocation = if (!isDeviceOnline) {
        "--"
    } else {
        fallbackLocationName
            .ifBlank { weather.locationName }
            .ifBlank { if (isOwner) "Tap ↻ to set location" else "Waiting for Owner" }
    }

    val isSensorWet = telemetry.rainRawWet || telemetry.rainWetConfirmed
    val isAccidentalWet = isDeviceOnline && isSensorWet && !status.rainSuspensionActive &&
        (telemetry.rainAccidentalWet || !forecastHigh)
    val sensorDotColor = when {
        !isDeviceOnline -> HomeColors.TextMuted
        !telemetry.rainValid -> HomeColors.AlertRed
        status.rainSuspensionActive -> HomeColors.WaterBlue
        isAccidentalWet -> HomeColors.WarningAmber
        telemetry.rainWetConfirmed -> HomeColors.WaterBlue
        telemetry.rainRawWet -> HomeColors.WarningAmber
        else -> HomeColors.SuccessGreen
    }
    val sensorBgColor = when {
        !isDeviceOnline -> HomeColors.PageBg
        !telemetry.rainValid -> HomeColors.AlertBg
        status.rainSuspensionActive -> HomeColors.WaterBg
        isAccidentalWet -> HomeColors.WarningBg
        telemetry.rainWetConfirmed -> HomeColors.WaterBg
        telemetry.rainRawWet -> HomeColors.WarningBg
        else -> HomeColors.SoftMint
    }
    val sensorLabel = when {
        !isDeviceOnline -> "Sensor unavailable"
        !telemetry.rainValid -> "Sensor unavailable"
        status.rainSuspensionActive -> "Wet"
        isAccidentalWet -> "Splash detected"
        telemetry.rainWetConfirmed -> "Wet"
        telemetry.rainRawWet -> "Wet"
        else -> "Dry"
    }


    Surface(color = Color.White, shape = RoundedCornerShape(18.dp), border = BorderStroke(0.7.dp, BotanicalStyle.Border),
        shadowElevation = 1.dp, modifier = modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Rain Guard", fontFamily = HomeInterFont, fontSize = 15.sp, lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefreshWeather, enabled = !isRefreshing, modifier = Modifier.size(48.dp)) {
                    if (isRefreshing) CircularProgressIndicator(Modifier.size(18.dp), color = BotanicalStyle.Green, strokeWidth = 2.dp)
                    else Icon(Icons.Filled.Refresh, "Refresh Rain Forecast", Modifier.size(22.dp), tint = BotanicalStyle.Green)
                }
            }
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(Icons.Filled.LocationOn, null, Modifier.size(15.dp), tint = BotanicalStyle.Muted)
                Text(displayLocation, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 17.sp,
                    color = BotanicalStyle.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Text("Rain chance · next 3 hours", fontFamily = HomeInterFont, fontSize = 12.sp,
                lineHeight = 17.sp, color = BotanicalStyle.Muted)
            Text(sensorPercentageText(weather.rainProbabilityPct.toFloat(), validForecast),
                fontFamily = HomeInterFont, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold,
                color = BotanicalStyle.Ink, maxLines = 1)
            Surface(color = sensorBgColor, shape = RoundedCornerShape(9.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 9.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Rain sensor", fontFamily = HomeInterFont, fontSize = 11.sp, lineHeight = 15.sp, color = BotanicalStyle.Muted)
                    Text(sensorLabel, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 17.sp,
                        fontWeight = FontWeight.SemiBold, color = if (isDeviceOnline) sensorDotColor else BotanicalStyle.Muted)
                }
            }
            if (isDeviceOnline) Text(when {
                !isOutdoor -> "Paused in Indoor mode"
                status.rainSuspensionActive && status.rainRecoveryRemainingSec > 0 ->
                    String.format(Locale.US, "Dry wait %02d:%02d", status.rainRecoveryRemainingSec / 60, status.rainRecoveryRemainingSec % 60)
                status.rainSuspensionActive -> "Rain confirmed · Paused"
                !validForecast -> "Forecast unavailable · Local auto ready"
                isAccidentalWet -> "Splash detected · Watering ready"
                forecastHigh -> "High forecast · Monitoring"
                else -> "Active in Outdoor mode"
            }, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 17.sp, color = BotanicalStyle.Muted)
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
private fun SectionTitleRow(
    title: String,
    trailingIcon: ImageVector,
    trailingLabel: String,
    trailingIconTint: Color,
    trailingFg: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            modifier = Modifier
                .size(width = 4.dp, height = 22.dp)
                .clip(RoundedCornerShape(50))
                .background(Brush.verticalGradient(listOf(BotanicalStyle.Green, HomeColors.EmeraldAccent)))
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text = title,
            fontFamily = HomeInterFont,
            fontSize = 18.sp, lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            color = HomeColors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        val isOffline = trailingLabel.equals("Offline", ignoreCase = true)
        val isNoInternet = trailingLabel.equals("No Internet", ignoreCase = true)
        val statusTint = when {
            isOffline -> HomeColors.AlertRed
            isNoInternet -> HomeColors.WarningAmber
            else -> trailingIconTint
        }
        Surface(
            color = if (isOffline || isNoInternet) statusTint.copy(alpha = 0.08f) else HomeColors.SurfaceWhite,
            shape = RoundedCornerShape(50),
            border = BorderStroke(
                1.dp,
                if (isOffline || isNoInternet) statusTint.copy(alpha = 0.24f) else HomeColors.CardBorder
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = if (isOffline || isNoInternet) Icons.Filled.CloudOff else trailingIcon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = trailingLabel,
                    fontFamily = HomeInterFont,
                    fontSize = 12.5.sp, lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isOffline || isNoInternet) statusTint else trailingFg,
                    maxLines = 1
                )
                Icon(Icons.Filled.ChevronRight, null, Modifier.size(14.dp), tint = BotanicalStyle.Muted)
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
