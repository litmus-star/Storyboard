package com.litmus.storyboard.ink

import android.graphics.Color
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes

private val penFamily by lazy { StockBrushes.pressurePen() }

fun penBrush(size: Float, color: Int = Color.BLACK): Brush =
    Brush.createWithColorIntArgb(penFamily, color, size, epsilon = 0.1f)
