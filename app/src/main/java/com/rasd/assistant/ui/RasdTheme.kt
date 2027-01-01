package com.rasd.assistant.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ثيم Material3 عربي: خط النظام (يدعم العربية)، ألوان هادئة عالية التباين،
// خطوط كبيرة لأن الاستخدام في فصل وبيد واحدة غالبًا.
private val RasdColors = lightColorScheme(
    primary = Color(0xFF146C43),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E9DC),
    onPrimaryContainer = Color(0xFF0B3D26),
    secondary = Color(0xFF8A5A00),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE3B3),
    onSecondaryContainer = Color(0xFF4A3200),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF5F1410),
    background = Color(0xFFF7F5EF),
    onBackground = Color(0xFF1C1B17),
    surface = Color.White,
    onSurface = Color(0xFF1C1B17),
    surfaceVariant = Color(0xFFE7E2D6),
    onSurfaceVariant = Color(0xFF47443B),
    outline = Color(0xFF7A7668)
)

private val RasdTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold,
        fontSize = 32.sp, lineHeight = 40.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold,
        fontSize = 26.sp, lineHeight = 34.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold,
        fontSize = 22.sp, lineHeight = 30.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp, lineHeight = 27.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default, fontSize = 19.sp, lineHeight = 28.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default, fontSize = 17.sp, lineHeight = 25.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold,
        fontSize = 19.sp, lineHeight = 26.sp
    )
)

private val RasdShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp)
)

@Composable
fun RasdTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RasdColors,
        typography = RasdTypography,
        shapes = RasdShapes,
        content = content
    )
}
