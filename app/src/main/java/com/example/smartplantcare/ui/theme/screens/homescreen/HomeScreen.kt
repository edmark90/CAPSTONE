package com.example.smartplantcare.ui.theme.screens.homescreen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalFlorist
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.smartplantcare.R
import com.example.smartplantcare.data.TreatmentPlan
import com.example.smartplantcare.iot.CropZoneConfig
import com.example.smartplantcare.iot.DailyHistorySnapshot
import com.example.smartplantcare.iot.DeviceRole
import com.example.smartplantcare.iot.HistoryDateOption
import com.example.smartplantcare.iot.HistoryGranularity
import com.example.smartplantcare.iot.IotDomainLogic
import com.example.smartplantcare.iot.LiveDeviceSnapshot
import com.example.smartplantcare.iot.MyPlantsUiState
import com.example.smartplantcare.iot.PointInspectionStatus
import com.example.smartplantcare.iot.SoilZoneTelemetry
import com.example.smartplantcare.util.NetworkMonitor
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private enum class HomeTrendTab(
    val label: String,
    val unit: String,
    val lineColor: Color,
    val fillColor: Color,
    val pillColor: Color
) {
    TEMPERATURE(
        label = "Temperature",
        unit = "°C",
        lineColor = Color(0xFF16A34A),
        fillColor = Color(0xFF22C55E),
        pillColor = Color(0xFF145333)
    ),
    HUMIDITY(
        label = "Humidity",
        unit = "%",
        lineColor = Color(0xFF0284C7),
        fillColor = Color(0xFF38BDF8),
        pillColor = Color(0xFF075985)
    ),
    MOISTURE(
        label = "Soil Moisture",
        unit = "%",
        lineColor = Color(0xFF15803D),
        fillColor = Color(0xFF34D399),
        pillColor = Color(0xFF145333)
    ),
    LIGHT(
        label = "Light",
        unit = "%",
        lineColor = Color(0xFFD97706),
        fillColor = Color(0xFFFBBF24),
        pillColor = Color(0xFF92400E)
    ),
    RESERVOIR(
        label = "Water Tank",
        unit = "%",
        lineColor = Color(0xFF0369A1),
        fillColor = Color(0xFF38BDF8),
        pillColor = Color(0xFF0C4A6E)
    )
}

@Composable
fun HomeScreen(
    userName: String,
    userEmail: String,
    unreadCount: Int = 0,
    plans: List<TreatmentPlan> = emptyList(),
    myPlantsUiState: MyPlantsUiState? = null,
    onOpenMyPlants: () -> Unit = {},
    onOpenHistory: () -> Unit = onOpenMyPlants,
    onSelectHistoryDate: (String) -> Unit = {},
    onSelectGranularity: (HistoryGranularity) -> Unit = {},
    onSelectMinuteHour: (Int?) -> Unit = {},
    onSyncClick: () -> Unit = {},
    onClearSnackbar: () -> Unit = {},
    onNotificationClick: () -> Unit = {},
    onScanClick: () -> Unit = {},
    onIdentifyClick: () -> Unit = {},
    onDoctorClick: () -> Unit = {},
    onPlanClick: (String) -> Unit = {}
) {
    val greetingLabel = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            else -> "Good evening"
        }
    }
    val greetingName = userName.ifBlank { "Plant Lover" }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(myPlantsUiState?.snackbarMessage) {
        val msg = myPlantsUiState?.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onClearSnackbar()
        }
    }

    val snapshot = myPlantsUiState?.liveSnapshot
    val hasLinkedDevice = !myPlantsUiState?.activeDeviceId.isNullOrBlank() || snapshot != null
    val isCachedSnapshot = snapshot?.isFromLocalCache == true
    val activeRole = myPlantsUiState?.activeRole ?: DeviceRole.OWNER
    val isSyncing = myPlantsUiState?.isSyncingDevice == true

    // Freshness clock for accurate online / offline status
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(
        snapshot?.deviceId,
        snapshot?.receivedAtClientMs,
        snapshot?.status?.lastSeenAt,
        snapshot?.telemetry?.updatedAt
    ) {
        NetworkMonitor.refreshOnlineState()
        nowMs = System.currentTimeMillis()
        while (snapshot != null) {
            delay(2_000L)
            NetworkMonitor.refreshOnlineState()
            nowMs = System.currentTimeMillis()
        }
    }
    val isPhoneOnline by NetworkMonitor.isOnlineFlow.collectAsState()
    val phoneDisconnectedAtMs by NetworkMonitor.disconnectedAtMsFlow.collectAsState()
    val evalNowMs = if (!isPhoneOnline && phoneDisconnectedAtMs != null) {
        phoneDisconnectedAtMs!!
    } else {
        nowMs
    }
    val isDeviceOnline = snapshot != null && !isCachedSnapshot && IotDomainLogic.isDeviceOnlineFresh(
        status = snapshot.status,
        nowMs = evalNowMs,
        receivedAtClientMs = snapshot.receivedAtClientMs,
        telemetryUpdatedAt = snapshot.telemetry.updatedAt
    )

    // Saved plants for the Care Guides quick card
    val activePlans = plans

    // 7-day historical data (Philippine Time UTC+8)
    val historyWindow = myPlantsUiState?.historyDaysWindow
        ?: remember { IotDomainLogic.generateSevenDayWindowPht() }
    val todayKey = remember(historyWindow) {
        historyWindow.lastOrNull()?.dateKey ?: IotDomainLogic.formatPhDateKey(System.currentTimeMillis())
    }
    val selectedDateKey = myPlantsUiState?.selectedHistoryDateKey?.takeIf { key ->
        historyWindow.any { it.dateKey == key }
    } ?: todayKey
    val historyByDate = myPlantsUiState?.historyByDate.orEmpty()
    val selectedDaySnapshot = historyByDate[selectedDateKey]
    val todayHistorySnapshot = historyByDate[todayKey]
    val historyGranularity = myPlantsUiState?.historyGranularity ?: HistoryGranularity.BY_HOURS
    val selectedMinuteHourFilter = myPlantsUiState?.selectedMinuteHourFilter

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
                start = HomeDimens.ScreenHorizontalPadding,
                end = HomeDimens.ScreenHorizontalPadding,
                top = HomeDimens.ScreenTopPadding,
                bottom = HomeDimens.BottomBarClearance + 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            // 1. Clean Top Header
            item(key = "home_header") {
                HomeTopHeader(
                    greetingLabel = greetingLabel,
                    userName = greetingName,
                    unreadCount = unreadCount,
                    onNotificationClick = onNotificationClick
                )
            }

            // 2. Botanical Hero Card (Sync Button + Cached/Live Status + 2x2 Readable Climate Grid)
            item(key = "hero_botanical_card") {
                SmartPlantCareHeroCard(
                    snapshot = snapshot,
                    role = activeRole,
                    isConnected = hasLinkedDevice,
                    isCachedSnapshot = isCachedSnapshot,
                    isDeviceOnline = isDeviceOnline,
                    isPhoneOnline = isPhoneOnline,
                    isSyncing = isSyncing,
                    nowMs = evalNowMs,
                    onSyncClick = onSyncClick,
                    onOpenMyPlants = onOpenMyPlants
                )
            }

            // 3. Crop Zones (Shown ONLY when connected/linked to an ESP32 box)
            if (hasLinkedDevice && snapshot != null) {
                item(key = "crop_zones_section") {
                    HomeCropZonesSection(
                        snapshot = snapshot,
                        isConnected = true,
                        isDeviceOnline = isDeviceOnline && isPhoneOnline,
                        onManageZonesClick = onOpenMyPlants
                    )
                }
            }

            // 4. Live Sensor Trends (By Hours 12 AM–11 PM & By Minutes All Day / :00–:59)
            item(key = "live_sensor_trends") {
                LiveSensorTrendsCard(
                    snapshot = snapshot,
                    isConnected = snapshot != null,
                    isCachedSnapshot = isCachedSnapshot,
                    isDeviceOnline = isDeviceOnline && isPhoneOnline,
                    isPhoneOnline = isPhoneOnline,
                    nowMs = evalNowMs,
                    historyWindow = historyWindow,
                    selectedDateKey = selectedDateKey,
                    selectedDay = selectedDaySnapshot,
                    granularity = historyGranularity,
                    selectedMinuteHour = selectedMinuteHourFilter,
                    onSelectDate = onSelectHistoryDate,
                    onSelectGranularity = onSelectGranularity,
                    onSelectMinuteHour = onSelectMinuteHour,
                    onOpenFullHistory = if (snapshot != null) onOpenHistory else onOpenMyPlants
                )
            }

            // 5. Care Guides (Redesigned Full-Width Section — Irrigation Section Removed)
            item(key = "care_guides_section") {
                HomeCareGuidesSection(
                    savedPlants = activePlans,
                    onScanClick = onScanClick,
                    onPlanClick = onPlanClick,
                    onDoctorClick = onDoctorClick
                )
            }

            // 6. Plant AI Tools (Scan Leaf Health & Identify Species)
            item(key = "plant_ai_tools") {
                HomePlantAiToolsSection(
                    onScanClick = onScanClick,
                    onIdentifyClick = onIdentifyClick
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp)
                .padding(bottom = HomeDimens.BottomBarClearance)
        )
    }
}

// ─── 1. Top Header ───────────────────────────────────────────────────────────

@Composable
private fun HomeTopHeader(
    greetingLabel: String,
    userName: String,
    unreadCount: Int,
    onNotificationClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = greetingLabel.uppercase(),
                fontFamily = HomeInterFont,
                fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.3.sp,
                color = HomeColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = userName,
                fontFamily = HomeInterFont,
                fontSize = 25.sp, lineHeight = 34.sp,
                fontWeight = FontWeight.SemiBold,
                color = HomeColors.TextPrimary,
                letterSpacing = (-0.7).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(HomeColors.SurfaceWhite, HomeColors.SoftMint)))
                    .border(1.dp, HomeColors.SoftMintStrong, CircleShape)
                    .clickable(onClick = onNotificationClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (unreadCount > 0) Icons.Filled.Notifications else Icons.Outlined.Notifications,
                    contentDescription = "Notifications",
                    tint = HomeColors.TextPrimary,
                    modifier = Modifier.size(19.dp)
                )
            }

            if (unreadCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-2).dp, y = 2.dp)
                        .defaultMinSize(minWidth = 17.dp, minHeight = 17.dp)
                        .clip(CircleShape)
                        .background(HomeColors.AlertRed)
                        .border(2.dp, HomeColors.PageBg, CircleShape)
                        .padding(horizontal = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                        fontFamily = HomeInterFont,
                        color = Color.White,
                        fontSize = 9.sp, lineHeight = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(HomeColors.HeroCrest, HomeColors.HeroDeep)))
                .border(2.dp, HomeColors.SoftMintStrong, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = userName.trim().take(1).uppercase().ifBlank { "G" },
                fontFamily = HomeInterFont,
                fontSize = 15.sp, lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
        }
    }
}

@Composable
private fun HomeSectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    BotanicalSectionHeader(
        title = title,
        actionLabel = actionLabel,
        onAction = onAction,
        accent = BotanicalStyle.Green
    )
}

@Composable
private fun SmartPlantCareHeroCard(
    snapshot: LiveDeviceSnapshot?,
    role: DeviceRole,
    isConnected: Boolean,
    isCachedSnapshot: Boolean,
    isDeviceOnline: Boolean,
    isPhoneOnline: Boolean,
    isSyncing: Boolean,
    nowMs: Long,
    onSyncClick: () -> Unit,
    onOpenMyPlants: () -> Unit
) {
    BotanicalSummaryCard(snapshot = snapshot,
        isOnline = isConnected && !isCachedSnapshot && isDeviceOnline && isPhoneOnline,
        isConnected = isConnected, nowMs = nowMs, isSyncing = isSyncing, isHome = true,
        onAction = onOpenMyPlants, onRefresh = onSyncClick)
}

@Composable
private fun HeroMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val isLiveValue = value != "--"
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label.uppercase(),
            fontFamily = HomeInterFont,
            fontSize = 12.sp, lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.8.sp,
            color = Color.White.copy(alpha = 0.45f),
            maxLines = 1
        )
        Text(
            text = value,
            fontFamily = HomeInterFont,
            fontSize = 19.sp, lineHeight = 26.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.4).sp,
            color = if (isLiveValue) Color.White else Color.White.copy(alpha = 0.30f),
            maxLines = 1,
            softWrap = false
        )
    }
}

// ─── 3. Crop Zones (Always-Horizontal 3-Col Clean Cards Across All Devices) ──

@Composable
private fun HomeCropZonesSection(
    snapshot: LiveDeviceSnapshot,
    isConnected: Boolean,
    isDeviceOnline: Boolean,
    onManageZonesClick: () -> Unit
) {
    val zones = snapshot.telemetry.zones

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HomeSectionHeader(
            title = "Crop Zones",
            actionLabel = "Manage",
            onAction = onManageZonesClick
        )

        // Always horizontal side-by-side across all devices — clean typography with zero "..." truncation
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            zones.forEach { zone ->
                val cfg = resolveCropZoneConfig(snapshot, zone.slug)
                val isWatering = isDeviceOnline &&
                    snapshot.status.isActivelyIrrigating &&
                    snapshot.status.activeValve.equals(zone.slug, ignoreCase = true)
                val isSoaking = isDeviceOnline &&
                    snapshot.status.isInSoakSettle &&
                    snapshot.status.activeValve.equals(zone.slug, ignoreCase = true)

                CropZoneHorizontalCard(
                    zone = zone,
                    cropConfig = cfg,
                    photoUrl = snapshot.cropPhotos[zone.slug]?.url,
                    isConnected = isConnected,
                    isOnline = isDeviceOnline,
                    isWatering = isWatering,
                    isSoaking = isSoaking,
                    onClick = onManageZonesClick,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        }
    }
}

private fun resolveCropZoneConfig(snapshot: LiveDeviceSnapshot?, slug: String): CropZoneConfig {
    return snapshot?.config?.cropConfig(slug)
        ?: CropZoneConfig(
            slug = slug,
            startPct = when (slug) {
                "chili" -> 32f
                "eggplant" -> 38f
                else -> 35f
            },
            stopPct = when (slug) {
                "chili" -> 52f
                "eggplant" -> 58f
                else -> 55f
            }
        )
}

@Composable
private fun CropZoneHorizontalCard(
    zone: SoilZoneTelemetry,
    cropConfig: CropZoneConfig,
    photoUrl: String?,
    isConnected: Boolean,
    isOnline: Boolean,
    isWatering: Boolean,
    isSoaking: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val canShowPct = isConnected && isOnline && zone.valid && zone.pct != null
    val displayPctInt = if (canShowPct) zone.pct!!.roundToInt().coerceIn(0, 100) else null
    val isBelowStart = displayPctInt != null && displayPctInt < cropConfig.startPct

    val (statusLabel, statusColor, barColor) = when {
        !isConnected -> Triple("Setup", HomeColors.TextMuted, HomeColors.CardBorder)
        !isOnline -> Triple("Offline", HomeColors.TextMuted, HomeColors.CardBorder)
        isWatering -> Triple("Watering", HomeColors.WaterBlue, HomeColors.WaterBlue)
        isSoaking -> Triple("Soaking", HomeColors.SuccessGreen, HomeColors.EmeraldAccent)
        !cropConfig.enabled -> Triple("Off", HomeColors.TextMuted, HomeColors.CardBorder)
        !zone.valid -> Triple("Sensor issue", HomeColors.AlertRed, HomeColors.AlertRed)
        zone.needsWater || isBelowStart -> Triple("Dry", HomeColors.WarningAmber, HomeColors.WarningAmber)
        else -> Triple("Optimal", HomeColors.SuccessGreen, HomeColors.EmeraldAccent)
    }

    val progressFraction = when {
        displayPctInt != null -> (displayPctInt / 100f).coerceIn(0.04f, 1f)
        !zone.valid && isOnline && isConnected -> 0.25f
        else -> 0f
    }


    Surface(color = HomeColors.SurfaceWhite, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (isConnected && isOnline) barColor.copy(alpha = 0.26f) else BotanicalStyle.Border),
        shadowElevation = 1.dp,
        modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)) {
        Box(Modifier.background(Brush.verticalGradient(listOf(barColor.copy(alpha = 0.08f), Color.Transparent)))) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    val compact = LocalConfiguration.current.screenWidthDp < 390 || LocalDensity.current.fontScale > 1.2f
                    if (compact) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CropZonePhoto(slug = zone.slug, photoUrl = photoUrl, size = 38.dp, accent = barColor)
                            CropZoneLabels(
                                name = zone.displayName,
                                statusLabel = statusLabel,
                                statusColor = barColor,
                                compact = true,
                                modifier = Modifier
                            )
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CropZonePhoto(slug = zone.slug, photoUrl = photoUrl, size = 32.dp, accent = barColor)
                            CropZoneLabels(
                                name = zone.displayName,
                                statusLabel = statusLabel,
                                statusColor = barColor,
                                compact = false,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${cropConfig.startPct.toInt()}–${cropConfig.stopPct.toInt()}%",
                        fontFamily = HomeInterFont, fontSize = 11.5.sp, lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium, color = BotanicalStyle.Muted, maxLines = 1)
                    Text(if (displayPctInt != null) "$displayPctInt%" else "--",
                        fontFamily = HomeInterFont, fontSize = 12.5.sp, lineHeight = 16.sp,
                        fontWeight = FontWeight.Bold, color = if (canShowPct) barColor else BotanicalStyle.Muted, maxLines = 1)
                }
                LinearProgressIndicator(progress = { progressFraction }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = barColor, trackColor = HomeColors.SoftMint, drawStopIndicator = {})
            }
        }
    }
}

@Composable
private fun CropZonePhoto(slug: String, photoUrl: String?, size: androidx.compose.ui.unit.Dp, accent: Color) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(11.dp))
            .background(HomeColors.SoftMint)
            .border(1.5.dp, HomeColors.SurfaceWhite, RoundedCornerShape(11.dp))
    ) {
        BotanicalCropPhoto(slug, photoUrl, Modifier.fillMaxSize())
    }
}

@Composable
private fun CropZoneLabels(
    name: String,
    statusLabel: String,
    statusColor: Color,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        Text(name, fontFamily = HomeInterFont, fontSize = 13.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(statusColor))
            Text(statusLabel, fontFamily = HomeInterFont, fontSize = 11.5.sp, lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold, color = statusColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ─── 4. Live Sensor Trends (Hours 12 AM–11 PM & Minutes All Day / :00–:59) ──

@Composable
private fun LiveSensorTrendsCard(
    snapshot: LiveDeviceSnapshot?,
    isConnected: Boolean,
    isCachedSnapshot: Boolean,
    isDeviceOnline: Boolean,
    isPhoneOnline: Boolean,
    nowMs: Long,
    historyWindow: List<HistoryDateOption>,
    selectedDateKey: String,
    selectedDay: DailyHistorySnapshot?,
    granularity: HistoryGranularity,
    selectedMinuteHour: Int?,
    onSelectDate: (String) -> Unit,
    onSelectGranularity: (HistoryGranularity) -> Unit,
    onSelectMinuteHour: (Int?) -> Unit,
    onOpenFullHistory: () -> Unit
) {
    var activeTab by remember { mutableStateOf(HomeTrendTab.TEMPERATURE) }
    var inspectedSlot by remember(
        selectedDateKey,
        activeTab,
        granularity,
        selectedMinuteHour
    ) { mutableStateOf<Int?>(null) }
    var dateMenuExpanded by remember { mutableStateOf(false) }

    val selectedOption = remember(historyWindow, selectedDateKey) {
        historyWindow.firstOrNull { it.dateKey == selectedDateKey } ?: historyWindow.lastOrNull()
    }
    val isToday = selectedOption?.isToday == true
    val dropdownLabel = when {
        selectedOption == null -> "Today"
        selectedOption.isToday -> "Today"
        else -> "${selectedOption.monthShort} ${selectedOption.dayOfMonth}"
    }

    val liveMetricValue = remember(snapshot, activeTab, isDeviceOnline, isCachedSnapshot) {
        if (!isDeviceOnline || isCachedSnapshot || snapshot == null) return@remember null
        val t = snapshot.telemetry
        when (activeTab) {
            HomeTrendTab.TEMPERATURE -> if (t.dhtValid) t.temperatureC else null
            HomeTrendTab.HUMIDITY -> if (t.dhtValid) t.humidityPct else null
            HomeTrendTab.MOISTURE -> IotDomainLogic.averageValidSoilMoisture(
                tomatoPct = if (t.tomato.valid) t.tomato.pct else null,
                chiliPct = if (t.chili.valid) t.chili.pct else null,
                eggplantPct = if (t.eggplant.valid) t.eggplant.pct else null
            )
            HomeTrendTab.LIGHT -> if (t.lightValid) t.lightBrightnessPct else null
            HomeTrendTab.RESERVOIR -> if (t.reservoirValid) t.reservoirPct else null
        }
    }
    val chartMinuteBucket = if (isToday) (nowMs / 60_000L) else 0L
    val liveEpoch = remember(snapshot, chartMinuteBucket) {
        val rawTs = snapshot?.let { maxOf(it.telemetry.updatedAt, it.status.lastSeenAt) } ?: 0L
        if (rawTs >= 1_700_000_000_000L) rawTs else nowMs
    }

    val displaySeries = remember(
        selectedDay,
        activeTab,
        granularity,
        selectedMinuteHour,
        isToday,
        chartMinuteBucket,
        liveMetricValue,
        liveEpoch,
        isDeviceOnline,
        isCachedSnapshot
    ) {
        if (granularity == HistoryGranularity.BY_HOURS) {
            val base = IotDomainLogic.buildSegmentedHourlySeries(selectedDay, isToday, nowMs) { rec, seg ->
                when (activeTab) {
                    HomeTrendTab.TEMPERATURE -> seg?.temperatureC ?: rec.temperatureC
                    HomeTrendTab.HUMIDITY -> seg?.humidityPct ?: rec.humidityPct
                    HomeTrendTab.MOISTURE -> IotDomainLogic.averageValidSoilMoisture(
                        tomatoPct = seg?.tomatoPct ?: rec.tomatoPct,
                        chiliPct = seg?.chiliPct ?: rec.chiliPct,
                        eggplantPct = seg?.eggplantPct ?: rec.eggplantPct
                    )
                    HomeTrendTab.LIGHT -> seg?.lightPct ?: rec.lightPct
                    HomeTrendTab.RESERVOIR -> seg?.reservoirPct ?: rec.reservoirPct
                }
            }
            IotDomainLogic.appendLivePointIfFresh(
                base = base,
                liveValue = liveMetricValue,
                liveEpochMs = liveEpoch,
                isToday = isToday,
                isDeviceOnline = isDeviceOnline,
                isFromLocalCache = isCachedSnapshot
            )
        } else {
            val base = IotDomainLogic.buildSegmentedMinuteSeries(
                day = selectedDay,
                selectedHour = selectedMinuteHour,
                isToday = isToday,
                nowMs = nowMs
            ) { rec ->
                when (activeTab) {
                    HomeTrendTab.TEMPERATURE -> rec.temperatureC
                    HomeTrendTab.HUMIDITY -> rec.humidityPct
                    HomeTrendTab.MOISTURE -> IotDomainLogic.averageValidSoilMoisture(
                        tomatoPct = rec.tomatoPct,
                        chiliPct = rec.chiliPct,
                        eggplantPct = rec.eggplantPct
                    )
                    HomeTrendTab.LIGHT -> rec.lightPct
                    HomeTrendTab.RESERVOIR -> rec.reservoirPct
                }
            }
            IotDomainLogic.appendLiveMinutePointIfFresh(
                base = base,
                selectedHour = selectedMinuteHour,
                liveValue = liveMetricValue,
                liveEpochMs = liveEpoch,
                isToday = isToday,
                isDeviceOnline = isDeviceOnline,
                isFromLocalCache = isCachedSnapshot
            )
        }
    }

    val (minY, maxY, yTicks) = remember(activeTab, displaySeries) {
        if (activeTab == HomeTrendTab.TEMPERATURE) {
            val vals = displaySeries.segments.flatten().map { it.value }
            if (vals.isEmpty()) {
                Triple(24f, 36f, listOf(24f, 28f, 32f, 36f))
            } else {
                val rawMin = vals.min()
                val rawMax = vals.max()
                val lo = (floor((rawMin - 1.5f) / 2f) * 2f).coerceAtLeast(10f)
                val rawSpan = (rawMax + 1.5f) - lo
                val step = when {
                    rawSpan <= 6f -> 2f
                    rawSpan <= 12f -> 4f
                    else -> 6f
                }
                val hi = lo + step * 3f
                val adjustedHi = if (rawMax + 0.5f > hi) ceil((rawMax + 1f - lo) / step) * step + lo else hi
                val finalStep = (adjustedHi - lo) / 3f
                Triple(
                    lo,
                    adjustedHi,
                    listOf(lo, lo + finalStep, lo + 2f * finalStep, adjustedHi)
                )
            }
        } else {
            Triple(0f, 100f, listOf(0f, 25f, 50f, 75f, 100f))
        }
    }

    val activeMinuteHours = remember(selectedDay?.minutes) {
        selectedDay?.minutes?.entries
            ?.filter { it.value.sampleCount > 0 }
            ?.map { (it.key / 60).coerceIn(0, 23) }
            ?.toSet()
            .orEmpty()
    }

    val hoursRecorded = selectedDay?.hours?.count { it.value.sampleCount > 0 } ?: 0
    val minutesRecorded = remember(selectedDay, selectedMinuteHour) {
        val mins = selectedDay?.minutes.orEmpty()
        if (selectedMinuteHour == null) mins.count { it.value.sampleCount > 0 }
        else mins.count { (it.key / 60) == selectedMinuteHour && it.value.sampleCount > 0 }
    }
    val gapCount = displaySeries.gaps.size

    Column {
            // Top Row: Sensor Trends + Date Picker
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Sensor Trends",
                    fontFamily = HomeInterFont,
                    fontSize = 18.sp, lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                    color = HomeColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Box {
                    Surface(
                        color = HomeColors.PageBg,
                        shape = CircleShape,
                        border = BorderStroke(0.7.dp, BotanicalStyle.Border),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 28.dp)
                            .clip(CircleShape)
                            .clickable { dateMenuExpanded = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = dropdownLabel,
                                fontFamily = HomeInterFont,
                                fontSize = 13.sp, lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = HomeColors.TextPrimary,
                                maxLines = 1
                            )
                            Icon(
                                imageVector = Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Select Date",
                                tint = HomeColors.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = dateMenuExpanded,
                        onDismissRequest = { dateMenuExpanded = false },
                        containerColor = HomeColors.SurfaceWhite
                    ) {
                        historyWindow.asReversed().forEach { option ->
                            val isSelected = option.dateKey == selectedDateKey
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = if (option.isToday) {
                                                "Today (${option.monthShort} ${option.dayOfMonth})"
                                            } else {
                                                "${option.dayOfWeekShort}, ${option.monthShort} ${option.dayOfMonth}"
                                            },
                                            fontFamily = HomeInterFont,
                                            fontSize = 14.sp, lineHeight = 19.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) HomeColors.ForestPrimary else HomeColors.TextPrimary
                                        )
                                        if (option.hasTelemetry) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(HomeColors.EmeraldAccent)
                                            )
                                        }
                                    }
                                },
                                onClick = {
                                    dateMenuExpanded = false
                                    onSelectDate(option.dateKey)
                                }
                            )
                        }

                        HistoryGranularity.entries.forEach { mode ->
                            DropdownMenuItem(text = { Text(if (mode == HistoryGranularity.BY_HOURS) "By Hours" else "By Minutes", fontFamily = HomeInterFont) },
                                onClick = { onSelectGranularity(mode); dateMenuExpanded = false })
                        }
                        HorizontalDivider(color = HomeColors.DividerLine)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Open 7-Day Records",
                                    fontFamily = HomeInterFont,
                                    fontSize = 13.5.sp, lineHeight = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = HomeColors.ForestPrimary
                                )
                            },
                            onClick = {
                                dateMenuExpanded = false
                                onOpenFullHistory()
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))


        Surface(color = HomeColors.SurfaceWhite, shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.7.dp, BotanicalStyle.Border), shadowElevation = 1.dp) {
          Column(Modifier.padding(10.dp)) {
            // Hour zoom strip when By Minutes is active (All Day + 12 AM..11 PM)
            if (granularity == HistoryGranularity.BY_MINUTES) {
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item(key = "home_min_all_day") {
                        val allChosen = selectedMinuteHour == null
                        Surface(
                            color = if (allChosen) HomeColors.ForestPrimary else HomeColors.PageBg,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                1.dp,
                                if (allChosen) HomeColors.ForestPrimary else HomeColors.CardBorder
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { onSelectMinuteHour(null) }
                        ) {
                            Text(
                                text = "All Day",
                                fontFamily = HomeInterFont,
                                fontSize = 13.sp, lineHeight = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (allChosen) Color.White else HomeColors.TextPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    items((0..23).toList(), key = { "home_min_hr_$it" }) { hr ->
                        val chosen = selectedMinuteHour == hr
                        val hasData = hr in activeMinuteHours
                        val shortLbl = when {
                            hr == 0 -> "12 AM"
                            hr < 12 -> "$hr AM"
                            hr == 12 -> "12 PM"
                            else -> "${hr - 12} PM"
                        }
                        Surface(
                            color = if (chosen) HomeColors.ForestPrimary else HomeColors.PageBg,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                1.dp,
                                if (chosen) HomeColors.ForestPrimary else HomeColors.CardBorder
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { onSelectMinuteHour(hr) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (hasData) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.5.dp)
                                            .clip(CircleShape)
                                            .background(if (chosen) HomeColors.MintGlow else HomeColors.EmeraldAccent)
                                    )
                                }
                                Text(
                                    text = shortLbl,
                                    fontFamily = HomeInterFont,
                                    fontSize = 13.sp, lineHeight = 18.sp,
                                    fontWeight = if (chosen || hasData) FontWeight.Bold else FontWeight.Medium,
                                    color = if (chosen) Color.White else HomeColors.TextPrimary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))


            LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                items(HomeTrendTab.entries, key = { it.name }) { tab ->
                    val selected = tab == activeTab
                    Surface(
                        color = if (selected) tab.pillColor else HomeColors.SubtleSurface,
                        shape = CircleShape,
                        border = BorderStroke(
                            1.dp,
                            if (selected) tab.pillColor else HomeColors.CardBorder
                        ),
                        modifier = Modifier.clip(CircleShape).clickable { activeTab = tab }
                    ) {
                        Row(Modifier.padding(horizontal = 9.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(when (tab) {
                                HomeTrendTab.TEMPERATURE -> Icons.Filled.Thermostat
                                HomeTrendTab.HUMIDITY -> Icons.Filled.Opacity
                                HomeTrendTab.MOISTURE -> Icons.Outlined.Spa
                                HomeTrendTab.LIGHT -> Icons.Filled.WbSunny
                                HomeTrendTab.RESERVOIR -> Icons.Filled.WaterDrop
                            }, null, Modifier.size(15.dp), tint = if (selected) Color.White else tab.lineColor)
                            Text(
                                tab.label, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Color.White else HomeColors.TextSecondary
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
            ModernTrendLineChart(
                plotHeight = 100.dp,
                emptyTitle = if (!isDeviceOnline && isConnected) "Device offline" else null,
                series = displaySeries,
                granularity = granularity,
                selectedMinuteHour = selectedMinuteHour,
                minY = minY,
                maxY = maxY,
                yTicks = yTicks,
                yAxisUnit = activeTab.unit,
                lineColor = activeTab.lineColor,
                fillTopColor = activeTab.fillColor,
                pillBgColor = activeTab.pillColor,
                formatValue = { v ->
                    if (activeTab == HomeTrendTab.TEMPERATURE) {
                        String.format(Locale.US, "%.1f°C", v)
                    } else {
                        "${v.roundToInt()}%"
                    }
                },
                inspectedSlot = inspectedSlot,
                onInspectSlot = { inspectedSlot = it },
                resolveMissingStatus = { slot ->
                    if (granularity == HistoryGranularity.BY_HOURS) {
                        IotDomainLogic.classifyHourlyInspectionStatus(
                            day = selectedDay,
                            hour = slot,
                            hasSensorValue = false,
                            isToday = isToday,
                            isPhoneOnline = isPhoneOnline,
                            nowMs = nowMs
                        )
                    } else {
                        val minOfDay = if (selectedMinuteHour != null) {
                            selectedMinuteHour.coerceIn(0, 23) * 60 + slot.coerceIn(0, 59)
                        } else {
                            slot.coerceIn(0, 1439)
                        }
                        IotDomainLogic.classifyMinuteInspectionStatus(
                            day = selectedDay,
                            minuteOfDay = minOfDay,
                            hasSensorValue = false,
                            isToday = isToday,
                            isPhoneOnline = isPhoneOnline,
                            nowMs = nowMs
                        )
                    }
                },
                emptyMessage = when {
                    !isConnected -> "Connect your Smart Care Hub to view sensor history."
                    granularity == HistoryGranularity.BY_MINUTES &&
                        (selectedDay?.minutes?.isEmpty() != false) &&
                        hoursRecorded > 0 ->
                        "Hourly records are available for this day, while minute readings have not synced yet."
                    granularity == HistoryGranularity.BY_MINUTES && selectedMinuteHour != null ->
                        "No ${activeTab.label.lowercase(Locale.US)} readings for ${IotDomainLogic.formatHourRangeLabel(selectedMinuteHour)}."
                    isToday && !isDeviceOnline ->
                        "No ${activeTab.label.lowercase(Locale.US)} readings yet today."
                    else -> "No ${activeTab.label.lowercase(Locale.US)} readings recorded on this date."
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Footer with Single Authoritative 7-Day Records Link
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val statusSummary = when {
                    !isConnected -> "Connect device for 7-day history"
                    granularity == HistoryGranularity.BY_HOURS && hoursRecorded > 0 && gapCount > 0 ->
                        "$hoursRecorded/24 hrs · $gapCount ${if (gapCount == 1) "gap" else "gaps"}"
                    granularity == HistoryGranularity.BY_HOURS && hoursRecorded > 0 ->
                        "$hoursRecorded/24 hrs recorded"
                    granularity == HistoryGranularity.BY_MINUTES && minutesRecorded > 0 && gapCount > 0 ->
                        "$minutesRecorded min · $gapCount ${if (gapCount == 1) "gap" else "gaps"}"
                    granularity == HistoryGranularity.BY_MINUTES && minutesRecorded > 0 ->
                        "$minutesRecorded min recorded"
                    displaySeries.totalPoints > 0 -> "Live reading"
                    else -> "7-day history"
                }
                Text(
                    text = statusSummary,
                    fontFamily = HomeInterFont,
                    fontSize = 13.sp, lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (gapCount > 0) HomeColors.AlertRed.copy(alpha = 0.88f) else HomeColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenFullHistory)
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "View history",
                        fontFamily = HomeInterFont,
                        fontSize = 13.5.sp, lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = HomeColors.ForestPrimary
                    )
                    Icon(
                        imageVector = Icons.Filled.ChevronRight,
                        contentDescription = null,
                        tint = HomeColors.ForestPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
}

// ─── 5. Redesigned Full-Width Care Guides Section ────────────────────────────

@Composable
private fun HomeCareGuidesSection(
    savedPlants: List<TreatmentPlan>,
    onScanClick: () -> Unit,
    onPlanClick: (String) -> Unit,
    onDoctorClick: () -> Unit
) {
    val topPlan = savedPlants.firstOrNull()
    val careSummary = if (topPlan != null) {
        val key = resolveDiseaseRepositoryKey(topPlan.className, topPlan.diseaseName, topPlan.isHealthy)
        com.example.smartplantcare.ML.DiseaseRepository.getDiseaseInfo(key).careTips
    } else "Scan a leaf to save its diagnosis and tailored care steps."
    val needsCare = topPlan != null && !topPlan.isHealthy
    val cardTint = if (needsCare) HomeColors.AlertBg else BotanicalStyle.Mint

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HomeSectionHeader("Care Guides", "View all", onDoctorClick)
        Surface(
            color = HomeColors.SurfaceWhite,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = 2.dp,
            border = BorderStroke(
                1.dp,
                if (needsCare) HomeColors.AlertRed.copy(alpha = 0.22f) else HomeColors.CardBorder
            ),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable {
                if (topPlan != null) onPlanClick(topPlan.id) else onScanClick()
            }
        ) {
            Box(Modifier.background(Brush.verticalGradient(listOf(cardTint, HomeColors.SurfaceWhite)))) {
                Row(
                    Modifier.padding(13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(HomeColors.PlaceholderBg)
                            .border(1.5.dp, HomeColors.SurfaceWhite, RoundedCornerShape(15.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (topPlan != null && topPlan.imageUrl.isNotBlank()) {
                            AsyncImage(
                                model = if (topPlan.imageUrl.startsWith("/")) File(topPlan.imageUrl) else topPlan.imageUrl,
                                contentDescription = topPlan.plantName,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Icon(Icons.Outlined.Spa, null, Modifier.size(28.dp), tint = BotanicalStyle.Green)
                        }
                    }

                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = topPlan?.plantName?.ifBlank { "Saved plant" } ?: "No care guides yet",
                            fontFamily = HomeInterFont,
                            fontSize = 15.5.sp, lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp,
                            color = BotanicalStyle.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (topPlan != null) {
                            BotanicalPill(
                                text = if (topPlan.isHealthy) "Healthy" else "Needs care",
                                foreground = if (topPlan.isHealthy) HomeColors.SuccessGreen else HomeColors.AlertRed,
                                background = if (topPlan.isHealthy) HomeColors.SuccessBg else HomeColors.AlertBg
                            )
                        }
                        Text(
                            text = careSummary,
                            fontFamily = HomeInterFont,
                            fontSize = 12.5.sp, lineHeight = 17.sp,
                            color = BotanicalStyle.Muted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (topPlan != null) "Open care guide" else "Scan a leaf to start",
                                fontFamily = HomeInterFont,
                                fontSize = 11.5.sp, lineHeight = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (needsCare) HomeColors.AlertRed else BotanicalStyle.Green
                            )
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward, null,
                                Modifier.size(12.dp),
                                tint = if (needsCare) HomeColors.AlertRed else BotanicalStyle.Green
                            )
                        }
                    }

                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(HomeColors.SurfaceWhite)
                            .border(1.dp, HomeColors.CardBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.ChevronRight, null, Modifier.size(18.dp), tint = BotanicalStyle.Green)
                    }
                }
            }
        }
    }
}

// ─── 6. Plant AI Tools (Scan Leaf & Identify Species — Clean & Non-Redundant) ─

@Composable
private fun HomePlantAiToolsSection(
    onScanClick: () -> Unit,
    onIdentifyClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HomeSectionHeader("Plant Tools")
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HomeToolRow(
                icon = Icons.Filled.CenterFocusWeak,
                title = "Scan leaf health",
                subtitle = "Diagnose symptoms",
                accent = HomeColors.ForestPrimary,
                accentSurface = HomeColors.SoftMint,
                onClick = onScanClick,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            HomeToolRow(
                icon = Icons.Outlined.Eco,
                title = "Identify species",
                subtitle = "Match the library",
                accent = HomeColors.Iris,
                accentSurface = HomeColors.IrisBg,
                onClick = onIdentifyClick,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
    }
}

@Composable
private fun HomeToolRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    accentSurface: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = HomeColors.SurfaceWhite,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.16f)),
        shadowElevation = 1.dp,
        modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)
    ) {
        Box(Modifier.background(Brush.verticalGradient(listOf(accentSurface, HomeColors.SurfaceWhite)))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(HomeColors.SurfaceWhite)
                            .border(1.dp, accent.copy(alpha = 0.18f), RoundedCornerShape(11.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, null, Modifier.size(18.dp), tint = accent)
                    }
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(14.dp), tint = accent.copy(alpha = 0.65f))
                }
                Text(
                    title,
                    fontFamily = HomeInterFont,
                    fontSize = 13.sp, lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = BotanicalStyle.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    subtitle,
                    fontFamily = HomeInterFont,
                    fontSize = 11.5.sp, lineHeight = 15.sp,
                    color = BotanicalStyle.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
