package com.litmus.storyboard.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.util.LruCache
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withMatrix
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.litmus.storyboard.ui.CELL_HEIGHT
import com.litmus.storyboard.ui.CELL_WIDTH
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/** [marks]까지 그려 둔 그림 */
class RenderedMarks(val bitmap: Bitmap, val marks: List<Drawn<Mark>>) {
    private val last = marks.last().id

    /** 이 그림을 그린 다음에 더해진 자국. 이 그림 위에 덧그리면 된다. */
    fun newer(all: List<Drawn<Mark>>) = all.takeLastWhile { it.id > last }

    /** 실행 취소로 그림 속의 자국이 없어졌으면 false */
    fun isStartOf(all: List<Drawn<Mark>>) = all.size >= marks.size && all[marks.lastIndex].id == last
}

/**
 * 획과 지우개 자국을 그린다. 자국이 적으면 화면에 바로 그리고, 많으면 뒤에서 비트맵으로 그려 두어
 * 스크롤하거나 확대하거나 이어서 그릴 때 수백 개를 매번 다시 그리지 않게 한다.
 */
class MarkRenderer {
    private val direct = CanvasStrokeRenderer.create()
    private val directEraser = EraserMark.paint()

    /** 메시를 못 그리는 비트맵에는 Ink가 같은 외곽선을 경로로 그린다. 화면과 다른 스레드라서 따로 둔다. */
    private val software = CanvasStrokeRenderer.create()
    private val softwareEraser = EraserMark.paint()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val dispatcher = Dispatchers.Default.limitedParallelism(1)
    private val cache = object : LruCache<Long, RenderedMarks>(CACHE_BYTES) {
        override fun sizeOf(key: Long, value: RenderedMarks) = value.bitmap.allocationByteCount
    }

    fun cached(cutId: Long): RenderedMarks? = cache[cutId]

    /** [canvas]에는 [matrix]가 이미 적용돼 있어야 한다. */
    fun draw(canvas: Canvas, marks: List<Drawn<Mark>>, matrix: Matrix) =
        marks.forEach { draw(canvas, it.mark, matrix, direct, directEraser) }

    /** [previous]에서 이어 그릴 수 있으면 더해진 자국만 그린다. */
    suspend fun render(
        cutId: Long,
        all: List<Drawn<Mark>>,
        width: Int,
        previous: RenderedMarks?,
    ): RenderedMarks = withContext(dispatcher) {
        val base = previous?.takeIf { it.bitmap.width == width && it.isStartOf(all) }
        val bitmap = base?.bitmap?.copy(Bitmap.Config.ARGB_8888, true)
            ?: createBitmap(width, (width * CELL_HEIGHT / CELL_WIDTH).roundToInt())
        val scale = width / CELL_WIDTH
        val matrix = Matrix().apply { setScale(scale, scale) }
        Canvas(bitmap).withMatrix(matrix) {
            all.drop(base?.marks?.size ?: 0).forEach {
                coroutineContext.ensureActive()
                draw(this, it.mark, matrix, software, softwareEraser)
            }
        }
        bitmap.prepareToDraw()
        RenderedMarks(bitmap, all).also { cache.put(cutId, it) }
    }

    private fun draw(
        canvas: Canvas,
        mark: Mark,
        matrix: Matrix,
        renderer: CanvasStrokeRenderer,
        eraser: android.graphics.Paint,
    ) = when (mark) {
        is PenMark -> renderer.draw(canvas, mark.stroke, matrix)
        is EraserMark -> mark.clearFrom(canvas, eraser)
    }

    companion object {
        /** 자국이 이보다 많은 컷은 비트맵으로 그려 둔다. */
        const val MANY = 40

        /** 비트맵 위에 바로 덧그릴 자국의 수. 넘으면 비트맵에 합친다. */
        const val PENDING = 16

        private const val CACHE_BYTES = 128 * 1024 * 1024
    }
}
