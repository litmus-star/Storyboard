package com.litmus.storyboard.ink

import android.graphics.RectF
import kotlin.math.hypot

/** 선분에서 [bounds] 안에 있는 부분을 [x0, y0, x1, y1]로 돌려준다. 전부 밖이면 null. */
internal fun clipToBounds(x0: Float, y0: Float, x1: Float, y1: Float, bounds: RectF): FloatArray? =
    clipSegment(x0, y0, x1, y1, bounds.left, bounds.top, bounds.right, bounds.bottom)

internal fun clipSegment(
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
): FloatArray? {
    var start = 0f
    var end = 1f

    // 한 축에서 범위 안에 있는 동안만 남긴다.
    fun narrow(from: Float, delta: Float, low: Float, high: Float): Boolean {
        if (delta == 0f) return from in low..high
        val a = (low - from) / delta
        val b = (high - from) / delta
        start = maxOf(start, minOf(a, b))
        end = minOf(end, maxOf(a, b))
        return start <= end
    }

    val dx = x1 - x0
    val dy = y1 - y0
    if (!narrow(x0, dx, left, right) || !narrow(y0, dy, top, bottom)) return null
    return floatArrayOf(x0 + dx * start, y0 + dy * start, x0 + dx * end, y0 + dy * end)
}

/** 두 선분이 [far] 안으로 가까워지는지 */
internal fun segmentsMeet(
    ax: Float, ay: Float, bx: Float, by: Float,
    cx: Float, cy: Float, dx: Float, dy: Float,
    far: Float,
): Boolean {
    fun side(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float) =
        (qx - px) * (ry - py) - (qy - py) * (rx - px)

    val crossing = side(ax, ay, bx, by, cx, cy) * side(ax, ay, bx, by, dx, dy) < 0 &&
        side(cx, cy, dx, dy, ax, ay) * side(cx, cy, dx, dy, bx, by) < 0
    // 엇갈리지 않으면 가장 가까운 곳은 어느 한쪽의 끝점에 있다.
    return crossing || distance(ax, ay, cx, cy, dx, dy) <= far || distance(bx, by, cx, cy, dx, dy) <= far ||
        distance(cx, cy, ax, ay, bx, by) <= far || distance(dx, dy, ax, ay, bx, by) <= far
}

/** 점 p에서 선분 ab까지의 거리 */
private fun distance(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax
    val dy = by - ay
    val length = dx * dx + dy * dy
    val t = if (length == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / length).coerceIn(0f, 1f)
    return hypot(px - ax - dx * t, py - ay - dy * t)
}
