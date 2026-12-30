package com.litmus.storyboard.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

private val Thickness = 6.dp
private val EdgeGap = 4.dp
private val EndGap = 2.dp
private val MinLength = 48.dp

/** 막대를 잡을 수 있는 폭. 화면 가장자리에서 잰다. */
private val TouchWidth = 32.dp

/** 가로와 세로 막대가 함께 있을 때 모서리에서 겹치지 않게 비우는 길이 */
val ScrollbarCorner = Thickness + EdgeGap

/** 스크롤하는 동안 나타났다가 멈추면 사라지는 막대. 끌면 빠르게 이동한다. */
@Stable
class Scrollbar(
    private val vertical: Boolean,
    val extent: () -> ScrollExtent,
    private val onScrollTo: (Float) -> Unit,
    /** 트랙의 앞과 뒤에서 비울 길이(px) */
    private val before: () -> Float = { 0f },
    private val after: () -> Float = { 0f },
) {
    private val alpha = Animatable(0f)
    private var shown by mutableStateOf(false)
    private var dragging by mutableStateOf(false)

    suspend fun followScroll() {
        snapshotFlow { extent() to dragging }.collectLatest { (extent, dragging) ->
            shown = extent.overflows
            alpha.snapTo(if (shown) 1f else 0f)
            if (!shown || dragging) return@collectLatest
            delay(1000)
            shown = false
            alpha.animateTo(0f, tween(400))
        }
    }

    private fun Offset.main() = if (vertical) y else x
    private fun Offset.cross() = if (vertical) x else y

    private fun Density.trackStart() = before() + EndGap.toPx()

    private fun Density.trackLength(size: Size) =
        (if (vertical) size.height else size.width) - trackStart() - after() - EndGap.toPx()

    fun DrawScope.drawBar() {
        if (alpha.value == 0f) return
        val thumb = extent().thumb(trackLength(size), MinLength.toPx()) ?: return
        val main = trackStart() + thumb.start
        val cross = (if (vertical) size.width else size.height) - (EdgeGap + Thickness).toPx()
        fun bar(color: Color, grow: Float) {
            val thickness = Thickness.toPx() + grow * 2
            drawRoundRect(
                color,
                if (vertical) Offset(cross - grow, main - grow) else Offset(main - grow, cross - grow),
                if (vertical) Size(thickness, thumb.length + grow * 2) else Size(thumb.length + grow * 2, thickness),
                CornerRadius(thickness / 2),
                alpha = alpha.value,
            )
        }
        // 확대해서 그림 위에 겹쳐도 보이도록 흰 테두리를 두른다.
        bar(Paper, 1.dp.toPx())
        bar(if (dragging) Ink else Muted, 0f)
    }

    /**
     * 보이는 막대를 잡고 끌 때만 터치를 가져온다. 안쪽보다 먼저 받아 보기만 하므로,
     * 막대 옆의 칸을 누르는 동작은 그대로 그 칸에 전달된다.
     */
    suspend fun detect(pointers: PointerInputScope) = pointers.awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!shown) return@awaitEachGesture
        val area = size.toSize()
        val track = trackLength(area)
        val thumb = extent().thumb(track, MinLength.toPx()) ?: return@awaitEachGesture
        val fromEdge = (if (vertical) area.width else area.height) - down.position.cross()
        val grab = down.position.main() - trackStart() - thumb.start
        if (fromEdge > TouchWidth.toPx() || grab !in 0f..thumb.length) return@awaitEachGesture

        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                if (!dragging) {
                    if (change == null || !change.pressed || event.activePointers().size > 1) break
                    val moved = change.position - down.position
                    if (moved.getDistance() <= viewConfiguration.touchSlop) continue
                    if (abs(moved.main()) < abs(moved.cross())) break
                    dragging = true
                }
                event.changes.forEach { it.consume() }
                if (change == null) break
                // 손을 떼는 순간의 위치까지 따라간다.
                val start = change.position.main() - trackStart() - grab
                onScrollTo(extent().offsetAt(start, track, MinLength.toPx()))
                if (!change.pressed) break
            }
        } finally {
            dragging = false
        }
    }
}

@Composable
fun rememberScrollbar(key: Any, create: () -> Scrollbar): Scrollbar {
    val bar = remember(key) { create() }
    LaunchedEffect(bar) { bar.followScroll() }
    return bar
}

/** 스크롤되는 내용을 감싼 영역에 붙인다. 막대는 내용 위에 그린다. */
fun Modifier.scrollbar(bar: Scrollbar) = this
    .pointerInput(bar) { bar.detect(this) }
    .drawWithContent {
        drawContent()
        with(bar) { drawBar() }
    }
