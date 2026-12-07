package com.example.smartplantcare.ui.theme.screens.homescreen

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.smartplantcare.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared design tokens and cached helpers for all screens inside the homescreen package.
 * Keeps colors, typography, spacing, and formatting consistent without allocating per-frame objects.
 */
object HomeColors {
    val PageBg = Color(0xFFF6F9F7)
    val SurfaceWhite = Color(0xFFFFFFFF)
    val SoftMint = Color(0xFFEAF4EE)
    val SoftMintStrong = Color(0xFFD7EBE0)
    val CardBorder = Color(0xFFE3ECE6)
    val DividerLine = Color(0xFFE8EFEA)

    val ForestPrimary = Color(0xFF1B4332)
    val ForestDark = Color(0xFF0F291E)
    val ForestMedium = Color(0xFF2D6A4F)
    val HeroGradientStart = Color(0xFF0F3524)
    val HeroGradientMid = Color(0xFF1B4332)
    val HeroGradientEnd = Color(0xFF133A29)
    val EmeraldAccent = Color(0xFF10B981)
    val MintGlow = Color(0xFF34D399)

    val PillTrackBg = Color(0xFFEDF3EF)
    val SubtleSurface = Color(0xFFF8FBF9)

    val TextPrimary = Color(0xFF111827)
    val TextSecondary = Color(0xFF4B5563)
    // WCAG AA compliant (>= 4.5:1 on SurfaceWhite and PageBg)
    val TextMuted = Color(0xFF6B7280)

    val SuccessGreen = Color(0xFF059669)
    val SuccessBg = Color(0xFFECFDF5)

    val AlertRed = Color(0xFFDC2626)
    val AlertBg = Color(0xFFFEF2F2)

    val WarningAmber = Color(0xFFD97706)
    val WarningBg = Color(0xFFFFFBEB)
    // High-contrast dark amber badge fill (>= 7:1 contrast with white text)
    val WarningBadgeBg = Color(0xFF92400E)

    val WaterBlue = Color(0xFF0284C7)
    val WaterBg = Color(0xFFF0F9FF)

    val PlaceholderBg = Color(0xFFEFF3F0)
    // WCAG AA compliant inactive navigation tint (>= 4.5:1 on SurfaceWhite)
    val NavInactive = Color(0xFF64746E)

    // Semantic surface tints & interactive controls
    val SwitchTrackUnchecked = Color(0xFFCDD4CD)
    val CameraFlashActive = Color(0xFFF59E0B)
    val SubtleRedTint = Color(0xFFFFF5F5)
    val SubtleMintTint = Color(0xFFF1F9F4)
    val SubtleBlueTint = Color(0xFFF4FAFF)
    val SlateTrack = Color(0xFFCBD5E1)

    // On-dark botanical hero tokens (hue-tinted rather than flat gray)
    val HeroSurfaceTint = Color(0x16FFFFFF)
    val HeroHairline = Color(0x24FFFFFF)
    val HeroOnDarkMuted = Color(0xFFD1FAE5)
    val HeroStatusErrorText = Color(0xFFFCA5A5)
    val HeroStatusErrorBg = Color(0x33DC2626)
    val HeroWaterAccent = Color(0xFF7DD3FC)
    val HeroLightAccent = Color(0xFFFDE047)
    val HeroTempAccent = Color(0xFFFCA5A5)

    // Semantic chart & crop zone tokens
    val ChartSoil = Color(0xFF10B981)
    val ChartTemp = Color(0xFFE11D48)
    val ChartHumidity = Color(0xFF0284C7)
    val ChartLight = Color(0xFFD97706)
    val ChartTank = Color(0xFF0EA5E9)
    val ChartRain = Color(0xFF4F46E5)
    val ChartChili = Color(0xFFDC2626)
    val ChartEggplant = Color(0xFF7C3AED)

    // Soft radar / pairing rings derived from sage surface palette
    val RadarRingOuter = Color(0xFFE3F2E9)
    val RadarRingMid = Color(0xFFCDE7D7)
    val RadarRingInner = Color(0xFFB5DBC5)

    // ─── Extended brand accents ───────────────────────────────────────────────
    // Adds a second and third hue to the palette so sensor, AI and care surfaces
    // can be differentiated without leaving the botanical identity.
    val Iris = Color(0xFF6D5AE6)
    val IrisBg = Color(0xFFF2EFFF)
    val IrisSoft = Color(0xFFE3DCFF)

    val Sunlight = Color(0xFFF0A81C)
    val SunlightBg = Color(0xFFFFF7E4)

    val Terracotta = Color(0xFFB96A3D)
    val TerracottaBg = Color(0xFFFCF2EA)

    val SkyGlow = Color(0xFF38BDF8)

    // ─── Premium hero build-up (deep botanical gradient + glass layers) ───────
    val HeroDeep = Color(0xFF08231A)
    val HeroRidge = Color(0xFF123B2B)
    val HeroCrest = Color(0xFF1D5540)
    val HeroGlass = Color(0x16FFFFFF)
    val HeroGlassStrong = Color(0x22FFFFFF)
    val HeroGlassBorder = Color(0x2EFFFFFF)
    val HeroIvory = Color(0xFFF4FBF6)
    val HeroMintText = Color(0xFFA7F3D0)

    // Tonal card fills used to keep screens colourful but calm
    val TintCardMint = Color(0xFFF0F8F3)
    val TintCardIris = Color(0xFFF6F3FF)
    val TintCardAmber = Color(0xFFFEF9EE)
}

/** Reusable brand gradients so hero, header and CTA surfaces stay identical. */
object HomeGradients {
    val Hero = Brush.linearGradient(
        colors = listOf(
            HomeColors.HeroDeep,
            HomeColors.HeroRidge,
            HomeColors.HeroCrest
        )
    )

    val HeroSoft = Brush.linearGradient(
        colors = listOf(HomeColors.ForestPrimary, HomeColors.ForestMedium)
    )

    val MintWash = Brush.verticalGradient(
        colors = listOf(HomeColors.SoftMint, HomeColors.SurfaceWhite)
    )

    val MintCard = Brush.linearGradient(
        colors = listOf(HomeColors.TintCardMint, HomeColors.SoftMint)
    )

    val IrisCard = Brush.linearGradient(
        colors = listOf(HomeColors.TintCardIris, HomeColors.IrisBg)
    )

    val AmberCard = Brush.linearGradient(
        colors = listOf(HomeColors.TintCardAmber, HomeColors.SunlightBg)
    )
}

/** Elevation ramp for cards, heroes and floating chrome. */
object HomeElevation {
    val Card = 1.dp
    val CardRaised = 4.dp
    val Hero = 8.dp
}

object HomeDimens {
    /** Unified horizontal screen gutter across all post-login screens. */
    val ScreenHorizontalPadding = 20.dp
    /** Unified top breathing room below status bar. */
    val ScreenTopPadding = 16.dp
    /** Standard spacing between major vertical sections. */
    val SectionSpacing = 18.dp
    /** Standard spacing between sibling cards. */
    val CardSpacing = 12.dp
    /** Extra bottom clearance so scrollable tabs never hide content behind FloatingBottomBar. */
    val BottomBarClearance = 116.dp

    /** Minimum accessible touch target size per Android Material 3 guidelines. */
    val TouchTargetMin = 48.dp
    /** Standard visual container size for top-bar back and action icons inside a 48dp hit box. */
    val TopBarIconSize = 40.dp
    /** Standard hairline border width for light cards and controls. */
    val BorderWidth = 1.dp

    /** Standardized corner radii across cards, dialogs, controls, and inline tags. */
    val RadiusCard = 18.dp
    val RadiusHero = 22.dp
    val RadiusDialog = 22.dp
    val RadiusControl = 12.dp
    val RadiusTag = 8.dp
}

val HomeInterFont = FontFamily(
    Font(R.font.inter_24pt_regular, FontWeight.Normal),
    Font(R.font.inter_24pt_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.interbold, FontWeight.Bold),
    Font(R.font.inter_black, FontWeight.Black)
)

object HomeDateFormatter {
    private val dateFormatter = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
    }

    private val timeFormatter = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("h:mm a", Locale.getDefault())
    }

    fun formatDateTime(timestamp: Long): String {
        val date = Date(timestamp)
        val d = dateFormatter.get()?.format(date).orEmpty()
        val t = timeFormatter.get()?.format(date).orEmpty()
        return "$d • $t"
    }
}
