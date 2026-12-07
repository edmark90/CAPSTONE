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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Brush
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
 * Editorial section header used across the home, doctor, settings and history screens.
 * A slim brand accent bar anchors the title, an optional uppercase kicker adds hierarchy,
 * and the trailing action is a mint pill so secondary actions never compete with the title.
 */
@Composable
fun BotanicalSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    kicker: String? = null,
    accent: Color = HomeColors.EmeraldAccent,
    actionLabel: String? = null,
    actionIcon: ImageVector? = Icons.AutoMirrored.Filled.ArrowForward,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 4.dp, height = 26.dp)
                .clip(RoundedCornerShape(50))
                .background(Brush.verticalGradient(listOf(accent, accent.copy(alpha = 0.30f))))
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            if (kicker != null) {
                Text(
                    text = kicker.uppercase(),
                    fontFamily = HomeInterFont,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    color = HomeColors.TextMuted,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(2.dp))
            }
            Text(
                text = title,
                fontFamily = HomeInterFont,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                color = HomeColors.TextPrimary,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                color = HomeColors.SoftMint,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .defaultMinSize(minHeight = 44.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onAction)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = actionLabel,
                        fontFamily = HomeInterFont,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = HomeColors.ForestPrimary,
                        maxLines = 1
                    )
                    if (actionIcon != null) {
                        Icon(
                            imageVector = actionIcon,
                            contentDescription = null,
                            tint = HomeColors.ForestPrimary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact tonal status chip shared by plan cards, zone cards and notification rows.
 * Always pairs a colour with a label so status never relies on colour alone.
 */
@Composable
fun BotanicalPill(
    text: String,
    foreground: Color,
    background: Color,
    modifier: Modifier = Modifier,
    leadingDot: Boolean = true
) {
    Surface(color = background, shape = RoundedCornerShape(50), modifier = modifier) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (leadingDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(foreground)
                )
            }
            Text(
                text = text,
                fontFamily = HomeInterFont,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = foreground,
                maxLines = 1
            )
        }
    }
}

/**
 * Confidence meter used by diagnosis cards and result surfaces.
 * A tinted track plus a rounded progress bar keeps the reading legible at small sizes.
 */
@Composable
fun BotanicalConfidenceMeter(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
    trackColor: Color = HomeColors.SoftMintStrong
) {
    LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        modifier = modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(50)),
        color = color,
        trackColor = trackColor,
        strokeCap = StrokeCap.Round,
        drawStopIndicator = {}
    )
}

/**
 * Branded loading state: a mint badge wrap around the spinner plus a short status line,
 * so slow Firebase reads never look like an unfinished screen.
 */
@Composable
fun BotanicalLoadingState(
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(HomeColors.SoftMint)
                .border(1.dp, HomeColors.SoftMintStrong, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                color = HomeColors.ForestPrimary,
                strokeWidth = 2.5.dp
            )
        }
        Text(
            text = message,
            fontFamily = HomeInterFont,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = HomeColors.TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Branded empty state: gradient icon tile, strong title, supportive copy and an optional
 * primary action. Used wherever a list or a data view can legitimately be empty.
 */
@Composable
fun BotanicalEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    accent: Color = HomeColors.ForestPrimary,
    accentSurface: Color = HomeColors.SoftMint,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        color = HomeColors.SurfaceWhite,
        shape = RoundedCornerShape(HomeDimens.RadiusHero),
        border = BorderStroke(HomeDimens.BorderWidth, HomeColors.CardBorder),
        shadowElevation = HomeElevation.Card,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(accentSurface, HomeColors.SurfaceWhite)))
                    .border(1.dp, accent.copy(alpha = 0.16f), RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                fontFamily = HomeInterFont,
                fontSize = 17.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Bold,
                color = HomeColors.TextPrimary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = message,
                fontFamily = HomeInterFont,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = HomeColors.TextSecondary,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(18.dp))
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(HomeDimens.RadiusControl),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                    modifier = Modifier.defaultMinSize(minHeight = HomeDimens.TouchTargetMin)
                ) {
                    Text(
                        text = actionLabel,
                        fontFamily = HomeInterFont,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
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
