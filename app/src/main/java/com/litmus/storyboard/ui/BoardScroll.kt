package com.litmus.storyboard.ui

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 손가락으로 표를 옮기는 동작. 감속과 끝에서 늘어나는 효과는 시스템 기본 것을 쓰고, 여기서는
 * 가로와 세로를 함께 움직이는 일만 한다. 기본 스크롤은 한 방향씩만 움직인다.
 */
class BoardScroll(
    private val viewport: BoardViewport,
    private val flingBehavior: FlingBehavior,
    /** 목록에 붙이는 세로 효과와 표 전체에 붙이는 가로 효과. 끌 때 쓰지 않는 설정이면 null이다. */
    val vertical: OverscrollEffect?,
    val horizontal: OverscrollEffect?,
) {
    /** 손을 뗀 뒤 늘어났던 끝이 돌아오는 중인지 */
    val stretched get() = vertical?.isInProgress == true || horizontal?.isInProgress == true

    /** [mostlyVertical]은 이번 끌기의 방향이다. 비스듬히 끌 때 엉뚱한 쪽 끝이 늘어나지 않게 한다. */
    fun drag(delta: Offset, mostlyVertical: Boolean) {
        if (viewport.verticalExtent.overflows) {
            vertical.scroll(Offset(0f, delta.y), mostlyVertical) { Offset(0f, viewport.panY(it.y)) }
        }
        if (viewport.horizontalExtent.overflows) {
            horizontal.scroll(Offset(delta.x, 0f), !mostlyVertical) { Offset(viewport.panX(it.x), 0f) }
        }
    }

    private fun OverscrollEffect?.scroll(delta: Offset, stretches: Boolean, scroll: (Offset) -> Offset) {
        if (this == null || (!stretches && !isInProgress)) {
            scroll(delta)
        } else {
            applyToScroll(delta, NestedScrollSource.UserInput, scroll)
        }
    }

    /** 끌던 손가락을 펜이나 시스템이 가로챘을 때 늘어난 끝을 돌려놓는다. */
    fun relax(scope: CoroutineScope) {
        if (!stretched) return
        scope.launch {
            vertical.fling(Velocity.Zero) { it }
            horizontal.fling(Velocity.Zero) { it }
        }
    }

    fun fling(scope: CoroutineScope, velocity: Velocity) = viewport.move(scope) {
        // 확대를 마치고 다시 배치하기 전에 움직이면 새 위치가 덮어쓴다.
        viewport.awaitPlaced()
        val x = if (viewport.horizontalExtent.overflows) velocity.x else 0f
        val y = if (viewport.verticalExtent.overflows) velocity.y else 0f
        val mostlyVertical = abs(y) >= abs(x)
        vertical.fling(Velocity(0f, y)) { down ->
            var left = Velocity.Zero
            horizontal.fling(Velocity(x, 0f)) { side ->
                left = glide(Velocity(side.x, down.y))
                // 끝에 부딪히는 효과는 주로 움직이던 쪽에만 준다.
                if (mostlyVertical) side else side - Velocity(left.x, 0f)
            }
            if (mostlyVertical) down - Velocity(0f, left.y) else down
        }
    }

    private suspend fun OverscrollEffect?.fling(velocity: Velocity, fling: suspend (Velocity) -> Velocity) {
        if (this == null) fling(velocity) else applyToFling(velocity, fling)
    }

    /** 속도의 방향으로 미끄러지다가, 주로 움직이던 쪽이 끝에 닿으면 남은 속도를 돌려준다. */
    private suspend fun glide(velocity: Velocity): Velocity {
        val speed = Offset(velocity.x, velocity.y).getDistance()
        if (speed < 1f) return Velocity.Zero
        val x = velocity.x / speed
        val y = velocity.y / speed
        var left = 0f
        viewport.list.scroll {
            val list = this
            val both = object : ScrollScope {
                override fun scrollBy(pixels: Float): Float {
                    val movedY = if (y == 0f) 0f else -list.scrollBy(-y * pixels)
                    val movedX = viewport.panX(x * pixels)
                    return if (abs(y) >= abs(x)) movedY / y else movedX / x
                }
            }
            left = with(flingBehavior) { both.performFling(speed) }
        }
        return Velocity(x * left, y * left)
    }
}

@Composable
fun rememberBoardScroll(viewport: BoardViewport): BoardScroll {
    val flingBehavior = ScrollableDefaults.flingBehavior()
    val vertical = rememberOverscrollEffect()
    val horizontal = rememberOverscrollEffect()
    return remember(viewport, flingBehavior, vertical, horizontal) {
        BoardScroll(viewport, flingBehavior, vertical, horizontal)
    }
}
