package com.litmus.storyboard.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 순서를 바꾸려고 끌고 있는 컷. */
@Stable
class CutDrag(
    val cutId: Long,
    /** 함께 옮길 컷들. 원래 순서이며 [cutId]도 들어 있다. */
    val moving: List<Long>,
    /** 잡은 곳이 줄 위쪽에서 얼마나 내려와 있는지 */
    private val grab: Float,
    val startY: Float,
    order: List<Long>,
) {
    /** 끄는 동안 보이는 순서. 함께 옮기는 다른 컷은 접혀 있다. */
    var order by mutableStateOf(order)

    /** 목록 위쪽에서 잰 손가락 위치 */
    var pointerY by mutableFloatStateOf(startY)
    val top get() = pointerY - grab

    /** 줄을 그릴 위치. 번호와 개수가 열 제목 뒤로 숨지 않게 목록 위쪽을 넘지 않는다. */
    val shownTop get() = top.coerceAtLeast(minOf(startY - grab, 0f))
}

/** 목록 화면의 터치 동작. 한 곳에서 판단해야 끌기, 길게 누르기, 스크롤, 확대가 섞이지 않는다. */
@Stable
class BoardTouch(
    val viewport: BoardViewport,
    private val scroll: BoardScroll,
    private val selection: CutSelection,
    private val scope: CoroutineScope,
) {
    var drag by mutableStateOf<CutDrag?>(null)
        private set

    /** 메뉴가 열린 컷 */
    var menuCutId by mutableStateOf<Long?>(null)

    var cutIds: () -> List<Long> = { emptyList() }
    var onReorder: (List<Long>) -> Unit = {}

    /** 컷을 길게 눌러 들어 올렸다. */
    var onLift: () -> Unit = {}

    /** 1배일 때 Cut 열의 오른쪽 끝과 자동 스크롤이 시작되는 가장자리 폭(px) */
    var baseCutColumnEnd = 0f
    var edge = 0f

    private var autoScroll: Job? = null
    private var height = 0

    private val rows get() = viewport.list.layoutInfo.visibleItemsInfo.filter { it.key is Long }

    private fun rowAt(position: Offset): LazyListItemInfo? {
        val y = position.y - viewport.headerHeight
        if (y < 0) return null
        return rows.firstOrNull { y >= it.offset && y < it.offset + it.size }
    }

    private fun isCutColumn(position: Offset) =
        position.x - viewport.pageLeft in 0f..baseCutColumnEnd * viewport.scale

    private fun lift(cutId: Long, down: Offset) {
        val row = rows.firstOrNull { it.key == cutId } ?: return
        val all = cutIds()
        val moving = if (cutId in selection) all.filter { it in selection } else listOf(cutId)
        val order = all.collapsed(cutId, moving)
        val startY = down.y - viewport.headerHeight
        drag = CutDrag(cutId, moving, startY - row.offset, startY, order)
        if (moving.size > 1) viewport.place(order.indexOf(cutId), row.offset.toFloat())
    }

    private fun dragTo(position: Offset) {
        val drag = drag ?: return
        drag.pointerY = position.y - viewport.headerHeight
        retarget(drag)
        if (autoScrollSpeed(drag) != 0f && autoScroll?.isActive != true) {
            autoScroll = scope.launch {
                var last = withFrameNanos { it }
                while (true) {
                    val speed = autoScrollSpeed(drag)
                    if (speed == 0f) break
                    val now = withFrameNanos { it }
                    viewport.panBy(Offset(0f, -speed * (now - last) / 1e9f))
                    last = now
                    retarget(drag)
                }
            }
        }
    }

    /** 끄는 줄의 가운데와 가장 가까운 자리로 순서를 바꾼다. */
    private fun retarget(drag: CutDrag) {
        // 바꾼 순서가 아직 배치되지 않았으면 다음 움직임에서 판단한다.
        if (viewport.pending != null) return
        val rows = rows
        val current = drag.order.indexOf(drag.cutId)
        val target = rows.minByOrNull { abs(it.offset - drag.top) } ?: return
        if (target.index == current || rows.any { drag.order.getOrNull(it.index) != it.key }) return
        drag.order = drag.order.moved(current, target.index)
        viewport.hold()
    }

    /** 위아래 끝에 가까울수록 빠르게 넘긴다. 잡은 곳이 끝이어도 그쪽으로 움직이기 전에는 넘기지 않는다. */
    private fun autoScrollSpeed(drag: CutDrag): Float {
        val y = drag.pointerY
        val bottom = height - viewport.headerHeight
        return when {
            y < edge && y < drag.startY -> -((edge - y) / edge).coerceAtMost(1f)
            y > bottom - edge && y > drag.startY -> ((y - bottom + edge) / edge).coerceAtMost(1f)
            else -> 0f
        } * edge * 14
    }

    private fun endDrag(commit: Boolean) {
        val drag = drag ?: return
        autoScroll?.cancel()
        autoScroll = null
        val before = cutIds()
        val after = if (commit) drag.order.expanded(drag.cutId, drag.moving) else before
        val gap = rows.firstOrNull { it.key == drag.cutId }
        if (drag.moving.size > 1 && gap != null) {
            viewport.place(after.indexOf(drag.cutId), gap.offset.toFloat())
        } else {
            viewport.hold()
        }
        this.drag = null
        if (after != before) onReorder(after)
    }

    private enum class Mode { Undecided, Reorder, Pan, Pinch }

    suspend fun detect(pointers: PointerInputScope) = pointers.awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        this@BoardTouch.height = size.height
        // 움직이던 목록을 잡은 손가락은 탭으로 치지 않고, 기본 스크롤처럼 바로 따라 움직이게 한다.
        val caught = scroll.stretched or viewport.stop()
        val selecting = selection.active
        val row = if (caught) null else rowAt(down.position)
        val cutId = (row?.key as? Long)?.takeIf { isCutColumn(down.position) }
        // Cut 칸과 선택 모드의 터치는 여기서 모두 처리하고 안쪽 칸에는 보내지 않는다.
        val owned = caught || selecting || cutId != null
        if (owned) down.consume()

        val slop = viewConfiguration.touchSlop
        val limit = viewConfiguration.maximumFlingVelocity
        val velocity = VelocityTracker().apply { addPointerInputChange(down) }
        var mode = if (caught) Mode.Pan else Mode.Undecided
        var pointer = down.id
        var start = down.position
        var held = false

        /** 확대하고 나서 한 손가락으로 옮기는 중인지 */
        var pushing = false
        var elapsed = 0L
        var center = down.position

        fun release(change: PointerInputChange?) {
            // 떼는 순간까지 재야 잠깐 멈췄다가 뗐을 때 미끄러지지 않는다.
            if (change != null) velocity.addPointerInputChange(change)
            scroll.fling(scope, velocity.calculateVelocity(Velocity(limit, limit)))
        }

        try {
            while (true) {
                val event = if (mode == Mode.Undecided && cutId != null && !held) {
                    withTimeoutOrNull((viewConfiguration.longPressTimeoutMillis - elapsed).coerceAtLeast(1)) {
                        awaitPointerEvent(PointerEventPass.Initial)
                    }
                } else {
                    awaitPointerEvent(PointerEventPass.Initial)
                }
                if (event == null) {
                    held = true
                    onLift()
                    lift(cutId!!, down.position)
                    continue
                }
                if (event.isCanceled()) {
                    scroll.relax(scope)
                    return@awaitEachGesture
                }
                // 여기 오기 전에 쓰인 움직임은 스크롤바를 끄는 것이다.
                if (event.changes.any { it.isConsumed }) return@awaitEachGesture

                val active = event.activePointers()
                if (active.size >= 2 && mode != Mode.Pinch) {
                    endDrag(commit = false)
                    mode = Mode.Pinch
                }
                val change = event.changes.firstOrNull { it.id == pointer }
                elapsed = (change ?: event.changes.first()).uptimeMillis - down.uptimeMillis

                when (mode) {
                    Mode.Pinch -> {
                        val pinch = active.pinch()
                        val single = active.singleOrNull()
                        if (pinch != null) {
                            viewport.zoomBy(pinch.zoom, pinch.from, pinch.to)
                            center = pinch.to
                            pushing = false
                            velocity.resetTracking()
                        } else if (single != null) {
                            // 한 손가락만 남으면 그 손가락으로 이어서 옮긴다.
                            if (!pushing) start = single.position
                            pushing = true
                            pointer = single.id
                            viewport.panBy(single.positionChangeIgnoreConsumed())
                            velocity.addPointerInputChange(single)
                        }
                        event.changes.forEach { it.consume() }
                        if (active.isEmpty()) {
                            viewport.settle(center)
                            // 두 손가락을 조금 어긋나게 뗀 것은 미는 동작이 아니다.
                            if (pushing && change != null && (change.position - start).getDistance() > slop) release(change)
                            return@awaitEachGesture
                        }
                    }

                    Mode.Reorder -> {
                        event.changes.forEach { it.consume() }
                        if (change == null || !change.pressed) {
                            endDrag(commit = true)
                            return@awaitEachGesture
                        }
                        dragTo(change.position)
                    }

                    Mode.Pan -> {
                        event.changes.forEach { it.consume() }
                        if (change == null || !change.pressed) {
                            release(change)
                            return@awaitEachGesture
                        }
                        val moved = change.position - start
                        scroll.drag(change.positionChangeIgnoreConsumed(), abs(moved.y) >= abs(moved.x))
                        velocity.addPointerInputChange(change)
                    }

                    Mode.Undecided -> {
                        // 글자 칸 안의 스크롤이나 글자 선택처럼 안쪽에서 쓰는 움직임이 먼저다.
                        if (!owned) awaitPointerEvent(PointerEventPass.Main)
                        val taken = !owned && change?.isConsumed == true
                        if (owned) event.changes.forEach { it.consume() }
                        if (change == null || !change.pressed) {
                            if (held) {
                                endDrag(commit = false)
                                selection.add(cutId!!)
                            } else if (row != null && owned) {
                                if (selecting) selection.toggle(row.key as Long) else menuCutId = cutId
                            }
                            return@awaitEachGesture
                        }
                        velocity.addPointerInputChange(change)
                        val moved = change.position - down.position
                        if (!taken && moved.getDistance() > slop) {
                            if (held) {
                                mode = Mode.Reorder
                                dragTo(change.position)
                            } else {
                                mode = Mode.Pan
                                change.consume()
                                scroll.drag(moved * (1 - slop / moved.getDistance()), abs(moved.y) >= abs(moved.x))
                            }
                        }
                    }
                }
            }
        } finally {
            // 정상으로 끝났으면 이미 비어 있다. 취소되면 원래 순서로 되돌린다.
            endDrag(commit = false)
            viewport.commitZoom()
        }
    }

    /** 마우스 휠과 키보드 커버의 터치패드 */
    suspend fun detectWheel(pointers: PointerInputScope) = pointers.awaitPointerEventScope {
        val step = 64.dp.toPx()
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll) continue
            viewport.stop()
            viewport.panBy(event.changes.first().scrollDelta * -step)
            event.changes.forEach { it.consume() }
        }
    }
}
