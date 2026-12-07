package com.example.smartplantcare.ui.theme.screens.homescreen

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.smartplantcare.data.TreatmentPlan
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

private enum class PlanFilter(val label: String) {
    ALL("All plants"),
    NEEDS_CARE("Needs care"),
    HEALTHY("Healthy")
}

@Composable
fun AIDoctorScreen(
    viewModel: TreatmentPlanViewModel,
    onPlanClick: (String) -> Unit,
    onIdentifyClick: () -> Unit = {},
    onBackClick: () -> Unit = {}
) {
    val plans by viewModel.plans.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(PlanFilter.ALL) }
    var planToDelete by remember { mutableStateOf<String?>(null) }

    val filteredPlans = remember(searchQuery, selectedFilter, plans) {
        plans.filter { plan ->
            val matchesQuery = searchQuery.isBlank() ||
                plan.plantName.contains(searchQuery, ignoreCase = true) ||
                plan.diseaseName.contains(searchQuery, ignoreCase = true)
            val matchesFilter = when (selectedFilter) {
                PlanFilter.ALL -> true
                PlanFilter.NEEDS_CARE -> !plan.isHealthy
                PlanFilter.HEALTHY -> plan.isHealthy
            }
            matchesQuery && matchesFilter
        }
    }

    val healthyCount = remember(plans) { plans.count { it.isHealthy } }
    val needsCareCount = remember(plans) { plans.count { !it.isHealthy } }

    LaunchedEffect(Unit) {
        if (plans.isEmpty()) {
            viewModel.loadPlans()
        }
    }
    val context = LocalContext.current

    planToDelete?.let { planId ->
        AppConfirmDialog(
            title = "Delete saved plant",
            message = "Are you sure you want to delete this saved plant record? This action cannot be undone.",
            confirmText = "Delete",
            onConfirm = {
                viewModel.deletePlan(planId)
                Toast.makeText(context, "Saved plant deleted", Toast.LENGTH_SHORT).show()
                planToDelete = null
            },
            onDismiss = { planToDelete = null },
            icon = Icons.Default.Delete,
            isDestructive = true
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(HomeColors.PageBg)
            .imePadding(),
        contentPadding = PaddingValues(bottom = HomeDimens.BottomBarClearance)
    ) {
        // ─── Light editorial header + pastel summary filters ────────────────
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = HomeDimens.ScreenHorizontalPadding)
                    .padding(top = HomeDimens.ScreenTopPadding, bottom = 18.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(HomeColors.EmeraldAccent)
                    )
                    Text(
                        text = "PLANT DOCTOR",
                        fontFamily = HomeInterFont,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                        color = HomeColors.ForestMedium
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Diagnosis library",
                            fontFamily = HomeInterFont,
                            fontWeight = FontWeight.Bold,
                            fontSize = 24.sp,
                            lineHeight = 30.sp,
                            letterSpacing = (-0.6).sp,
                            color = HomeColors.TextPrimary,
                            maxLines = 2
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Saved diagnoses & care guides",
                            fontFamily = HomeInterFont,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = HomeColors.TextSecondary,
                            maxLines = 2
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Button(
                        onClick = onIdentifyClick,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HomeColors.ForestPrimary,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AddAPhoto,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Identify",
                            fontFamily = HomeInterFont,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SummaryTile(
                        icon = Icons.Default.Eco,
                        value = "${plans.size}",
                        label = "Total",
                        accent = HomeColors.ForestMedium,
                        background = HomeColors.SoftMint,
                        isSelected = selectedFilter == PlanFilter.ALL,
                        onClick = { selectedFilter = PlanFilter.ALL },
                        modifier = Modifier.weight(1f)
                    )
                    SummaryTile(
                        icon = Icons.Default.LocalHospital,
                        value = "$needsCareCount",
                        label = "Needs care",
                        accent = HomeColors.AlertRed,
                        background = HomeColors.AlertBg,
                        isSelected = selectedFilter == PlanFilter.NEEDS_CARE,
                        onClick = { selectedFilter = PlanFilter.NEEDS_CARE },
                        modifier = Modifier.weight(1f)
                    )
                    SummaryTile(
                        icon = Icons.Default.HealthAndSafety,
                        value = "$healthyCount",
                        label = "Healthy",
                        accent = HomeColors.SuccessGreen,
                        background = HomeColors.SuccessBg,
                        isSelected = selectedFilter == PlanFilter.HEALTHY,
                        onClick = { selectedFilter = PlanFilter.HEALTHY },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // ─── Search, filter chips and list heading ──────────────────────────
        item {
            Column(
                modifier = Modifier.padding(
                    start = HomeDimens.ScreenHorizontalPadding,
                    end = HomeDimens.ScreenHorizontalPadding,
                    top = 2.dp
                )
            ) {
                SearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    onClear = { searchQuery = "" }
                )

                if (plans.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PlanFilter.entries.forEach { filter ->
                            FilterChip(
                                label = filter.label,
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Saved plants",
                        fontFamily = HomeInterFont,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        letterSpacing = (-0.3).sp,
                        color = HomeColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (plans.isNotEmpty()) {
                        Text(
                            text = "${filteredPlans.size} of ${plans.size}",
                            fontFamily = HomeInterFont,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = HomeColors.TextMuted,
                            maxLines = 1
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
            }
        }

        // ─── Content ───────────────────────────────────────────────────────
        when {
            isLoading -> {
                item {
                    BotanicalLoadingState(
                        message = "Loading your diagnosis library...",
                        modifier = Modifier.padding(
                            horizontal = HomeDimens.ScreenHorizontalPadding,
                            vertical = 24.dp
                        )
                    )
                }
            }

            plans.isEmpty() -> {
                item {
                    EmptyLibraryState(onIdentifyClick = onIdentifyClick)
                }
            }

            filteredPlans.isEmpty() -> {
                item {
                    NoResultsState(
                        hasActiveQuery = searchQuery.isNotBlank(),
                        onReset = {
                            selectedFilter = PlanFilter.ALL
                            searchQuery = ""
                        }
                    )
                }
            }

            else -> {
                items(
                    items = filteredPlans,
                    key = { it.id }
                ) { plan ->
                    TreatmentPlanCard(
                        plan = plan,
                        onClick = { onPlanClick(plan.id) },
                        onDeleteClick = { planToDelete = plan.id }
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryTile(
    icon: ImageVector,
    value: String,
    label: String,
    accent: Color,
    background: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = background,
        shape = RoundedCornerShape(16.dp),
        border = if (isSelected) BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)) else null,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 13.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = value,
                fontFamily = HomeInterFont,
                fontSize = 21.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                color = HomeColors.TextPrimary,
                maxLines = 1,
                softWrap = false
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                fontFamily = HomeInterFont,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) accent else HomeColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit
) {
    Surface(
        color = HomeColors.PillTrackBg,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = HomeColors.TextMuted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search plant or diagnosis",
                        fontFamily = HomeInterFont,
                        fontSize = 14.sp,
                        color = HomeColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = HomeInterFont,
                        fontSize = 14.sp,
                        color = HomeColors.TextPrimary
                    ),
                    cursorBrush = SolidColor(HomeColors.ForestPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.size(HomeDimens.TouchTargetMin)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear search",
                        tint = HomeColors.TextMuted,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) HomeColors.ForestPrimary else HomeColors.SurfaceWhite,
        border = if (selected) null else BorderStroke(HomeDimens.BorderWidth, HomeColors.CardBorder)
    ) {
        Text(
            text = label,
            fontFamily = HomeInterFont,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color.White else HomeColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun TreatmentPlanCard(
    plan: TreatmentPlan,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val context = LocalContext.current
    val isHealthy = plan.isHealthy
    val confidencePct = (plan.confidence * 100).toInt().coerceIn(0, 100)
    val accent = if (isHealthy) HomeColors.SuccessGreen else HomeColors.AlertRed
    val accentSurface = if (isHealthy) HomeColors.SuccessBg else HomeColors.AlertBg

    val savedDateText = remember(plan.startDateMillis) {
        val formatter = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        "Saved ${formatter.format(plan.startDateMillis)}"
    }

    val imageRequest = remember(plan.imageUrl) {
        if (plan.imageUrl.isNotBlank()) {
            val data: Any = if (plan.imageUrl.startsWith("/")) File(plan.imageUrl) else plan.imageUrl
            ImageRequest.Builder(context)
                .data(data)
                .size(240)
                .crossfade(false)
                .build()
        } else null
    }

    Surface(
        color = HomeColors.SurfaceWhite,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = HomeDimens.ScreenHorizontalPadding,
                end = HomeDimens.ScreenHorizontalPadding,
                bottom = 12.dp
            )
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(82.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(HomeColors.PlaceholderBg),
                    contentAlignment = Alignment.Center
                ) {
                    if (imageRequest != null) {
                        AsyncImage(
                            model = imageRequest,
                            contentDescription = plan.plantName,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = null,
                            tint = HomeColors.TextMuted,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(13.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = plan.plantName.ifBlank { "Unknown plant" },
                            fontFamily = HomeInterFont,
                            fontSize = 16.5.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp,
                            color = HomeColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onDeleteClick),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete saved plant",
                                tint = HomeColors.TextMuted,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(7.dp))

                    BotanicalPill(
                        text = if (isHealthy) "Healthy" else plan.diseaseName.ifBlank { "Needs care" },
                        foreground = accent,
                        background = accentSurface,
                        modifier = Modifier.padding(end = 4.dp)
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = savedDateText,
                        fontFamily = HomeInterFont,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = HomeColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (confidencePct > 0) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Confidence",
                                fontFamily = HomeInterFont,
                                fontSize = 10.5.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = HomeColors.TextMuted,
                                modifier = Modifier.weight(1f),
                                maxLines = 1
                            )
                            Text(
                                text = "$confidencePct%",
                                fontFamily = HomeInterFont,
                                fontSize = 10.5.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent,
                                maxLines = 1
                            )
                        }
                        Spacer(modifier = Modifier.height(5.dp))
                        BotanicalConfidenceMeter(
                            progress = confidencePct / 100f,
                            color = accent,
                            trackColor = HomeColors.PillTrackBg
                        )
                    }
                }
            }

            HorizontalDivider(
                color = HomeColors.DividerLine,
                thickness = HomeDimens.BorderWidth
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Spa,
                    contentDescription = null,
                    tint = HomeColors.ForestMedium,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (isHealthy) "View maintenance care guide" else "View care guide & tips",
                    fontFamily = HomeInterFont,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = HomeColors.ForestMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = HomeColors.ForestMedium.copy(alpha = 0.7f),
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
private fun EmptyLibraryState(onIdentifyClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = HomeDimens.ScreenHorizontalPadding, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(HomeColors.SoftMint),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Spa,
                contentDescription = null,
                tint = HomeColors.ForestPrimary,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "No saved plants yet",
            fontFamily = HomeInterFont,
            fontSize = 17.sp,
            lineHeight = 23.sp,
            fontWeight = FontWeight.Bold,
            color = HomeColors.TextPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Scan a Tomato, Chili or Eggplant leaf for disease detection and tailored care steps, or identify a new species to start your care library.",
            fontFamily = HomeInterFont,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = HomeColors.TextSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(18.dp))
        Button(
            onClick = onIdentifyClick,
            shape = RoundedCornerShape(HomeDimens.RadiusControl),
            colors = ButtonDefaults.buttonColors(
                containerColor = HomeColors.ForestPrimary,
                contentColor = Color.White
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            modifier = Modifier.heightIn(min = HomeDimens.TouchTargetMin)
        ) {
            Text(
                text = "Identify plant species",
                fontFamily = HomeInterFont,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun NoResultsState(
    hasActiveQuery: Boolean,
    onReset: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = HomeDimens.ScreenHorizontalPadding, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(HomeColors.PillTrackBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = HomeColors.TextMuted,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "No matching saved plants",
            fontFamily = HomeInterFont,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Bold,
            color = HomeColors.TextPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (hasActiveQuery) {
                "Try a different plant or diagnosis name, or switch the filter above."
            } else {
                "No saved plants match this filter yet."
            },
            fontFamily = HomeInterFont,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = HomeColors.TextSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(10.dp))
        TextButton(
            onClick = onReset,
            shape = RoundedCornerShape(HomeDimens.RadiusControl)
        ) {
            Text(
                text = "Reset filters",
                fontFamily = HomeInterFont,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = HomeColors.ForestPrimary
            )
        }
    }
}
