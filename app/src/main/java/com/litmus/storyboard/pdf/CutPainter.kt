package com.litmus.storyboard.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import com.litmus.storyboard.data.ImageEntity
import com.litmus.storyboard.data.ImageFiles
import com.litmus.storyboard.data.StrokeEntity
import com.litmus.storyboard.data.toMark
import com.litmus.storyboard.ink.Drawn
import com.litmus.storyboard.ink.MarkRenderer
import com.litmus.storyboard.ui.CELL_HEIGHT
import com.litmus.storyboard.ui.CELL_WIDTH
import com.litmus.storyboard.ui.Crop
import com.litmus.storyboard.ui.CutImage
import kotlin.math.max

/** 컷 하나의 이미지와 획을 화면과 같은 모양의 비트맵으로 합친다. */
class CutPainter(private val files: ImageFiles) {
    private val renderer = MarkRenderer()
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** 그린 것이 없으면 null. 획만 있으면 메모리를 덜 쓰는 [Bitmap.Config.ALPHA_8]로 돌려준다. */
    fun paint(strokes: List<StrokeEntity>, images: List<ImageEntity>): Bitmap? {
        val ink = if (strokes.isEmpty()) null else inkOf(strokes)
        if (images.isEmpty()) return ink?.extractAlpha()?.also { ink.recycle() }

        // 투명도가 없는 비트맵이라야 PDF에 이미지가 한 번만 들어간다.
        val picture = createBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(picture)
        canvas.drawColor(Color.WHITE)
        images.forEach { drawImage(canvas, it) }
        if (ink != null) {
            canvas.drawBitmap(ink, 0f, 0f, null)
            ink.recycle()
        }
        picture.setHasAlpha(false)
        return picture
    }

    private fun inkOf(strokes: List<StrokeEntity>): Bitmap {
        val bitmap = createBitmap(WIDTH, HEIGHT)
        // 화면에서도 손상된 획은 빼고 보여 준다.
        val marks = strokes.mapNotNull { stroke -> runCatching { Drawn(stroke.id, stroke.toMark()) }.getOrNull() }
        val canvas = Canvas(bitmap)
        val matrix = Matrix().apply { setScale(SCALE, SCALE) }
        canvas.concat(matrix)
        renderer.draw(canvas, marks, matrix)
        return bitmap
    }

    private fun drawImage(canvas: Canvas, entity: ImageEntity) {
        val image = entity.run {
            CutImage(id, file, x, y, width, height, Crop(cropLeft, cropTop, cropRight, cropBottom))
        }
        val side = (max(image.fullWidth, image.fullHeight) * SCALE).toInt().coerceIn(1, MAX_SIDE)
        val bitmap = files.decode(image.file, side) ?: return
        val full = RectF(image.fullX, image.fullY, image.fullX + image.fullWidth, image.fullY + image.fullHeight)
        canvas.withClip(
            RectF(
                image.x * SCALE,
                image.y * SCALE,
                (image.x + image.width) * SCALE,
                (image.y + image.height) * SCALE,
            ),
        ) {
            val to = RectF(full.left * SCALE, full.top * SCALE, full.right * SCALE, full.bottom * SCALE)
            drawBitmap(bitmap, null, to, smooth)
        }
        bitmap.recycle()
    }

    companion object {
        /** A4에 인쇄하면 약 550dpi다. */
        const val WIDTH = 1600
        const val HEIGHT = 1000
        private const val SCALE = WIDTH / CELL_WIDTH
        private const val MAX_SIDE = 3200

        init {
            check(HEIGHT == (CELL_HEIGHT * SCALE).toInt())
        }
    }
}
