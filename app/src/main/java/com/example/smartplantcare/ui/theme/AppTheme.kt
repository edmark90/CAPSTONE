package com.example.smartplantcare.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * App-wide appearance option. Only the main application is themed; authentication,
 * splash, onboarding and camera surfaces are explicitly scoped back to [DEFAULT].
 */
enum class AppTheme(
    val label: String,
    val description: String,
    val storageValue: String
) {
    DEFAULT(
        label = "Default Theme",
        description = "The original SmartPlantCare appearance",
        storageValue = "default"
    ),
    WARM(
        label = "Warm Theme",
        description = "Warm cream, sage green and muted olive",
        storageValue = "warm"
    );

    companion object {
        fun fromStorage(value: String?): AppTheme =
            entries.firstOrNull { it.storageValue == value } ?: DEFAULT
    }
}

/** Screen-local botanical styling used by the Home and My Plants surfaces. */
data class BotanicalPalette(
    val background: Color,
    val ink: Color,
    val green: Color,
    val muted: Color,
    val border: Color,
    val mint: Color,
    val track: Color,
    val cardSurface: Color,
    val gradientStart: Color,
    val gradientEnd: Color,
    val badgeBackground: Color,
    val offlineDot: Color
)

/**
 * Single source of truth for every themed token in the main application.
 * Semantic status colours (success, warning, error, water, charts) intentionally
 * live outside this palette so they never lose their meaning.
 */
data class HomePalette(
    val pageBg: Color,
    val surfaceWhite: Color,
    val softMint: Color,
    val softMintStrong: Color,
    val cardBorder: Color,
    val dividerLine: Color,
    val forestPrimary: Color,
    val forestDark: Color,
    val forestMedium: Color,
    val emeraldAccent: Color,
    val mintGlow: Color,
    val pillTrackBg: Color,
    val subtleSurface: Color,
    val placeholderBg: Color,
    val navInactive: Color,
    val switchTrackUnchecked: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val tintCardMint: Color,
    val tintCardIris: Color,
    val tintCardAmber: Color,
    val tintedCardBg: Color,
    val tintedCardBorder: Color,
    val unreadTint: Color,
    val overdueTint: Color,
    val heroDeep: Color,
    val heroRidge: Color,
    val heroCrest: Color,
    val heroGradientStart: Color,
    val heroGradientMid: Color,
    val heroGradientEnd: Color,
    val heroIvory: Color,
    val heroMintText: Color,
    val botanical: BotanicalPalette
)

val DefaultBotanicalPalette = BotanicalPalette(
    background = Color(0xFFFAFBFA),
    ink = Color(0xFF080E0B),
    green = Color(0xFF00552A),
    muted = Color(0xFF515B6A),
    border = Color(0xFFE6EAE8),
    mint = Color(0xFFECF8F0),
    track = Color(0xFFE3E5E8),
    cardSurface = Color(0xFFF2F8F4),
    gradientStart = Color(0xFFF8FBF9),
    gradientEnd = Color(0xFFEEF7F1),
    badgeBackground = Color(0xFFDDF2E3),
    offlineDot = Color(0xFF9097A1)
)

val WarmBotanicalPalette = BotanicalPalette(
    background = Color(0xFFF6F2E9),
    ink = Color(0xFF29352B),
    green = Color(0xFF3B5140),
    muted = Color(0xFF5F6559),
    border = Color(0xFFD8D9CC),
    mint = Color(0xFFE5E8D9),
    track = Color(0xFFE9E6D8),
    cardSurface = Color(0xFFF3F1E5),
    gradientStart = Color(0xFFFBF8F0),
    gradientEnd = Color(0xFFF0F0E1),
    badgeBackground = Color(0xFFDCE5D5),
    offlineDot = Color(0xFF7A7F72)
)

val DefaultHomePalette = HomePalette(
    pageBg = Color(0xFFF6F9F7),
    surfaceWhite = Color(0xFFFFFFFF),
    softMint = Color(0xFFEAF4EE),
    softMintStrong = Color(0xFFD7EBE0),
    cardBorder = Color(0xFFE3ECE6),
    dividerLine = Color(0xFFE8EFEA),
    forestPrimary = Color(0xFF1B4332),
    forestDark = Color(0xFF0F291E),
    forestMedium = Color(0xFF2D6A4F),
    emeraldAccent = Color(0xFF10B981),
    mintGlow = Color(0xFF34D399),
    pillTrackBg = Color(0xFFEDF3EF),
    subtleSurface = Color(0xFFF8FBF9),
    placeholderBg = Color(0xFFEFF3F0),
    navInactive = Color(0xFF64746E),
    switchTrackUnchecked = Color(0xFFCDD4CD),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF4B5563),
    textMuted = Color(0xFF6B7280),
    tintCardMint = Color(0xFFF0F8F3),
    tintCardIris = Color(0xFFF6F3FF),
    tintCardAmber = Color(0xFFFEF9EE),
    tintedCardBg = Color(0xFFF2F9F4),
    tintedCardBorder = Color(0xFFCAE6D3),
    unreadTint = Color(0xFFF3FAF6),
    overdueTint = Color(0xFFFFFAFA),
    heroDeep = Color(0xFF08231A),
    heroRidge = Color(0xFF123B2B),
    heroCrest = Color(0xFF1D5540),
    heroGradientStart = Color(0xFF0F3524),
    heroGradientMid = Color(0xFF1B4332),
    heroGradientEnd = Color(0xFF133A29),
    heroIvory = Color(0xFFF4FBF6),
    heroMintText = Color(0xFFA7F3D0),
    botanical = DefaultBotanicalPalette
)

val WarmHomePalette = HomePalette(
    pageBg = Color(0xFFF6F2E9),
    surfaceWhite = Color(0xFFFFFCF6),
    softMint = Color(0xFFE5E8D9),
    softMintStrong = Color(0xFFDCE5D5),
    cardBorder = Color(0xFFD8D9CC),
    dividerLine = Color(0xFFE5E2D4),
    forestPrimary = Color(0xFF3B5140),
    forestDark = Color(0xFF2A3A2E),
    forestMedium = Color(0xFF4F6553),
    emeraldAccent = Color(0xFF63765A),
    mintGlow = Color(0xFFA5B396),
    pillTrackBg = Color(0xFFE9E6D8),
    subtleSurface = Color(0xFFFBF8F0),
    placeholderBg = Color(0xFFECE8DA),
    navInactive = Color(0xFF6B7065),
    switchTrackUnchecked = Color(0xFFCDD0C0),
    textPrimary = Color(0xFF29352B),
    textSecondary = Color(0xFF5F6559),
    textMuted = Color(0xFF6B7065),
    tintCardMint = Color(0xFFEEF2E6),
    tintCardIris = Color(0xFFF2EFE3),
    tintCardAmber = Color(0xFFF5EFE0),
    tintedCardBg = Color(0xFFEEF2E6),
    tintedCardBorder = Color(0xFFCBD4BD),
    unreadTint = Color(0xFFF1F3E8),
    overdueTint = Color(0xFFFAF2EC),
    heroDeep = Color(0xFF22302A),
    heroRidge = Color(0xFF2E4234),
    heroCrest = Color(0xFF3D5442),
    heroGradientStart = Color(0xFF2A3A30),
    heroGradientMid = Color(0xFF3B5140),
    heroGradientEnd = Color(0xFF33473A),
    heroIvory = Color(0xFFFBF8F0),
    heroMintText = Color(0xFFC9D6BC),
    botanical = WarmBotanicalPalette
)

val LocalHomePalette = staticCompositionLocalOf { DefaultHomePalette }

val WarmLightColorScheme = lightColorScheme(
    primary = WarmHomePalette.forestPrimary,
    onPrimary = WarmHomePalette.surfaceWhite,
    primaryContainer = WarmHomePalette.softMintStrong,
    onPrimaryContainer = WarmHomePalette.textPrimary,
    inversePrimary = Color(0xFFB8C7AC),
    secondary = Color(0xFF66795B),
    onSecondary = WarmHomePalette.surfaceWhite,
    secondaryContainer = WarmHomePalette.softMint,
    onSecondaryContainer = WarmHomePalette.textPrimary,
    tertiary = WarmHomePalette.mintGlow,
    onTertiary = WarmHomePalette.textPrimary,
    tertiaryContainer = WarmHomePalette.softMintStrong,
    onTertiaryContainer = WarmHomePalette.textPrimary,
    background = WarmHomePalette.pageBg,
    onBackground = WarmHomePalette.textPrimary,
    surface = WarmHomePalette.surfaceWhite,
    onSurface = WarmHomePalette.textPrimary,
    surfaceVariant = WarmHomePalette.softMint,
    onSurfaceVariant = WarmHomePalette.textSecondary,
    surfaceTint = WarmHomePalette.forestPrimary,
    // Explicit warm neutrals so sheets, menus, dialogs and snackbars never fall
    // back to Material's default lavender-derived container tones.
    surfaceDim = Color(0xFFE9E4D6),
    surfaceBright = Color(0xFFFFFCF6),
    surfaceContainerLowest = Color(0xFFFFFCF6),
    surfaceContainerLow = Color(0xFFFBF8F0),
    surfaceContainer = Color(0xFFF5F1E6),
    surfaceContainerHigh = Color(0xFFEFEBDD),
    surfaceContainerHighest = Color(0xFFE9E5D6),
    inverseSurface = Color(0xFF2F3B32),
    inverseOnSurface = Color(0xFFF2EFE4),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = WarmHomePalette.cardBorder,
    outlineVariant = Color(0xFFE3E3D6),
    scrim = Color.Black
)

/** Applies the selected theme to the main application only. */
@Composable
fun SmartPlantCareAppTheme(
    appTheme: AppTheme,
    content: @Composable () -> Unit
) {
    val palette = if (appTheme == AppTheme.WARM) WarmHomePalette else DefaultHomePalette
    val colorScheme = if (appTheme == AppTheme.WARM) WarmLightColorScheme else DefaultLightColorScheme

    CompositionLocalProvider(LocalHomePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = PlantCareTypography,
            content = content
        )
    }
}

/**
 * Forces the original SmartPlantCare appearance inside the currently themed tree.
 * Used for camera, image capture and authentication surfaces.
 */
@Composable
fun DefaultAppearanceScope(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalHomePalette provides DefaultHomePalette) {
        MaterialTheme(
            colorScheme = DefaultLightColorScheme,
            typography = PlantCareTypography,
            content = content
        )
    }
}
