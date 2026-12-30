package com.litmus.storyboard.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.min

/** 펜을 쓴 직후 이 시간 안에 닿은 손가락은 손바닥으로 본다. */
private const val PALM_GUARD_MS = 500L

/** 손잡이를 잡을 수 있는 반지름. 지름은 48dp다. */
internal val GripRadius = 24.dp

class ImageActions(
    val onAdd: () -> Unit,
    val onSelect: (Long?) -> Unit,
    /** 끄는 동안의 모습. 손을 떼면 [onSave]를 부른다. */
    val onShow: (CutImage) -> Unit,
    val onSave: () -> Unit,
    val onReplace: (Long) -> Unit,
    val onRemove: (Long) -> Unit,
    val onStartCrop: () -> Unit,
    /** 자르는 틀을 바꾼다. null이면 자르기를 그만둔다. */
    val onCrop: (Crop?) -> Unit,
    val onFinishCrop: () -> Unit,
    /** true면 맨 앞, false면 맨 뒤 */
    val onStack: (Long, Boolean) -> Unit,
)

/**
 * 손가락으로 이미지를 고르고 옮기는 층. 그림칸보다 넓게 깔려 칸 밖으로 나간 모서리도 잡을 수 있다.
 * [frame]은 이 층에서 본 그림칸의 자리다. 펜은 그리는 데만 쓰므로 여기서는 무시한다.
 */
@Composable
fun ImageAdjustLayer(
    images: List<CutImage>,
    selectedId: Long?,
    frame: Rect,
    actions: ImageActions,
    penUsedAt: () -> Long,
    modifier: Modifier,
) {
    val state by rememberUpdatedState(AdjustState(images, selectedId, frame, actions))
    Canvas(
        modifier
            .semantics {
                contentDescription = "이미지 ${images.size}장"
                customActions = images.mapIndexed { i, image ->
                    CustomAccessibilityAction("이미지 ${i + 1} 선택") { actions.onSelect(image.id); true }
                }
            }
            .pointerInput(Unit) { detectImageGestures(penUsedAt) { state } },
    ) {
        val rect = state.selected?.let(state::onScreen) ?: return@Canvas
        drawFrame(rect)
        rect.corners().forEach { handle(it) }
    }
}

/** 어두운 사진 위에서도 보이도록 흰 선 위에 검은 선을 겹친다. */
internal fun DrawScope.drawFrame(rect: Rect) {
    drawRect(Paper, rect.topLeft, rect.size, style = Stroke(4.dp.toPx()))
    drawRect(Ink, rect.topLeft, rect.size, style = Stroke(2.dp.toPx()))
}

internal fun DrawScope.handle(center: Offset) {
    val outer = 8.dp.toPx()
    val inner = 6.dp.toPx()
    drawRect(Ink, center - Offset(outer, outer), Size(outer * 2, outer * 2))
    drawRect(Paper, center - Offset(inner, inner), Size(inner * 2, inner * 2))
}

/** 마주 보는 모서리는 두 칸 떨어져 있다. */
internal fun Rect.corners() = listOf(topLeft, topRight, bottomRight, bottomLeft)

private class AdjustState(
    val images: List<CutImage>,
    selectedId: Long?,
    val frame: Rect,
    val actions: ImageActions,
) {
    val scale = frame.width / CELL_WIDTH
    val selected = images.find { it.id == selectedId }

    fun toCell(p: Offset) = (p - frame.topLeft) / scale

    fun onScreen(image: CutImage) =
        Rect(frame.topLeft + Offset(image.x, image.y) * scale, Size(image.width, image.height) * scale)

    fun topmostAt(p: Offset): CutImage? {
        if (p !in frame) return null
        val cell = toCell(p)
        return images.lastOrNull { it.contains(cell.x, cell.y) }
    }

    fun find(id: Long) = images.find { it.id == id }
}

private suspend fun PointerInputScope.detectImageGestures(
    penUsedAt: () -> Long,
    state: () -> AdjustState,
) = awaitEachGesture {
    val down = awaitFirstDown()
    val start = state()
    val palm = down.uptimeMillis - penUsedAt() < PALM_GUARD_MS
    if (!down.isFinger() || palm || start.frame.width <= 0f) return@awaitEachGesture
    down.consume()

    // 손바닥이 스치기만 해도 이미지가 움직이지 않도록 먼저 탭해서 고른 이미지만 옮긴다.
    val selected = start.selected
    val rect = selected?.let(start::onScreen)
    val corners = rect?.corners().orEmpty()
    // 작은 이미지도 가운데를 잡아 옮길 수 있게 안쪽에서는 손잡이를 좁힌다.
    val reach = if (rect != null && down.position in rect) {
        min(GripRadius.toPx(), min(rect.width, rect.height) / 3)
    } else {
        GripRadius.toPx()
    }
    val corner = corners.indices.minByOrNull { (corners[it] - down.position).getDistance() }
        ?.takeIf { (corners[it] - down.position).getDistance() <= reach }
    val anchor = corner?.let { corners[(it + 2) % 4] }
    val draggable = corner != null || (rect != null && down.position in rect)

    var tapping = true
    var edited = false
    var pinching = false
    var pointer = down.id

    fun show(image: CutImage) {
        edited = true
        state().actions.onShow(image)
    }

    try {
        while (true) {
            val event = awaitPointerEvent()
            val fingers = event.changes.filter { it.pressed && it.isFinger() }
            if (event.isCanceled() || event.changes.any { it.pressed && !it.isFinger() }) {
                // 닿자마자 펜이 이어졌다면 손바닥이 먼저 닿은 것이다. 취소에는 마지막 움직임의 시각이 실려 온다.
                val held = SystemClock.uptimeMillis() - down.uptimeMillis
                if (edited && held < PALM_GUARD_MS) show(selected!!)
                return@awaitEachGesture
            }
            event.changes.forEach { if (it.pressed != it.previousPressed) it.consume() }
            if (fingers.isEmpty()) {
                if (tapping && event.changes.first().uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                    state().actions.onSelect(start.topmostAt(down.position)?.id)
                }
                return@awaitEachGesture
            }

            val image = selected?.let { state().find(it.id) }
            if (fingers.size >= 2) {
                tapping = false
                pinching = true
                val pinch = fingers.pinch()
                if (image != null && pinch != null) {
                    val from = state().toCell(pinch.from)
                    val move = state().toCell(pinch.to) - from
                    show(image.scaledAround(from.x, from.y, pinch.zoom).movedBy(move.x, move.y))
                }
            } else {
                val change = fingers.first()
                if (pinching) pointer = change.id
                val first = tapping
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) tapping = false
                if (change.id == pointer && image != null && !tapping && (draggable || pinching)) {
                    if (anchor != null && !pinching) {
                        // 마주 보는 모서리를 붙박아 두고 대각선 길이에 맞춘다.
                        val factor = (change.position - anchor).project(corners[corner] - anchor)
                        val origin = state().toCell(anchor)
                        show(selected.scaledAround(origin.x, origin.y, factor))
                    } else {
                        val delta = if (first) change.position - down.position else change.positionChange()
                        show(image.movedBy(delta.x / start.scale, delta.y / start.scale))
                    }
                }
            }
            event.changes.forEach { it.consume() }
        }
    } finally {
        if (edited) state().actions.onSave()
    }
}

/** [diagonal] 방향으로 얼마나 갔는지를 그 길이에 대한 비율로 구한다. */
private fun Offset.project(diagonal: Offset): Float =
    ((x * diagonal.x + y * diagonal.y) / diagonal.getDistanceSquared()).coerceAtLeast(0.01f)
