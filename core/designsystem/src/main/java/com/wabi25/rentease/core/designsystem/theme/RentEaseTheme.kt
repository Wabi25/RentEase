package com.wabi25.rentease.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val RentEaseColorScheme = lightColorScheme(
    primary = Color(0xFF176B4D),
    secondary = Color(0xFF52645A),
    tertiary = Color(0xFF3D6473),
)

@Composable
fun RentEaseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RentEaseColorScheme,
        content = content,
    )
}
