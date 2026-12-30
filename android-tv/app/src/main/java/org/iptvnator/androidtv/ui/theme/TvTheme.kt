package org.iptvnator.androidtv.ui.theme

import androidx.compose.material3.MaterialTheme as ComposeMaterialTheme
import androidx.compose.material3.darkColorScheme as composeDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import org.iptvnator.androidtv.core.model.TvThemeId

@Immutable
data class TvPalette(
    val id: TvThemeId,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceFocused: Color,
    val accent: Color,
    val onAccent: Color,
    val focus: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val borderSubtle: Color,
    val danger: Color,
    val success: Color,
    val warning: Color
)

fun tvPaletteFor(themeId: TvThemeId): TvPalette = when (themeId) {
    TvThemeId.GRAPHITE -> TvPalette(
        id = TvThemeId.GRAPHITE,
        background = Color(0xFF0E1117),
        surface = Color(0xFF161B24),
        surfaceElevated = Color(0xFF1F2733),
        surfaceFocused = Color(0xFF283345),
        accent = Color(0xFF38BDF8),
        onAccent = Color(0xFF061622),
        focus = Color(0xFF7DD3FC),
        textPrimary = Color(0xFFF3F6FA),
        textSecondary = Color(0xFFB8C4D4),
        textMuted = Color(0xFF7E8DA3),
        borderSubtle = Color(0xFF2A3444),
        danger = Color(0xFFF87171),
        success = Color(0xFF4ADE80),
        warning = Color(0xFFFBBF24)
    )

    TvThemeId.CATPPUCCIN_MOCHA -> TvPalette(
        id = TvThemeId.CATPPUCCIN_MOCHA,
        background = Color(0xFF11111B),
        surface = Color(0xFF181825),
        surfaceElevated = Color(0xFF1E1E2E),
        surfaceFocused = Color(0xFF313244),
        accent = Color(0xFFCBA6F7),
        onAccent = Color(0xFF11111B),
        focus = Color(0xFFF5E0DC),
        textPrimary = Color(0xFFCDD6F4),
        textSecondary = Color(0xFFBAC2DE),
        textMuted = Color(0xFF7F849C),
        borderSubtle = Color(0xFF313244),
        danger = Color(0xFFF38BA8),
        success = Color(0xFFA6E3A1),
        warning = Color(0xFFF9E2AF)
    )

    TvThemeId.NORD -> TvPalette(
        id = TvThemeId.NORD,
        background = Color(0xFF1B202A),
        surface = Color(0xFF242933),
        surfaceElevated = Color(0xFF2E3440),
        surfaceFocused = Color(0xFF3B4252),
        accent = Color(0xFF88C0D0),
        onAccent = Color(0xFF121820),
        focus = Color(0xFFA3E4EE),
        textPrimary = Color(0xFFECEFF4),
        textSecondary = Color(0xFFD8DEE9),
        textMuted = Color(0xFF8D99AE),
        borderSubtle = Color(0xFF434C5E),
        danger = Color(0xFFBF616A),
        success = Color(0xFFA3BE8C),
        warning = Color(0xFFEBCB8B)
    )

    TvThemeId.MIDNIGHT -> TvPalette(
        id = TvThemeId.MIDNIGHT,
        background = Color(0xFF05070D),
        surface = Color(0xFF0C1220),
        surfaceElevated = Color(0xFF131D31),
        surfaceFocused = Color(0xFF1D2C49),
        accent = Color(0xFF60A5FA),
        onAccent = Color(0xFF040914),
        focus = Color(0xFF93C5FD),
        textPrimary = Color(0xFFF1F5F9),
        textSecondary = Color(0xFFCBD5E1),
        textMuted = Color(0xFF7C8EA8),
        borderSubtle = Color(0xFF1E2D4A),
        danger = Color(0xFFFB7185),
        success = Color(0xFF34D399),
        warning = Color(0xFFFBBF24)
    )
}

val LocalTvPalette = staticCompositionLocalOf { tvPaletteFor(TvThemeId.GRAPHITE) }

private val TvTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 34.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.Bold
    ),
    headlineLarge = TextStyle(
        fontSize = 30.sp,
        lineHeight = 36.sp,
        fontWeight = FontWeight.Bold
    ),
    headlineMedium = TextStyle(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.SemiBold
    ),
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold
    ),
    titleMedium = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium
    ),
    titleSmall = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Medium
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal
    ),
    bodyMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal
    ),
    bodySmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal
    ),
    labelLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold
    ),
    labelMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium
    ),
    labelSmall = TextStyle(
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium
    )
)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun IptvnatorTvTheme(
    themeId: TvThemeId,
    content: @Composable () -> Unit
) {
    val palette = remember(themeId) { tvPaletteFor(themeId) }
    val tvColors = remember(palette) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            secondary = palette.focus,
            onSecondary = palette.onAccent,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            error = palette.danger,
            onError = palette.background,
            border = palette.borderSubtle
        )
    }
    val composeColors = remember(palette) {
        composeDarkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            secondary = palette.focus,
            onSecondary = palette.onAccent,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceElevated,
            onSurfaceVariant = palette.textSecondary,
            error = palette.danger,
            onError = palette.background,
            outline = palette.borderSubtle
        )
    }

    ComposeMaterialTheme(colorScheme = composeColors) {
        MaterialTheme(
            colorScheme = tvColors,
            typography = TvTypography
        ) {
            CompositionLocalProvider(
                LocalTvPalette provides palette,
                content = content
            )
        }
    }
}
