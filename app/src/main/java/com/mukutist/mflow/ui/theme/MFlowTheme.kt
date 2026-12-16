package com.mukutist.mflow.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mukutist.mflow.model.NodeCategory

object MFlowColors {
    val CanvasBg = Color(0xFF0F172A)
    val GridDot = Color(0xFF1E293B)
    val SurfaceElevated = Color(0xFF162033)
    val NodeCard = Color(0xFF1E293B)
    val NodeBorder = Color(0xFF334766)
    val SoftBlue = Color(0xFF60A5FA)
    val SoftIndigo = Color(0xFF818CF8)
    val WireIceBlue = Color(0xFF7DD3FC)
    val TextPrimary = Color(0xFFE2E8F0)
    val TextMuted = Color(0xFF94A3B8)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Error = Color(0xFFF87171)

    fun categoryAccent(category: NodeCategory): Color = when (category) {
        NodeCategory.TRIGGERS -> Color(0xFF38BDF8)
        NodeCategory.FILES -> Color(0xFF60A5FA)
        NodeCategory.HTTP -> Color(0xFF818CF8)
        NodeCategory.LOGIC -> Color(0xFFA78BFA)
        NodeCategory.DATA -> Color(0xFF7DD3FC)
        NodeCategory.ANDROID -> Color(0xFF34D399)
        NodeCategory.TELEGRAM -> Color(0xFF229ED9)
    }
}

private val SoftBlueColorScheme = darkColorScheme(
    primary = MFlowColors.SoftBlue,
    onPrimary = Color(0xFF082032),
    primaryContainer = Color(0xFF1D3557),
    onPrimaryContainer = MFlowColors.TextPrimary,
    secondary = MFlowColors.SoftIndigo,
    onSecondary = Color(0xFF0F172A),
    secondaryContainer = Color(0xFF253252),
    onSecondaryContainer = MFlowColors.TextPrimary,
    tertiary = MFlowColors.WireIceBlue,
    background = MFlowColors.CanvasBg,
    onBackground = MFlowColors.TextPrimary,
    surface = MFlowColors.SurfaceElevated,
    onSurface = MFlowColors.TextPrimary,
    surfaceVariant = MFlowColors.NodeCard,
    onSurfaceVariant = MFlowColors.TextMuted,
    outline = MFlowColors.NodeBorder,
    error = MFlowColors.Error,
)

private val MFlowTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

private val MFlowShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
)

@Composable
fun MFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SoftBlueColorScheme,
        typography = MFlowTypography,
        shapes = MFlowShapes,
        content = content,
    )
}
