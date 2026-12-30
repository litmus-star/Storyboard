package com.litmus.storyboard.ui

/** 스크롤되는 영역에서 지금 보는 곳(px). [offset]은 보이는 영역의 시작이 내용 처음에서 떨어진 거리다. */
data class ScrollExtent(val offset: Float, val viewport: Float, val content: Float) {
    val maxOffset get() = (content - viewport).coerceAtLeast(0f)
    val overflows get() = viewport > 0f && maxOffset >= 1f
}

/** 트랙 처음에서 잰 막대의 위치와 길이(px) */
data class ScrollThumb(val start: Float, val length: Float)

private fun ScrollExtent.thumbLength(track: Float, minLength: Float) =
    (track * viewport / content).coerceIn(minOf(minLength, track), track)

/** 길이가 [track]인 트랙에 그릴 막대. 내용이 다 보이면 null이다. */
fun ScrollExtent.thumb(track: Float, minLength: Float): ScrollThumb? {
    if (!overflows || track <= 0f) return null
    val length = thumbLength(track, minLength)
    // 막대가 최소 길이로 늘어나도 끝에서 끝까지 움직이도록 남는 길이로 나눈다.
    return ScrollThumb((track - length) * (offset / maxOffset).coerceIn(0f, 1f), length)
}

/** 막대의 시작이 [start]에 오게 하는 스크롤 위치. [thumb]의 반대 계산이다. */
fun ScrollExtent.offsetAt(start: Float, track: Float, minLength: Float): Float {
    if (!overflows || track <= 0f) return offset
    val free = track - thumbLength(track, minLength)
    if (free <= 0f) return offset
    return (start / free).coerceIn(0f, 1f) * maxOffset
}
