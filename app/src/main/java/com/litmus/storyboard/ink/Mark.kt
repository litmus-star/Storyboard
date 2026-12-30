package com.litmus.storyboard.ink

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import kotlin.math.hypot

/** 그림칸에 순서대로 쌓이는 것. 지우개 자국은 자기보다 먼저 그린 획만 지운다. */
sealed interface Mark

class PenMark(val stroke: Stroke) : Mark {
    /** 펜이 지나간 점들의 x와 y */
    val points by lazy {
        val input = StrokeInput()
        FloatArray(stroke.inputs.size * 2) {
            stroke.inputs.populate(it / 2, input)
            if (it % 2 == 0) input.x else input.y
        }
    }
}

/**
 * 지우개가 지나간 자국. 좌표와 굵기는 그림칸 기준이다. 펜을 떼기 전까지만 [append]로 길어진다.
 * 긋는 동안과 저장한 다음에 같은 점들로 같은 모양을 그리므로 손을 뗄 때 모양이 달라지지 않는다.
 */
class EraserMark(val width: Float, points: FloatArray = FloatArray(0)) : Mark {
    private var data = points
    private var size = points.size

    val count get() = size / 2
    val points: FloatArray get() = data.copyOf(size)

    fun x(i: Int) = data[i * 2]
    fun y(i: Int) = data[i * 2 + 1]

    fun append(x: Float, y: Float) {
        // 펜을 거의 움직이지 않는 동안 점이 쌓이지 않게 한다.
        if (count > 0 && hypot(x - x(count - 1), y - y(count - 1)) < MIN_STEP) return
        if (size == data.size) data = data.copyOf(maxOf(64, size * 2))
        data[size++] = x
        data[size++] = y
    }

    /** [line]의 점들을 이은 선에 닿는지. [reach]는 그 선의 굵기로 더 닿는 거리다. */
    fun touches(line: FloatArray, reach: Float): Boolean {
        val far = width / 2 + reach
        if (count == 0 || line.isEmpty() || !boundsMeet(line, far)) return false
        val last = line.size / 2 - 1
        return (0..maxOf(0, count - 2)).any { i ->
            val k = minOf(i + 1, count - 1)
            (0..maxOf(0, last - 1)).any { j ->
                val n = minOf(j + 1, last)
                segmentsMeet(
                    x(i), y(i), x(k), y(k),
                    line[j * 2], line[j * 2 + 1], line[n * 2], line[n * 2 + 1],
                    far,
                )
            }
        }
    }

    private fun boundsMeet(line: FloatArray, far: Float) = (0..1).all { axis ->
        val own = (axis until size step 2).map { data[it] }
        val other = (axis until line.size step 2).map { line[it] }
        own.min() - far <= other.max() && own.max() + far >= other.min()
    }

    /** 더는 바뀌지 않는 앞부분. 길게 문질러도 매 프레임 전체를 다시 만들지 않게 나눠 둔다. */
    private val settled = mutableListOf<Path>()

    /** 레이어에 이미 그려진 획에서 자국이 지나간 자리를 지운다. 비트맵은 다른 스레드에서 그린다. */
    @Synchronized
    fun clearFrom(canvas: Canvas, paint: Paint) {
        paint.strokeWidth = width
        if (count == 0) return
        if (count == 1) {
            canvas.drawPoint(x(0), y(0), paint)
            return
        }
        while ((settled.size + 1) * PIECE <= count - 2) {
            settled += piece(settled.size * PIECE, (settled.size + 1) * PIECE)
        }
        settled.forEach { canvas.drawPath(it, paint) }
        val tail = piece(settled.size * PIECE, count - 2)
        tail.lineTo(x(count - 1), y(count - 1))
        canvas.drawPath(tail, paint)
    }

    /** 이웃한 점의 가운데끼리 곡선으로 잇는다. [from]번째 가운데 점에서 [to]번째 가운데 점까지다. */
    private fun piece(from: Int, to: Int) = Path().apply {
        if (from == 0) {
            moveTo(x(0), y(0))
            lineTo(middle(::x, 0), middle(::y, 0))
        } else {
            moveTo(middle(::x, from), middle(::y, from))
        }
        for (i in from + 1..to) quadTo(x(i), y(i), middle(::x, i), middle(::y, i))
    }

    private inline fun middle(at: (Int) -> Float, i: Int) = (at(i) + at(i + 1)) / 2

    companion object {
        private const val MIN_STEP = 0.5f
        private const val PIECE = 32

        fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            blendMode = BlendMode.CLEAR
        }
    }
}
