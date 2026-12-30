package com.litmus.storyboard.ui

import kotlin.math.max
import kotlin.math.min

/** 이보다 작게는 자르지 않는다. 원본의 변에 대한 비율이다. */
private const val MIN_CROP = 0.05f

/** 원본 이미지에서 보여 줄 영역. 원본의 폭과 높이를 1로 본 비율이다. */
data class Crop(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top

    /** [grip]을 원본에 대한 비율로 [dx], [dy]만큼 끈 결과. */
    fun dragged(grip: CropGrip, dx: Float, dy: Float): Crop {
        if (grip == CropGrip.Whole) {
            val x = dx.coerceIn(-left, max(-left, 1 - right))
            val y = dy.coerceIn(-top, max(-top, 1 - bottom))
            return Crop(left + x, top + y, right + x, bottom + y)
        }
        return Crop(
            left = if (grip.left) max(0f, min(left + dx, right - MIN_CROP)) else left,
            top = if (grip.top) max(0f, min(top + dy, bottom - MIN_CROP)) else top,
            right = if (grip.right) min(1f, max(right + dx, left + MIN_CROP)) else right,
            bottom = if (grip.bottom) min(1f, max(bottom + dy, top + MIN_CROP)) else bottom,
        )
    }

    companion object {
        val Full = Crop(0f, 0f, 1f, 1f)
    }
}

/** 자르는 틀에서 잡은 곳. 함께 움직일 변을 나타낸다. */
data class CropGrip(
    val left: Boolean = false,
    val top: Boolean = false,
    val right: Boolean = false,
    val bottom: Boolean = false,
) {
    companion object {
        val Whole = CropGrip(left = true, top = true, right = true, bottom = true)
    }
}
