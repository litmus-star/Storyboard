package com.litmus.storyboard.ink

import android.graphics.Matrix
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.core.graphics.withMatrix
import androidx.core.graphics.withScale
import com.litmus.storyboard.ui.CELL_WIDTH
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** 확대하는 동안에는 그려 둔 그림을 늘여 보여 주고, 크기가 이만큼 그대로이면 새로 그린다. */
private const val RESIZE_SETTLE_MS = 150L

/** 완성된 획을 그리고, 자기 위치를 [zones]에 알려 펜 입력을 받는 그림칸. */
@Composable
fun InkCanvas(
    cutId: Long,
    marks: () -> List<Drawn<Mark>>,
    /** 지금 긋고 있어서 아직 [marks]에 없는 지우개 자국 */
    erasing: () -> List<EraserMark>,
    zones: InkZones,
    renderer: MarkRenderer,
    modifier: Modifier = Modifier,
) {
    val key = remember { Any() }
    DisposableEffect(key) {
        onDispose { zones.remove(key) }
    }
    val matrix = remember { Matrix() }
    val eraser = remember { EraserMark.paint() }
    val rendered = rememberRendered(cutId, marks, renderer)
    Canvas(
        modifier
            .onSizeChanged { rendered.width = it.width }
            .onGloballyPositioned { coordinates ->
                // 확대하는 동안에는 늘여서 그리므로 배치한 크기가 아니라 화면에 보이는 크기를 잰다.
                val topLeft = coordinates.positionInRoot()
                val end = coordinates.localToRoot(Offset(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()))
                val full = RectF(topLeft.x, topLeft.y, end.x, end.y)
                zones.put(key, InkZone(cutId, full, coordinates.boundsInRoot().toRectF()))
            }
            // 긋는 중인 지우개 자국만 매 프레임 그리고, 이미 있는 자국은 아래 레이어를 다시 쓴다.
            .graphicsLayer {
                compositingStrategy =
                    if (erasing().isEmpty()) CompositingStrategy.Auto else CompositingStrategy.Offscreen
            }
            .clipToBounds()
            .drawWithContent {
                drawContent()
                val trails = erasing()
                if (trails.isEmpty()) return@drawWithContent
                val scale = size.width / CELL_WIDTH
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.withScale(scale, scale) { trails.forEach { it.clearFrom(this, eraser) } }
                }
            }
            // 지우개는 이 레이어에 그린 획만 지운다. 아래에 있는 이미지와 종이는 다른 레이어라 그대로다.
            .graphicsLayer {
                // 비트맵은 이미 지운 결과라서, 그 위에 바로 그릴 지우개 자국이 있을 때만 레이어가 필요하다.
                val own = rendered.pending(marks()).any { it.mark is EraserMark }
                compositingStrategy = if (own) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .clipToBounds(),
    ) {
        val scale = size.width / CELL_WIDTH
        matrix.setScale(scale, scale)
        val all = marks()
        val picture = if (all.size > MarkRenderer.MANY) rendered.latest else null
        if (picture != null) drawBitmap(picture.bitmap, Rect(Offset.Zero, size))
        val rest = rendered.pending(all)
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.withMatrix(matrix) { renderer.draw(this, rest, matrix) }
        }
    }
}

private class Rendered(initial: RenderedMarks?) {
    var width by mutableIntStateOf(0)
    var latest by mutableStateOf(initial)

    /**
     * 화면에 바로 그릴 자국. 자국이 많은데 비트맵이 아직 없으면 준비되는 대로 나타나게 비워 둔다.
     * 수백 개를 바로 그리면 화면이 멈춘다.
     */
    fun pending(all: List<Drawn<Mark>>) =
        if (all.size > MarkRenderer.MANY) latest?.newer(all).orEmpty() else all
}

/** 자국이 많은 컷의 비트맵을 칸 크기와 자국에 맞춰 계속 새로 준비한다. */
@Composable
private fun rememberRendered(cutId: Long, marks: () -> List<Drawn<Mark>>, renderer: MarkRenderer): Rendered {
    val rendered = remember(cutId) { Rendered(renderer.cached(cutId)) }
    val current by rememberUpdatedState(marks)
    LaunchedEffect(rendered) {
        snapshotFlow { current() to rendered.width }.collectLatest { (all, width) ->
            if (width == 0 || all.size <= MarkRenderer.MANY) return@collectLatest
            val old = rendered.latest
            val fits = old != null && old.bitmap.width == width
            if (fits && old!!.isStartOf(all) && old.newer(all).size <= MarkRenderer.PENDING) return@collectLatest
            if (old != null && !fits) delay(RESIZE_SETTLE_MS)
            rendered.latest = renderer.render(cutId, all, width, old)
        }
    }
    return rendered
}

private fun Rect.toRectF() = RectF(left, top, right, bottom)
