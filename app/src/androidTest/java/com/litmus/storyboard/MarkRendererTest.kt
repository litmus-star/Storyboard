package com.litmus.storyboard

import android.graphics.Color
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.litmus.storyboard.ink.Drawn
import com.litmus.storyboard.ink.EraserMark
import com.litmus.storyboard.ink.Mark
import com.litmus.storyboard.ink.MarkRenderer
import com.litmus.storyboard.ink.PenMark
import com.litmus.storyboard.ink.penBrush
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkRendererTest {
    private val renderer = MarkRenderer()

    private fun line(id: Long, y: Float): Drawn<Mark> {
        val inputs = MutableStrokeInputBatch()
        repeat(60) {
            inputs.add(InputToolType.STYLUS, x = 200f + it * 20, y = y, elapsedTimeMillis = it * 8L, pressure = 0.5f)
        }
        return Drawn(id, PenMark(Stroke(penBrush(20f, Color.BLACK), inputs)))
    }

    /** 가로 x에서 위아래로 지운다. */
    private fun erase(id: Long, x: Float): Drawn<Mark> =
        Drawn(id, EraserMark(40f, floatArrayOf(x, 100f, x, 900f)))

    @Test
    fun bitmapHasStrokesErasedOnlyWhereAnEraserPassedLater() = runBlocking {
        val bitmap = renderer.render(1, listOf(line(1, 300f), erase(2, 800f), line(3, 600f)), 1600, null).bitmap
        assertEquals(Color.BLACK, bitmap.getPixel(500, 300))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(800, 300))
        assertEquals(Color.BLACK, bitmap.getPixel(1100, 300))
        assertEquals(Color.BLACK, bitmap.getPixel(800, 600))
    }

    @Test
    fun continuingAPictureGivesTheSamePixelsAsDrawingItAgain() = runBlocking {
        val all = listOf(line(1, 300f), erase(2, 800f), line(3, 600f), erase(4, 1100f))
        val first = renderer.render(1, all.take(2), 800, null)
        val before = first.bitmap.copy(first.bitmap.config!!, false)
        val continued = renderer.render(1, all, 800, first)
        assertTrue(continued.bitmap.sameAs(renderer.render(2, all, 800, null).bitmap))
        assertTrue("화면에 나와 있는 그림은 바뀌지 않아야 한다", first.bitmap.sameAs(before))
    }

    @Test
    fun undoneMarksAreNotLeftInThePicture() = runBlocking {
        val all = listOf(line(1, 300f), erase(2, 800f))
        val old = renderer.render(1, all, 800, null)
        assertFalse(old.isStartOf(all.take(1)))
        val undone = renderer.render(1, all.take(1), 800, old)
        assertEquals(Color.BLACK, undone.bitmap.getPixel(400, 150))
    }
}
