package com.example.smartplantcare.ui.theme.screens.homescreen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.smartplantcare.R
import com.example.smartplantcare.iot.DeviceTelemetry
import com.example.smartplantcare.iot.LiveDeviceSnapshot
import com.example.smartplantcare.ui.theme.LocalHomePalette
import java.util.Locale

/** Screen-local botanical styling, resolved from the active app palette. */
internal object BotanicalStyle {
    private val palette @Composable get() = LocalHomePalette.current.botanical
    val Background: Color @Composable get() = palette.background
    val Ink: Color @Composable get() = palette.ink
    val Green: Color @Composable get() = palette.green
    val Muted: Color @Composable get() = palette.muted
    val Border: Color @Composable get() = palette.border
    val Mint: Color @Composable get() = palette.mint
    val Track: Color @Composable get() = palette.track
    val CardSurface: Color @Composable get() = palette.cardSurface
    val GradientStart: Color @Composable get() = palette.gradientStart
    val GradientEnd: Color @Composable get() = palette.gradientEnd
    val BadgeBackground: Color @Composable get() = palette.badgeBackground
    val OfflineDot: Color @Composable get() = palette.offlineDot
    val Surface: Color @Composable get() = LocalHomePalette.current.surfaceWhite
}

@Composable
internal fun BotanicalIconTile(icon: ImageVector, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(11.dp)).background(BotanicalStyle.Mint), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = BotanicalStyle.Green, modifier = Modifier.size(26.dp))
    }
}

@Composable
internal fun BotanicalCropPhoto(slug: String, url: String?, modifier: Modifier = Modifier) {
    val resource = when (slug.lowercase()) {
        "chili" -> R.drawable.reference_chili
        "eggplant" -> R.drawable.reference_eggplant
        else -> R.drawable.reference_tomato
    }
    if (url.isNullOrBlank()) {
        Image(painterResource(resource), "$slug plant", modifier, contentScale = ContentScale.Crop)
    } else {
        AsyncImage(url, "$slug photo", modifier, contentScale = ContentScale.Crop,
            placeholder = painterResource(resource), error = painterResource(resource))
    }
}

@Composable
internal fun BotanicalSummaryCard(
    snapshot: LiveDeviceSnapshot?,
    isOnline: Boolean,
    isConnected: Boolean,
    nowMs: Long,
    isSyncing: Boolean = false,
    isHome: Boolean = false,
    onAction: () -> Unit,
    onRefresh: () -> Unit = onAction
) {
    val t = snapshot?.telemetry
    val lastSeen = snapshot?.let { maxOf(it.status.lastSeenAt, it.telemetry.updatedAt) } ?: 0L
    val ageSeconds = ((nowMs - lastSeen) / 1000L).coerceAtLeast(0L)
    val age = when {
        ageSeconds < 60L -> "${ageSeconds}s ago"
        ageSeconds < 3_600L -> "${ageSeconds / 60L}m ago"
        else -> "${ageSeconds / 3_600L}h ago"
    }
    val status = when { !isConnected -> "Not connected"; isOnline -> "Online"; else -> "Offline" }
    // Freshness of the ESP32 data on the device itself, so "is it really syncing?" is visible.
    val freshness = when {
        lastSeen <= 0L -> null
        isOnline -> if (ageSeconds < 5L) "Synced just now" else "Synced $age"
        else -> "Last seen $age"
    }
    Surface(shape = RoundedCornerShape(18.dp), color = BotanicalStyle.CardSurface,
        border = BorderStroke(0.7.dp, BotanicalStyle.Border), shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().then(if (isHome) Modifier.clickable(onClick = onAction) else Modifier)) {
        Box(Modifier.background(Brush.horizontalGradient(listOf(BotanicalStyle.GradientStart, BotanicalStyle.GradientEnd)))) {
            Image(painterResource(R.drawable.reference_hero_leaves), null,
                Modifier.align(Alignment.BottomEnd).width(91.dp).height(72.dp), contentScale = ContentScale.FillBounds)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 15.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BotanicalIconTile(Icons.Filled.Eco, Modifier.size(34.dp)
                        .clickable(enabled = isHome && isConnected && !isSyncing, onClickLabel = "Refresh device", onClick = onRefresh))
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(snapshot?.meta?.displayName?.ifBlank { "SmartPlantCare Box" } ?: "SmartPlantCare Box",
                            fontFamily = HomeInterFont, fontSize = 15.sp, lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(if (isOnline) BotanicalStyle.Green else BotanicalStyle.OfflineDot))
                            Spacer(Modifier.width(5.dp))
                            Text(status, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold, color = BotanicalStyle.Green)
                            // Home keeps its original compact header; My Plants always shows the
                            // live sync age so stale ESP32 data is immediately obvious.
                            if (freshness != null && (!isHome || !isOnline)) {
                                Text(
                                    text = " · $freshness",
                                    fontFamily = HomeInterFont,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = if (isOnline) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isOnline && !isHome) BotanicalStyle.Green else BotanicalStyle.Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(5.dp))
                    Surface(color = BotanicalStyle.BadgeBackground, shape = CircleShape,
                        modifier = Modifier.clip(CircleShape).clickable(enabled = !isSyncing, onClick = onAction)) {
                        Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (!isHome) {
                                if (isSyncing) CircularProgressIndicator(Modifier.size(14.dp), color = BotanicalStyle.Green, strokeWidth = 1.5.dp)
                                else Icon(Icons.Filled.Refresh, null, Modifier.size(17.dp), tint = BotanicalStyle.Green)
                            }
                            Text(if (isHome) "Open garden" else if (isSyncing) "Syncing" else "Refresh",
                                fontFamily = HomeInterFont, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = BotanicalStyle.Green)
                            if (isHome) Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(14.dp), tint = BotanicalStyle.Green)
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                BotanicalClimateMetrics(t, isOnline)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BotanicalClimateMetrics(t: DeviceTelemetry?, isOnline: Boolean) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 440.dp * fontScale -> 4
            maxWidth >= 220.dp * fontScale -> 2
            else -> 1
        }
        val cell = Modifier.width((maxWidth - 8.dp * (columns - 1)) / columns)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = columns) {
            BotanicalMetric(Icons.Outlined.Thermostat, "Temperature",
                if (isOnline && t?.dhtValid == true && t.temperatureC?.isFinite() == true)
                    String.format(Locale.US, "%.1f °C", t.temperatureC) else "-- °C", cell)
            BotanicalMetric(Icons.Outlined.WaterDrop, "Humidity",
                sensorPercentageText(t?.humidityPct, isOnline && t?.dhtValid == true), cell)
            BotanicalMetric(Icons.Outlined.WbSunny, "Light",
                sensorPercentageText(t?.lightBrightnessPct, isOnline && t?.lightValid == true), cell)
            BotanicalMetric(Icons.Outlined.WaterDrop, "Water",
                sensorPercentageText(t?.reservoirPct, isOnline && t?.reservoirValid == true), cell)
        }
    }
}

@Composable
private fun BotanicalMetric(icon: ImageVector, label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp))
        .background(BotanicalStyle.Surface.copy(alpha = 0.55f))
        .border(0.7.dp, BotanicalStyle.Surface.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
        .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(18.dp), tint = BotanicalStyle.Green)
            Text(value, fontFamily = HomeInterFont, fontSize = 14.sp, lineHeight = 18.sp,
                fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink, modifier = Modifier.weight(1f))
        }
        Text(label, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp, color = BotanicalStyle.Muted)
    }
}
