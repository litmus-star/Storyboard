package com.litmus.storyboard.data

import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import com.litmus.storyboard.ink.EraserMark
import com.litmus.storyboard.ink.Mark
import com.litmus.storyboard.ink.PenMark
import com.litmus.storyboard.ink.penBrush
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

fun Mark.toEntity(id: Long, cutId: Long): StrokeEntity = when (this) {
    is PenMark -> {
        val bytes = ByteArrayOutputStream()
        stroke.inputs.encode(bytes)
        StrokeEntity(id, cutId, stroke.brush.colorIntArgb, stroke.brush.size, bytes.toByteArray())
    }
    is EraserMark -> {
        val points = points
        val bytes = ByteBuffer.allocate(points.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asFloatBuffer().put(points)
        StrokeEntity(id, cutId, color = 0, size = width, inputs = bytes.array(), eraser = true)
    }
}

fun StrokeEntity.toMark(): Mark {
    if (!eraser) return PenMark(Stroke(penBrush(size, color), StrokeInputBatch.decode(ByteArrayInputStream(inputs))))
    val points = FloatArray(inputs.size / Float.SIZE_BYTES)
    ByteBuffer.wrap(inputs).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(points)
    return EraserMark(size, points)
}
