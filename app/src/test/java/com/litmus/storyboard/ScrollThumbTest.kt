package com.litmus.storyboard

import com.litmus.storyboard.ui.ScrollExtent
import com.litmus.storyboard.ui.ScrollThumb
import com.litmus.storyboard.ui.offsetAt
import com.litmus.storyboard.ui.thumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollThumbTest {
    @Test
    fun lengthShowsTheVisibleShare() {
        assertEquals(ScrollThumb(0f, 250f), ScrollExtent(0f, 1000f, 4000f).thumb(1000f, 48f))
        assertEquals(ScrollThumb(375f, 250f), ScrollExtent(1500f, 1000f, 4000f).thumb(1000f, 48f))
    }

    @Test
    fun touchesTheEndAtTheLastPosition() {
        for (content in listOf(1010f, 4000f, 900_000f)) {
            val thumb = ScrollExtent(content - 1000, 1000f, content).thumb(980f, 48f)!!
            assertEquals(980f, thumb.start + thumb.length, 0.01f)
        }
    }

    @Test
    fun hiddenWhenEverythingFits() {
        assertNull(ScrollExtent(0f, 1000f, 1000f).thumb(1000f, 48f))
        assertNull(ScrollExtent(0f, 1000f, 300f).thumb(1000f, 48f))
        // 아직 배치되지 않은 목록
        assertNull(ScrollExtent(0f, 0f, 5000f).thumb(0f, 48f))
    }

    @Test
    fun staysLongEnoughToGrab() {
        assertEquals(48f, ScrollExtent(0f, 1000f, 900_000f).thumb(1000f, 48f)!!.length, 0f)
        // 키보드가 올라와 트랙이 최소 길이보다 짧은 경우
        val cramped = ScrollExtent(100f, 30f, 5000f)
        assertEquals(ScrollThumb(0f, 30f), cramped.thumb(30f, 48f))
        assertEquals(100f, cramped.offsetAt(10f, 30f, 48f), 0f)
    }

    @Test
    fun staysInsideTheTrackWhenOverscrolled() {
        assertEquals(0f, ScrollExtent(-50f, 1000f, 4000f).thumb(1000f, 48f)!!.start, 0f)
        assertEquals(750f, ScrollExtent(9999f, 1000f, 4000f).thumb(1000f, 48f)!!.start, 0f)
    }

    @Test
    fun draggingIsTheReverseOfDrawing() {
        for (content in listOf(1500f, 4000f, 300_000f)) {
            val extent = ScrollExtent(0f, 1000f, content)
            for (i in 0..10) {
                val offset = extent.maxOffset * i / 10
                val thumb = extent.copy(offset = offset).thumb(900f, 48f)!!
                assertEquals(offset, extent.offsetAt(thumb.start, 900f, 48f), content / 10_000)
            }
            assertEquals(0f, extent.offsetAt(-100f, 900f, 48f), 0f)
            assertEquals(extent.maxOffset, extent.offsetAt(5000f, 900f, 48f), 0f)
        }
    }

    @Test
    fun addingACutMovesTheThumbSmoothly() {
        val before = ScrollExtent(3000f, 1000f, 6000f).thumb(1000f, 48f)!!
        val after = ScrollExtent(3000f, 1000f, 6600f).thumb(1000f, 48f)!!
        assertTrue(after.length < before.length && after.start < before.start)
    }
}
