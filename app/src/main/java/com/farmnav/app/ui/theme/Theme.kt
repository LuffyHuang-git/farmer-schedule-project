package com.farmnav.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp

// 針對 50～60 歲以上使用者於大太陽、農機駕駛艙內高對比大字可視性設計
object FarmColors {
    val FieldGreenDark = Color(0xFF14532D)
    val FieldGreen = Color(0xFF1B7A3D)
    val FieldGreenLight = Color(0xFFDFF5E6)

    val HarvestAmber = Color(0xFFD97706)
    val HarvestAmberLight = Color(0xFFFEF3C7)

    val WorkingBlue = Color(0xFF1D4ED8)
    val WorkingBlueLight = Color(0xFFDBEAFE)

    val AlertRed = Color(0xFFDC2626)
    val AlertRedDark = Color(0xFF991B1B)
    val AlertRedLight = Color(0xFFFEE2E2)

    val NeutralGray = Color(0xFF374151)
    val NeutralLight = Color(0xFFF3F4F6)
    val SurfaceWhite = Color(0xFFFFFFFF)
    val SurfaceBackground = Color(0xFFF5F7FA)
    val InkBlack = Color(0xFF0F172A)

    fun parseHexOrDefault(hex: String?, fallback: Color = HarvestAmber): Color {
        if (hex.isNullOrBlank()) return fallback
        return try {
            Color(android.graphics.Color.parseColor(hex))
        } catch (_: Exception) {
            fallback
        }
    }
}

private val FarmLightColorScheme = lightColorScheme(
    primary = FarmColors.FieldGreenDark,
    onPrimary = Color.White,
    primaryContainer = FarmColors.FieldGreenLight,
    onPrimaryContainer = FarmColors.FieldGreenDark,
    secondary = FarmColors.HarvestAmber,
    onSecondary = Color.White,
    secondaryContainer = FarmColors.HarvestAmberLight,
    onSecondaryContainer = Color(0xFF78350F),
    tertiary = FarmColors.WorkingBlue,
    onTertiary = Color.White,
    tertiaryContainer = FarmColors.WorkingBlueLight,
    onTertiaryContainer = Color(0xFF1E3A8A),
    error = FarmColors.AlertRed,
    onError = Color.White,
    errorContainer = FarmColors.AlertRedLight,
    onErrorContainer = FarmColors.AlertRedDark,
    background = FarmColors.SurfaceBackground,
    onBackground = FarmColors.InkBlack,
    surface = FarmColors.SurfaceWhite,
    onSurface = FarmColors.InkBlack,
    surfaceVariant = FarmColors.NeutralLight,
    onSurfaceVariant = FarmColors.NeutralGray,
    outline = Color(0xFFCBD5E1)
)

// 全站高齡放大字體級距（主標題 24～26sp、正文 18～19sp、按鈕 18sp 粗體）
private val FarmTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.ExtraBold
    ),
    titleLarge = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.ExtraBold
    ),
    titleMedium = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold
    ),
    bodyLarge = TextStyle(
        fontSize = 19.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Medium
    ),
    bodyMedium = TextStyle(
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Medium
    ),
    labelLarge = TextStyle(
        fontSize = 18.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.ExtraBold
    )
)

@Composable
fun FarmNavTheme(content: @Composable () -> Unit) {
    // App 本身已採戶外高對比大字設計，將系統 fontScale 上限鎖定為 1.0f，避免系統調大字體時造成按鈕與卡片文字換行跑版
    val currentDensity = LocalDensity.current
    val clampedDensity = Density(
        density = currentDensity.density,
        fontScale = currentDensity.fontScale.coerceIn(0.85f, 1.0f)
    )
    CompositionLocalProvider(LocalDensity provides clampedDensity) {
        MaterialTheme(
            colorScheme = FarmLightColorScheme,
            typography = FarmTypography,
            content = content
        )
    }
}
