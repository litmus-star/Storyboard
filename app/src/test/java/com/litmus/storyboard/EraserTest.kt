package com.litmus.storyboard

import com.litmus.storyboard.ink.EraserMark
import com.litmus.storyboard.ink.clipSegment
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EraserTest {
    @Test
    fun eraserOutsideTheCellIsCutOff() {
        assertArrayEquals(floatArrayOf(0f, 5f, 10f, 5f), clipSegment(-10f, 5f, 20f, 5f, 0f, 0f, 10f, 10f), 0.001f)
        assertArrayEquals(floatArrayOf(3f, 3f, 3f, 3f), clipSegment(3f, 3f, 3f, 3f, 0f, 0f, 10f, 10f), 0.001f)
        assertNull(clipSegment(-10f, 5f, -1f, 5f, 0f, 0f, 10f, 10f))
        assertNull(clipSegment(-10f, 5f, 5f, 25f, 0f, 0f, 10f, 10f))
    }

    @Test
    fun markKeepsEveryPointButNotTheTremble() {
        val mark = EraserMark(40f)
        repeat(200) { mark.append(it * 10f, it * 5f) }
        mark.append(1990.1f, 995.1f)
        assertEquals(200, mark.count)
        assertEquals(1990f, mark.points[398], 0f)
        assertEquals(995f, mark.points[399], 0f)
        assertEquals(400, mark.points.size)
    }

    @Test
    fun markTouchesOnlyWhatIsWithinItsWidth() {
        val slope = floatArrayOf(0f, 0f, 1000f, 1000f)
        assertTrue(EraserMark(40f, floatArrayOf(520f, 500f)).touches(slope, 0f))
        // 획을 둘러싼 사각형 안이지만 획에서는 멀다.
        assertFalse(EraserMark(40f, floatArrayOf(900f, 100f, 800f, 100f)).touches(slope, 8f))
        assertFalse(EraserMark(40f, floatArrayOf(540f, 500f)).touches(slope, 0f))
        assertTrue(EraserMark(40f, floatArrayOf(540f, 500f)).touches(slope, 10f))
        // 점 사이에서 엇갈리거나, 획이 점 하나인 경우
        assertTrue(EraserMark(2f, floatArrayOf(1000f, 0f, 0f, 1000f)).touches(slope, 0f))
        assertTrue(EraserMark(40f, floatArrayOf(0f, 0f, 100f, 0f)).touches(floatArrayOf(50f, 19f), 0f))
        assertFalse(EraserMark(40f).touches(slope, 0f))
    }
}
