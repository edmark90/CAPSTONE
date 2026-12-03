package com.example.smartplantcare.ui.theme.screens.homescreen

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import java.io.File

/**
 * Standardized 48x48dp accessible back/close button used across all post-login sub-screens
 * and camera/result overlays, keeping visual chrome consistent and touch targets compliant.
 */
@Composable
fun SubScreenBackButton(
    onClick: () -> Unit,
    contentDescription: String = "Back",
    modifier: Modifier = Modifier,
    darkOverlay: Boolean = false,
    useCloseIcon: Boolean = false
) {
    val icon = if (useCloseIcon) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack
    val visualShape = if (darkOverlay) CircleShape else RoundedCornerShape(HomeDimens.RadiusControl)
    val bgColor = if (darkOverlay) Color.Black.copy(alpha = 0.52f) else HomeColors.SurfaceWhite
    val borderColor = if (darkOverlay) Color.White.copy(alpha = 0.18f) else HomeColors.CardBorder
    val iconTint = if (darkOverlay) Color.White else HomeColors.TextPrimary

    Box(
        modifier = modifier
            .size(HomeDimens.TouchTargetMin)
            .clip(visualShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = visualShape,
            color = bgColor,
            border = BorderStroke(HomeDimens.BorderWidth, borderColor),
            modifier = Modifier.size(HomeDimens.TopBarIconSize)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Unified post-login confirmation / alert dialog using HomeColors, HomeDimens, HomeInterFont,
 * and 48dp minimum button touch targets.
 */
@Composable
fun AppConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String? = "Cancel",
    icon: ImageVector? = null,
    isDestructive: Boolean = false
) {
    val accent = if (isDestructive) HomeColors.AlertRed else HomeColors.ForestPrimary
    val iconBg = if (isDestructive) HomeColors.AlertBg else HomeColors.SoftMint

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HomeColors.SurfaceWhite,
        shape = RoundedCornerShape(HomeDimens.RadiusDialog),
        icon = if (icon != null) {
            {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(HomeDimens.RadiusControl))
                        .background(iconBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        } else null,
        title = {
            Text(
                text = title,
                fontFamily = HomeInterFont,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                color = HomeColors.TextPrimary
            )
        },
        text = {
            Text(
                text = message,
                fontFamily = HomeInterFont,
                fontSize = 14.sp,
                lineHeight = 21.sp,
                color = HomeColors.TextSecondary
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(HomeDimens.RadiusControl),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                modifier = Modifier.defaultMinSize(minHeight = HomeDimens.TouchTargetMin)
            ) {
                Text(
                    text = confirmText,
                    fontFamily = HomeInterFont,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = if (dismissText != null) {
            {
                TextButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(HomeDimens.RadiusControl),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier.defaultMinSize(minHeight = HomeDimens.TouchTargetMin)
                ) {
                    Text(
                        text = dismissText,
                        fontFamily = HomeInterFont,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = HomeColors.TextSecondary
                    )
                }
            }
        } else null
    )
}

/**
 * Shared calm botanical analysis screen used by both Leaf Disease Detection and Plant Identification.
 * Replaces multi-loop neon glow/laser overlays with an uncluttered photo frame, smooth progress bar,
 * and crossfading step status text.
 */
@Composable
fun CalmScanningOverlay(
    imageFile: File?,
    messages: List<String>,
    subtitle: String,
    onCancel: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val safeMessages = remember(messages) {
        if (messages.isEmpty()) listOf("Analyzing plant photo...") else messages
    }
    var messageIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(safeMessages) {
        messageIndex = 0
        if (safeMessages.size > 1) {
            while (true) {
                delay(1400L)
                messageIndex = (messageIndex + 1) % safeMessages.size
            }
        }
    }

    val imageRequest = remember(imageFile) {
        imageFile?.let {
            ImageRequest.Builder(context)
                .data(it)
                .size(640)
                .crossfade(false)
                .build()
        }
    }

    val configuration = LocalConfiguration.current
    val frameSize = if (configuration.screenHeightDp < 640) 196.dp else 236.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(HomeColors.ForestDark)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(frameSize)
                    .clip(RoundedCornerShape(HomeDimens.RadiusHero))
                    .background(HomeColors.HeroGradientStart)
                    .border(
                        width = 1.5.dp,
                        color = HomeColors.MintGlow.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(HomeDimens.RadiusHero)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (imageRequest != null) {
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = "Captured plant photo",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.14f))
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .width(180.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50)),
                    color = HomeColors.MintGlow,
                    trackColor = Color.White.copy(alpha = 0.18f),
                    strokeCap = StrokeCap.Round
                )

                Spacer(modifier = Modifier.height(18.dp))

                Crossfade(
                    targetState = safeMessages[messageIndex],
                    animationSpec = tween(durationMillis = 220),
                    label = "scan_message"
                ) { currentMsg ->
                    Text(
                        text = currentMsg,
                        fontFamily = HomeInterFont,
                        color = Color.White,
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = subtitle,
                    fontFamily = HomeInterFont,
                    color = HomeColors.HeroOnDarkMuted.copy(alpha = 0.78f),
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                safeMessages.indices.forEach { index ->
                    val active = index == messageIndex
                    Box(
                        modifier = Modifier
                            .size(width = if (active) 18.dp else 6.dp, height = 6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (active) HomeColors.MintGlow else Color.White.copy(alpha = 0.28f)
                            )
                    )
                }
            }

            if (onCancel != null) {
                TextButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(HomeDimens.RadiusControl),
                    modifier = Modifier.defaultMinSize(minHeight = HomeDimens.TouchTargetMin)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = HomeInterFont,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = HomeColors.HeroOnDarkMuted
                    )
                }
            }
        }
    }
}
