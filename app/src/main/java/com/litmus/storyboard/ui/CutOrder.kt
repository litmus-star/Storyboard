package com.litmus.storyboard.ui

/** [from]에 있던 항목을 [to] 자리로 옮긴 새 목록. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/** 여러 개를 함께 끄는 동안 보여 줄 순서. 끄는 항목 [dragged]만 남기고 나머지 [moving]은 접는다. */
fun <T> List<T>.collapsed(dragged: T, moving: Collection<T>): List<T> {
    val hidden = moving.toSet() - dragged
    return filter { it !in hidden }
}

/** 접었던 [moving]을 원래 순서 그대로 [dragged]의 자리에 펼친다. */
fun <T> List<T>.expanded(dragged: T, moving: List<T>): List<T> =
    flatMap { if (it == dragged) moving else listOf(it) }
