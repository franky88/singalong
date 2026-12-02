package com.singalong.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Lime = Color(0xFFD8FB78)
val Ink = Color(0xFF101512)
val Panel = Color(0xFF1C231E)
val Muted = Color(0xFFADB7AD)

@Composable
fun SingAlongTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Lime, onPrimary = Ink, primaryContainer = Color(0xFF35442A),
            background = Ink, onBackground = Color(0xFFF4F5EF),
            surface = Ink, onSurface = Color(0xFFF4F5EF),
            surfaceVariant = Panel, onSurfaceVariant = Muted,
            outline = Color(0xFF485046), secondary = Color(0xFFE7C7FF),
        ),
        typography = Typography(), content = content,
    )
}
