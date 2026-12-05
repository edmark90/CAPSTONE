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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.smartplantcare.R
import com.example.smartplantcare.iot.LiveDeviceSnapshot
import java.util.Locale

/** Screen-local reference styling: does not change the shared navigation theme. */
internal object BotanicalStyle {
    val Background = Color(0xFFFAFBFA)
    val Ink = Color(0xFF080E0B)
    val Green = Color(0xFF00552A)
    val Muted = Color(0xFF515B6A)
    val Border = Color(0xFFE6EAE8)
    val Mint = Color(0xFFECF8F0)
    val Track = Color(0xFFE3E5E8)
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
    val ageMinutes = ((nowMs - lastSeen) / 60_000L).coerceAtLeast(1)
    val age = if (ageMinutes < 60) "${ageMinutes}m ago" else "${ageMinutes / 60}h ago"
    val status = when { !isConnected -> "Not connected"; isOnline -> "Online"; else -> "Offline" }
    Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFFF2F8F4),
        border = BorderStroke(0.7.dp, BotanicalStyle.Border), shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().then(if (isHome) Modifier.clickable(onClick = onAction) else Modifier)) {
        Box(Modifier.background(Brush.horizontalGradient(listOf(Color(0xFFF8FBF9), Color(0xFFEEF7F1))))) {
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
                            Box(Modifier.size(7.dp).clip(CircleShape).background(if (isOnline) BotanicalStyle.Green else Color(0xFF9097A1)))
                            Spacer(Modifier.width(5.dp))
                            Text(status, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold, color = BotanicalStyle.Green)
                            if (lastSeen > 0 && !isOnline) Text(" · Last seen $age", fontFamily = HomeInterFont,
                                fontSize = 12.sp, lineHeight = 16.sp, color = BotanicalStyle.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.width(5.dp))
                    Surface(color = Color(0xFFDDF2E3), shape = CircleShape,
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
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BotanicalMetric(Icons.Outlined.Thermostat, "Temp", if (isOnline && t?.dhtValid == true && t.temperatureC != null)
                        String.format(Locale.US, "%.1f °C", t.temperatureC) else "-- °C", Modifier.weight(1f))
                    BotanicalMetric(Icons.Outlined.WaterDrop, "Humidity", if (isOnline && t?.dhtValid == true && t.humidityPct != null)
                        String.format(Locale.US, "%.0f %%", t.humidityPct) else "-- %", Modifier.weight(1f))
                    BotanicalMetric(Icons.Outlined.WbSunny, "Light", if (isOnline && t?.lightValid == true && t.lightBrightnessPct != null)
                        String.format(Locale.US, "%.0f %%", t.lightBrightnessPct) else "-- lux", Modifier.weight(1f))
                    BotanicalMetric(Icons.Outlined.WaterDrop, "Water", if (isOnline && t?.reservoirValid == true && t.reservoirPct != null)
                        String.format(Locale.US, "%.0f %%", t.reservoirPct) else "-- %", Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BotanicalMetric(icon: ImageVector, label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp))
        .background(Color.White.copy(alpha = 0.55f))
        .border(0.7.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
        .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(18.dp), tint = BotanicalStyle.Green)
            Text(value, fontFamily = HomeInterFont, fontSize = 14.sp, lineHeight = 18.sp,
                fontWeight = FontWeight.Bold, color = BotanicalStyle.Ink, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Text(label, fontFamily = HomeInterFont, fontSize = 12.sp, lineHeight = 16.sp, color = BotanicalStyle.Muted)
    }
}
