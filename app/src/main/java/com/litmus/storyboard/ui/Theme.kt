package com.litmus.storyboard.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color.Black
val Paper = Color.White
val Muted = Color(0xFF666666)

private val colors = lightColorScheme(
    primary = Ink,
    onPrimary = Paper,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    onSurfaceVariant = Ink,
    surfaceContainer = Paper,
    surfaceContainerHigh = Paper,
)

/** 인쇄 양식과 같은 흑백 화면. 기기의 다크 모드와 관계없이 흰 종이를 유지한다. */
@Composable
fun StoryboardTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
