package com.litmus.storyboard.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType

/** 두 손가락 사이의 변화. [from]과 [to]는 가운데 지점의 이전 위치와 지금 위치다. */
internal class Pinch(val from: Offset, val to: Offset, val zoom: Float)

/** 화면에 닿아 있는 포인터. 펜을 쓰는 동안에는 손바닥을 세지 않는다. */
internal fun PointerEvent.activePointers(): List<PointerInputChange> {
    val pressed = changes.filter { it.pressed }
    val pens = pressed.filter { it.type == PointerType.Stylus }
    return pens.ifEmpty { pressed }
}

/** 시스템이나 펜 입력이 이 제스처를 가져갔는지. 이때 손을 뗀 것으로 처리하면 안 된다. */
internal fun PointerEvent.isCanceled(): Boolean =
    changes.any { !it.pressed && it.previousPressed && it.isConsumed }

/** 이전에도 닿아 있던 포인터들로만 계산한다. 막 닿은 손가락이 있으면 다음 움직임부터 센다. */
internal fun List<PointerInputChange>.pinch(): Pinch? {
    val held = filter { it.previousPressed }
    if (held.size < 2 || held.size != size) return null
    val from = held.map { it.previousPosition }.centroid()
    val to = held.map { it.position }.centroid()
    val before = held.sumOf { (it.previousPosition - from).getDistance().toDouble() }
    val after = held.sumOf { (it.position - to).getDistance().toDouble() }
    return Pinch(from, to, if (before > 0 && after > 0) (after / before).toFloat() else 1f)
}

private fun List<Offset>.centroid(): Offset = reduce { a, b -> a + b } / size.toFloat()

/** 이미지는 손가락으로만 다룬다. 마우스는 손가락처럼 쓴다. */
internal fun PointerInputChange.isFinger() = type != PointerType.Stylus && type != PointerType.Eraser
