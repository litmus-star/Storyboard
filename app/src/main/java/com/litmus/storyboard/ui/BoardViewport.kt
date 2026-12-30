package com.litmus.storyboard.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MIN_SCALE = 0.5f
private const val MAX_SCALE = 4f

/** 목록의 [index]번째 줄 위쪽에서 [offset]픽셀 내려간 곳이 화면 맨 위에 온다. */
data class ListPosition(val index: Int, val offset: Float)

/**
 * 표를 보는 배율과 위치. 가로는 [pageLeft], 세로는 목록의 스크롤로 정한다.
 * 확대하는 동안에는 이미 배치한 표를 [stretch]만큼 늘여 보여 주고, 손을 떼면 [layoutScale]을 밀도에 곱해
 * 한 번만 다시 배치한다. 그래서 확대가 끝나면 선과 글자가 선명하고 펜 좌표도 그대로 맞는다.
 */
@Stable
class BoardViewport(val list: LazyListState, scale: Float = 1f, left: Float = 0f) {
    /** 지금 보이는 배율 */
    var scale by mutableFloatStateOf(scale)
        private set

    /** 표를 배치한 배율 */
    var layoutScale by mutableFloatStateOf(scale)
        private set
    val stretch get() = scale / layoutScale

    private var left by mutableFloatStateOf(left)

    /** 화면 폭(px)과 1배일 때 열 제목의 높이(px). 배치할 때 알려 준다. */
    var width by mutableFloatStateOf(0f)
    var baseHeaderHeight = 0f

    /** 열 제목까지 넣은 높이, 1배일 때 컷 한 줄의 높이와 마지막 컷 아래의 높이(px), 컷 줄의 수 */
    var height by mutableFloatStateOf(0f)
    var baseRowHeight by mutableFloatStateOf(0f)
    var baseFooterHeight by mutableFloatStateOf(0f)
    var rowCount by mutableIntStateOf(0)

    /** 줄마다 픽셀에 맞춰 배치되므로 반올림한 높이를 써야 컷이 많아도 어긋나지 않는다. */
    private val rowHeight get() = (baseRowHeight * layoutScale).roundToInt().toFloat()
    private val contentHeight get() = rowCount * rowHeight + baseFooterHeight * layoutScale

    val headerHeight get() = baseHeaderHeight * scale
    private val pageWidth get() = width * scale

    val pageLeft: Float
        get() = if (pageWidth <= width) (width - pageWidth) / 2 else left.coerceIn(width - pageWidth, 0f)

    /**
     * 새 배율이나 새 순서로 다시 구성한 다음에 적용할 목록 위치. 바로 적용하면 이전 크기로
     * 배치하면서 위치가 다듬어져 확대 중심이 조금씩 어긋난다.
     */
    var pending by mutableStateOf<ListPosition?>(null)
        private set

    /** 확대하는 동안의 정확한 세로 위치(배치한 크기 기준). 목록은 픽셀 단위로만 움직이므로 따로 기억한다. */
    private var zoomOffset by mutableStateOf<Float?>(null)

    /** 목록이 픽셀에 맞추느라 [zoomOffset]에서 벗어난 만큼. 그릴 때 채운다. */
    var residue by mutableFloatStateOf(0f)
        private set

    private fun position() = pending
        ?: ListPosition(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset.toFloat())

    /** 표 맨 위에서 지금 보이는 곳까지의 거리(배치한 크기 기준) */
    private fun contentOffset() = zoomOffset ?: position().let { it.index * rowHeight + it.offset }

    /** 보이는 줄로 어림하지 않고 전체 높이를 계산하므로 스크롤해도 막대 길이가 흔들리지 않는다. */
    val verticalExtent
        get() = ScrollExtent(contentOffset() * stretch, height - headerHeight, contentHeight * stretch)

    val horizontalExtent get() = ScrollExtent(-pageLeft, width, pageWidth)

    fun scrollToY(offset: Float) {
        if (rowHeight <= 0f) return
        val index = (offset / rowHeight).toInt().coerceIn(0, rowCount)
        list.requestScrollToItem(index, (offset - index * rowHeight).roundToInt())
    }

    fun scrollToX(offset: Float) {
        left = -offset
    }

    /** 줄 순서가 바뀌어도 지금 보는 자리를 지킨다. 그러지 않으면 목록이 맨 위 줄을 따라 움직인다. */
    fun hold() {
        pending = position()
    }

    /** [index]번째 줄이 목록 위에서 [top]픽셀 내려간 곳에 오게 한다. */
    fun place(index: Int, top: Float) {
        pending = ListPosition(index, -top)
    }

    /** 내용을 옆으로 옮기고 실제로 움직인 거리를 돌려준다. */
    fun panX(delta: Float): Float {
        val before = pageLeft
        if (pageWidth > width) left = (before + delta).coerceIn(width - pageWidth, 0f)
        return pageLeft - before
    }

    /** 내용을 위아래로 옮기고 실제로 움직인 거리를 돌려준다. */
    fun panY(delta: Float): Float {
        val waiting = pending ?: return -list.dispatchRawDelta(-delta)
        pending = waiting.copy(offset = waiting.offset - delta)
        return delta
    }

    /** 내용을 손가락을 따라 옮긴다. */
    fun panBy(delta: Offset) {
        if (zoomOffset != null) return zoomTo(scale, Offset.Zero, delta)
        panX(delta.x)
        panY(delta.y)
    }

    /** 손을 뗀 뒤에도 이어지는 움직임. 관성 스크롤이거나 배율이나 위치를 바꾸는 중이다. */
    private var motion: Job? = null

    fun move(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit) {
        stop()
        motion = scope.launch(block = block)
    }

    /** 보이는 자리에서 바로 세우고, 움직이던 중이었는지 돌려준다. */
    fun stop(): Boolean {
        val moving = motion?.isActive == true
        motion?.cancel()
        motion = null
        commitZoom()
        return moving
    }

    /** 화면 가운데를 그대로 두고 부드럽게 [target]배로 바꾼다. */
    fun changeScale(scope: CoroutineScope, target: Float) = move(scope) {
        val center = Offset(width / 2, height / 2)
        val start = scale
        animate(0f, 1f, animationSpec = tween(220)) { progress, _ ->
            zoomTo(if (progress >= 1f) target else start * (target / start).pow(progress), center, center)
        }
        commitZoom()
    }

    /** [from]에 보이던 지점이 [to]에 오도록 확대하거나 축소한다. 끝나면 [commitZoom]을 불러야 한다. */
    fun zoomBy(factor: Float, from: Offset, to: Offset) = zoomTo(scale * factor, from, to)

    private fun zoomTo(newScale: Float, from: Offset, to: Offset) {
        val target = newScale.coerceIn(MIN_SCALE, MAX_SCALE)
        if (rowHeight <= 0f || (target == scale && from == to)) return
        val x = (from.x - pageLeft) / scale
        val y = contentOffset() + (from.y - headerHeight) / stretch
        scale = target
        left = to.x - x * scale
        left = pageLeft
        val end = (contentHeight - (height - headerHeight) / stretch).coerceAtLeast(0f)
        val offset = (y - (to.y - headerHeight) / stretch).coerceIn(0f, end)
        val index = (offset / rowHeight).toInt().coerceIn(0, rowCount)
        val inRow = offset - index * rowHeight
        zoomOffset = offset
        residue = inRow - inRow.roundToInt()
        pending = null
        list.requestScrollToItem(index, inRow.roundToInt())
    }

    /** 늘여 보이던 표를 지금 배율로 다시 배치한다. */
    fun commitZoom() {
        val offset = zoomOffset ?: return
        val rows = offset / rowHeight
        layoutScale = scale
        zoomOffset = null
        residue = 0f
        val index = rows.toInt().coerceIn(0, rowCount)
        pending = ListPosition(index, (rows - index) * rowHeight)
    }

    /** 1배 근처에서 손을 떼면 정확히 1배로 맞춘다. */
    fun settle(around: Offset) {
        if (scale != 1f && abs(scale - 1f) < 0.05f) zoomTo(1f, around, around)
        commitZoom()
    }

    /** 정해 둔 위치가 목록에 적용될 때까지 기다린다. */
    suspend fun awaitPlaced() {
        snapshotFlow { pending }.first { it == null }
    }

    /** [index]번째 줄이 거의 보이지 않으면 보이는 곳으로 스크롤한다. */
    fun reveal(scope: CoroutineScope, index: Int) = move(scope) {
        // 바뀐 줄이 배치된 다음에 판단한다.
        withFrameNanos { }
        awaitPlaced()
        withFrameNanos { }
        val room = height - headerHeight
        val top = index * rowHeight - contentOffset()
        val visible = minOf(top + rowHeight, room) - maxOf(top, 0f)
        if (visible < minOf(rowHeight, room) * 0.6f) list.animateScrollToItem(index)
    }

    @Composable
    fun ApplyPending() {
        val position = pending ?: return
        SideEffect {
            list.requestScrollToItem(position.index, position.offset.roundToInt())
            if (pending == position) pending = null
        }
    }

    companion object {
        fun saver(list: LazyListState): Saver<BoardViewport, Any> = listSaver(
            save = { listOf(it.scale, it.left) },
            restore = { BoardViewport(list, it[0], it[1]) },
        )
    }
}

@Composable
fun rememberBoardViewport(list: LazyListState): BoardViewport =
    rememberSaveable(saver = BoardViewport.saver(list)) { BoardViewport(list) }

/** 일괄 작업을 하려고 고른 컷들. 하나라도 있으면 선택 모드다. */
@Stable
class CutSelection(ids: Set<Long> = emptySet()) {
    var ids by mutableStateOf(ids)
        private set
    val active get() = ids.isNotEmpty()

    operator fun contains(id: Long) = id in ids

    fun add(id: Long) {
        ids = ids + id
    }

    fun toggle(id: Long) {
        ids = if (id in ids) ids - id else ids + id
    }

    fun selectAll(all: List<Long>) {
        ids = all.toSet()
    }

    fun clear() {
        ids = emptySet()
    }
}

@Composable
fun rememberCutSelection(): CutSelection = rememberSaveable(
    saver = listSaver(save = { it.ids.toList() }, restore = { CutSelection(it.toSet()) }),
) { CutSelection() }
