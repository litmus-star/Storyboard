package com.litmus.storyboard

import com.litmus.storyboard.ui.collapsed
import com.litmus.storyboard.ui.expanded
import com.litmus.storyboard.ui.moved
import org.junit.Assert.assertEquals
import org.junit.Test

class CutOrderTest {
    private val cuts = listOf(1, 2, 3, 4, 5)

    /** [dragged]를 잡아 접힌 목록의 [to]번째 자리에 놓는다. */
    private fun drop(dragged: Int, moving: List<Int>, to: Int): List<Int> {
        val shown = cuts.collapsed(dragged, moving)
        return shown.moved(shown.indexOf(dragged), to).expanded(dragged, moving)
    }

    @Test
    fun movesOneCutUpAndDown() {
        assertEquals(listOf(2, 3, 1, 4, 5), cuts.moved(0, 2))
        assertEquals(listOf(5, 1, 2, 3, 4), cuts.moved(4, 0))
        assertEquals(cuts, cuts.moved(2, 2))
    }

    @Test
    fun movesSelectedCutsTogetherInTheirOriginalOrder() {
        assertEquals(listOf(1, 3, 2, 4, 5), drop(dragged = 4, moving = listOf(2, 4), to = 2))
        assertEquals(listOf(1, 3, 5, 2, 4), drop(dragged = 2, moving = listOf(2, 4), to = 3))
        assertEquals(listOf(2, 4, 1, 3, 5), drop(dragged = 4, moving = listOf(2, 4), to = 0))
    }

    @Test
    fun draggingEveryCutKeepsTheOrder() {
        assertEquals(cuts, drop(dragged = 3, moving = cuts, to = 0))
    }
}
