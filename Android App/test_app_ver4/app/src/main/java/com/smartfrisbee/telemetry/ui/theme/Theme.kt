package com.smartfrisbee.telemetry.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.smartfrisbee.telemetry.model.DiscState

@Immutable
data class StatusBadgeColors(
    val container: Color,
    val content: Color,
    val accent: Color,
)

@Immutable
data class TelemetryColors(
    val disconnected: StatusBadgeColors,
    val idle: StatusBadgeColors,
    val inFlight: StatusBadgeColors,
    val staticWait: StatusBadgeColors,
    val transferReady: StatusBadgeColors,
    val transferring: StatusBadgeColors,
    val calibrating: StatusBadgeColors,
    val unknown: StatusBadgeColors,
    val handoverFill: Color,
    val handoverBorder: Color,
    val staticRegionFill: Color,
    val chartAxis: Color,
    val chartGrid: Color,
) {
    fun badgeFor(isConnected: Boolean, state: DiscState?): StatusBadgeColors =
        if (!isConnected) {
            disconnected
        } else {
            when (state) {
                DiscState.IDLE -> idle
                DiscState.IN_FLIGHT -> inFlight
                DiscState.STATIC_WAIT -> staticWait
                DiscState.TRANSFER_READY -> transferReady
                DiscState.TRANSFERRING -> transferring
                DiscState.CALIBRATING_IMU,
                DiscState.CALIBRATING_MAG -> calibrating
                DiscState.UNKNOWN -> unknown
                null -> idle
            }
        }
}

private val LightTelemetryColors = TelemetryColors(
    disconnected = StatusBadgeColors(
        container = Color(0xFFE2E8F0),
        content = Color(0xFF475569),
        accent = Color(0xFF64748B),
    ),
    idle = StatusBadgeColors(
        container = Color(0xFFE5E7EB),
        content = Color(0xFF374151),
        accent = Color(0xFF6B7280),
    ),
    inFlight = StatusBadgeColors(
        container = Color(0xFFFEF3C7),
        content = Color(0xFF92400E),
        accent = Color(0xFFD97706),
    ),
    staticWait = StatusBadgeColors(
        container = Color(0xFFDBEAFE),
        content = Color(0xFF1E40AF),
        accent = Color(0xFF2563EB),
    ),
    transferReady = StatusBadgeColors(
        container = Color(0xFFDCFCE7),
        content = Color(0xFF166534),
        accent = Color(0xFF16A34A),
    ),
    transferring = StatusBadgeColors(
        container = Color(0xFFCCFBF1),
        content = Color(0xFF115E59),
        accent = Color(0xFF0D9488),
    ),
    calibrating = StatusBadgeColors(
        container = Color(0xFFEDE9FE),
        content = Color(0xFF5B21B6),
        accent = Color(0xFF7C3AED),
    ),
    unknown = StatusBadgeColors(
        container = Color(0xFFF1F5F9),
        content = Color(0xFF475569),
        accent = Color(0xFF64748B),
    ),
    handoverFill = Color(0x38FFB300),
    handoverBorder = Color(0x99FFB300),
    staticRegionFill = Color(0x1E64748B),
    chartAxis = Color(0xFF475569),
    chartGrid = Color(0xFFCBD5E1),
)

private val DarkTelemetryColors = TelemetryColors(
    disconnected = StatusBadgeColors(
        container = Color(0xFF1E293B),
        content = Color(0xFFCBD5E1),
        accent = Color(0xFF94A3B8),
    ),
    idle = StatusBadgeColors(
        container = Color(0xFF334155),
        content = Color(0xFFE2E8F0),
        accent = Color(0xFF94A3B8),
    ),
    inFlight = StatusBadgeColors(
        container = Color(0xFF78350F),
        content = Color(0xFFFDE68A),
        accent = Color(0xFFFBBF24),
    ),
    staticWait = StatusBadgeColors(
        container = Color(0xFF1E3A8A),
        content = Color(0xFFBFDBFE),
        accent = Color(0xFF60A5FA),
    ),
    transferReady = StatusBadgeColors(
        container = Color(0xFF14532D),
        content = Color(0xFFBBF7D0),
        accent = Color(0xFF4ADE80),
    ),
    transferring = StatusBadgeColors(
        container = Color(0xFF134E4A),
        content = Color(0xFF99F6E4),
        accent = Color(0xFF2DD4BF),
    ),
    calibrating = StatusBadgeColors(
        container = Color(0xFF4C1D95),
        content = Color(0xFFDDD6FE),
        accent = Color(0xFFA78BFA),
    ),
    unknown = StatusBadgeColors(
        container = Color(0xFF1E293B),
        content = Color(0xFFCBD5E1),
        accent = Color(0xFF64748B),
    ),
    handoverFill = Color(0x38FBBF24),
    handoverBorder = Color(0x99FBBF24),
    staticRegionFill = Color(0x2894A3B8),
    chartAxis = Color(0xFF94A3B8),
    chartGrid = Color(0xFF334155),
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF006A60),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF00201C),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF451A03),
    background = Color(0xFFF4F6F9),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF334155),
    outline = Color(0xFF94A3B8),
    outlineVariant = Color(0xFFCBD5E1),
    error = Color(0xFFB91C1C),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF93C5FD),
    onPrimary = Color(0xFF041E49),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF00201C),
    secondaryContainer = Color(0xFF134E4A),
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF451A03),
    tertiaryContainer = Color(0xFF78350F),
    onTertiaryContainer = Color(0xFFFEF3C7),
    background = Color(0xFF0B1120),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF111827),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFCBD5E1),
    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFF334155),
    error = Color(0xFFFCA5A5),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFEE2E2),
)

private val SmartFrisbeeTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.Bold,
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
    ),
)

val TabularNumeralStyle: TextStyle = TextStyle(
    fontFeatureSettings = "tnum",
)

val LocalTelemetryColors = staticCompositionLocalOf { LightTelemetryColors }

@Composable
fun SmartFrisbeeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val telemetryColors = if (darkTheme) DarkTelemetryColors else LightTelemetryColors

    CompositionLocalProvider(LocalTelemetryColors provides telemetryColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SmartFrisbeeTypography,
            content = content,
        )
    }
}

object SmartFrisbeeTheme {
    val telemetryColors: TelemetryColors
        @Composable get() = LocalTelemetryColors.current
}
