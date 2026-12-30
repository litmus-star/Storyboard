package com.litmus.storyboard.ui

import kotlin.math.max
import kotlin.math.min

/** 그림칸 좌표계의 크기. 화면 크기와 무관하게 저장하므로 작은 칸과 큰 화면에서 같은 그림이 나온다. */
const val CELL_WIDTH = 1600f
const val CELL_HEIGHT = 1000f

private const val MIN_SIDE = 80f
private const val MAX_SIDE = CELL_WIDTH * 8

/** 칸 밖으로 옮겨도 이만큼은 칸 안에 남겨 다시 잡을 수 있게 한다. */
private const val REACHABLE = 100f

/**
 * 컷에 넣은 이미지 한 장. 위치와 크기는 그림칸 좌표이고, 겹침 순서는 목록 순서와 같다.
 * [crop]으로 잘랐다면 위치와 크기는 남은 부분의 것이다.
 */
data class CutImage(
    val id: Long,
    val file: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val crop: Crop = Crop.Full,
) {
    /** 자르지 않았다면 차지했을 자리 */
    val fullWidth get() = width / crop.width
    val fullHeight get() = height / crop.height
    val fullX get() = x - crop.left * fullWidth
    val fullY get() = y - crop.top * fullHeight

    /** 남는 부분의 자리와 배율을 그대로 두고 원본에서 [to]만 보이게 한다. */
    fun croppedTo(to: Crop) = copy(
        x = fullX + to.left * fullWidth,
        y = fullY + to.top * fullHeight,
        width = fullWidth * to.width,
        height = fullHeight * to.height,
        crop = to,
    ).reachable()

    fun contains(px: Float, py: Float) = px >= x && px <= x + width && py >= y && py <= y + height

    fun movedBy(dx: Float, dy: Float) = copy(x = x + dx, y = y + dy).reachable()

    /** 점 ([cx], [cy])를 제자리에 두고 비율을 유지하며 키우거나 줄인다. */
    fun scaledAround(cx: Float, cy: Float, factor: Float): CutImage {
        val longSide = max(width, height)
        val f = (longSide * factor).coerceIn(min(MIN_SIDE, longSide), MAX_SIDE) / longSide
        return copy(
            x = cx + (x - cx) * f,
            y = cy + (y - cy) * f,
            width = width * f,
            height = height * f,
        ).reachable()
    }

    /** 자리와 크기를 유지하며 비율이 다른 이미지로 바꾼다. 자르기는 풀린다. */
    fun replacedBy(file: String, pixelWidth: Int, pixelHeight: Int): CutImage {
        val f = min(width / pixelWidth, height / pixelHeight)
        return centered(id, file, x + width / 2, y + height / 2, pixelWidth * f, pixelHeight * f).reachable()
    }

    private fun reachable(): CutImage {
        val keepX = min(REACHABLE, width)
        val keepY = min(REACHABLE, height)
        return copy(
            x = x.coerceIn(keepX - width, CELL_WIDTH - keepX),
            y = y.coerceIn(keepY - height, CELL_HEIGHT - keepY),
        )
    }

    companion object {
        /**
         * 새 이미지의 첫 자리. 빈 칸에 한 장만 넣으면 칸에 맞춰 가운데 두고,
         * 그 밖에는 [order]번째마다 조금씩 어긋나게 놓아 서로 완전히 가리지 않게 한다.
         */
        fun placed(id: Long, file: String, pixelWidth: Int, pixelHeight: Int, order: Int, alone: Boolean): CutImage {
            val area = if (alone) 1f else 0.55f
            val f = min(CELL_WIDTH * area / pixelWidth, CELL_HEIGHT * area / pixelHeight)
            val step = if (alone) 0 else order % 5 - 2
            val lane = if (alone) 0 else order / 5 % 3
            return centered(
                id,
                file,
                CELL_WIDTH / 2 + step * 150f + lane * 60f,
                CELL_HEIGHT / 2 + step * 90f - lane * 60f,
                pixelWidth * f,
                pixelHeight * f,
            ).reachable()
        }

        private fun centered(id: Long, file: String, cx: Float, cy: Float, width: Float, height: Float) =
            CutImage(id, file, cx - width / 2, cy - height / 2, width, height)
    }
}
