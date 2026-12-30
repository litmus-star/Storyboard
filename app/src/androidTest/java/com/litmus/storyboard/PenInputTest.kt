package com.litmus.storyboard

import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.ink.strokes.Stroke
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.litmus.storyboard.ink.EraserMark
import com.litmus.storyboard.ink.InkHostLayout
import com.litmus.storyboard.ink.InkZone
import com.litmus.storyboard.ink.InkZones
import com.litmus.storyboard.ink.PenListener
import com.litmus.storyboard.ink.penBrush
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.hypot

private const val STYLUS = MotionEvent.TOOL_TYPE_STYLUS
private const val FINGER = MotionEvent.TOOL_TYPE_FINGER
private const val BUTTON = MotionEvent.BUTTON_STYLUS_PRIMARY

/** 펜 입력이 지우기와 그리기, 화면 조작으로 바르게 나뉘는지 실제 이벤트를 보내 확인한다. */
@RunWith(AndroidJUnit4::class)
class PenInputTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** 펜 움직임을 예측하는 라이브러리가 화면 정보를 요구한다. */
    private val context = instrumentation.targetContext.run {
        createDisplayContext(getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
    }

    /** 화면 100~900에 놓인 그림칸. 그림칸 좌표 2가 화면 1픽셀이다. */
    private val zones = InkZones().apply {
        put("cell", InkZone(CUT, RectF(100f, 100f, 900f, 600f), RectF(100f, 100f, 900f, 600f)))
    }
    private val log = mutableListOf<String>()
    private val content = mutableListOf<Int>()
    private val strokes = mutableMapOf(
        "세로" to line(400f, 100f, 400f, 900f),
        "가로" to line(100f, 500f, 1500f, 500f),
        "먼 선" to line(1400f, 900f, 1500f, 950f),
    )
    private var trail = emptyList<EraserMark>()
    private var eraserTool = false
    private lateinit var host: InkHostLayout

    /** 그림칸 좌표의 선분 */
    private class Line(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
        fun touchedBy(mark: EraserMark) = (0 until mark.count).any { i ->
            val next = minOf(i + 1, mark.count - 1)
            (0..100).any { n ->
                val t = n / 100f
                val x = mark.x(i) + (mark.x(next) - mark.x(i)) * t
                val y = mark.y(i) + (mark.y(next) - mark.y(i)) * t
                hypot(x - x.coerceIn(x0, x1), y - y.coerceIn(y0, y1)) <= mark.width / 2
            }
        }
    }

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float) = Line(x0, y0, x1, y1)

    private fun onHost(block: () -> Unit) = instrumentation.runOnMainSync {
        val view = object : View(context) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                content += event.actionMasked
                return true
            }
        }
        val listener = object : PenListener {
            override val brush get() = penBrush(8f)
            override val eraserSize get() = 40f
            override val erasing get() = eraserTool
            override fun onPenDown() {
                log += "펜"
            }

            override fun onStroke(cutId: Long, stroke: Stroke) = Unit
            override fun onErase(cutId: Long, marks: List<EraserMark>) {
                trail = marks
                strokes.filterValues { marks.any(it::touchedBy) }.keys.toList().forEach {
                    strokes -= it
                    log += it
                }
            }

            override fun onEraseEnd(cutId: Long) {
                log += "끝"
            }
        }
        host = InkHostLayout(context, view, zones, listener)
        host.layout(0, 0, 1000, 700)
        host.getChildAt(0).layout(0, 0, 1000, 700)
        block()
    }

    private var time = 1000L

    private fun send(
        action: Int,
        vararg points: Pair<Float, Float>,
        tool: Int = STYLUS,
        buttons: Int = 0,
        device: Int = 3,
    ) {
        fun coords(p: Pair<Float, Float>) = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = p.first
                y = p.second
                pressure = 0.5f
                size = 1f
            },
        )
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = tool })
        val event = MotionEvent.obtain(
            1000L, time, action, 1, properties, coords(points.first()), 0, buttons, 1f, 1f,
            device, 0, InputDevice.SOURCE_TOUCHSCREEN or InputDevice.SOURCE_STYLUS, 0,
        )
        time += 8
        points.drop(1).forEach {
            event.addBatch(time, coords(it), 0)
            time += 8
        }
        host.dispatchTouchEvent(event)
        event.recycle()
    }

    @Test
    fun strokesUnderThePenAreErasedWhileTheButtonIsHeld() = onHost {
        send(MotionEvent.ACTION_DOWN, 200f to 200f, buttons = BUTTON)
        assertEquals(listOf("펜"), log)
        // 도중에 버튼을 놓아도 뗄 때까지 지우개다.
        send(MotionEvent.ACTION_MOVE, 340f to 200f)
        send(MotionEvent.ACTION_UP, 340f to 200f)
        assertEquals(listOf("펜", "세로", "끝"), log)
        assertEquals(setOf("가로", "먼 선"), strokes.keys)
        assertEquals(emptyList<Int>(), content)
    }

    @Test
    fun samsungButtonEventsEraseToo() = onHost {
        send(211, 200f to 200f)
        send(213, 340f to 200f)
        send(212, 340f to 200f)
        assertEquals(listOf("펜", "세로", "끝"), log)

        send(211, 600f to 300f)
        send(213, 600f to 400f)
        send(214, 600f to 400f)
        assertEquals(listOf("펜", "세로", "끝", "펜", "가로", "끝"), log)
        assertEquals(emptyList<Int>(), content)
    }

    @Test
    fun samsungButtonEventsOutsideTheCellReachTheButtons() = onHost {
        send(211, 50f to 50f)
        send(212, 50f to 50f)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), content)
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun fastEraserUsesEveryPointOfABatchedEvent() = onHost {
        // 이벤트의 끝점은 시작점과 같은 곳이라, 묶여 온 중간 점을 봐야만 닿는다.
        send(MotionEvent.ACTION_DOWN, 200f to 200f, buttons = BUTTON)
        send(MotionEvent.ACTION_MOVE, 800f to 200f, 800f to 510f, 200f to 200f, buttons = BUTTON)
        send(MotionEvent.ACTION_UP, 200f to 200f)
        assertEquals(setOf("먼 선"), strokes.keys)
    }

    @Test
    fun eraserEndOfThePenAndTheEraserToolErase() = onHost {
        send(MotionEvent.ACTION_DOWN, 300f to 200f, tool = MotionEvent.TOOL_TYPE_ERASER)
        send(MotionEvent.ACTION_UP, 300f to 200f, tool = MotionEvent.TOOL_TYPE_ERASER)
        assertEquals(listOf("펜", "세로", "끝"), log)
        eraserTool = true
        send(MotionEvent.ACTION_DOWN, 600f to 350f)
        send(MotionEvent.ACTION_UP, 600f to 350f)
        assertEquals(setOf("먼 선"), strokes.keys)
    }

    @Test
    fun eraserOutsideTheCellDoesNotErase() = onHost {
        strokes["칸 밖"] = line(-200f, 300f, -60f, 300f)
        send(MotionEvent.ACTION_DOWN, 150f to 250f, buttons = BUTTON)
        send(MotionEvent.ACTION_MOVE, 60f to 250f, 50f to 270f, 90f to 250f)
        send(MotionEvent.ACTION_UP, 80f to 250f)
        assertEquals(4, strokes.size)
    }

    @Test
    fun trailIsSplitWhereItLeavesTheCell() = onHost {
        send(MotionEvent.ACTION_DOWN, 200f to 300f, buttons = BUTTON)
        send(MotionEvent.ACTION_MOVE, 50f to 300f, 50f to 400f, 200f to 400f)
        send(MotionEvent.ACTION_UP, 200f to 400f)
        assertEquals(2, trail.size)
        assertArrayEquals(floatArrayOf(200f, 400f, 0f, 400f), trail[0].points, 0.01f)
        assertArrayEquals(floatArrayOf(0f, 600f, 200f, 600f), trail[1].points, 0.01f)
    }

    @Test
    fun tapLeavesADot() = onHost {
        send(MotionEvent.ACTION_DOWN, 300f to 200f, buttons = BUTTON)
        send(MotionEvent.ACTION_UP, 300f to 200f)
        assertArrayEquals(floatArrayOf(400f, 200f), trail.single().points, 0f)
        assertEquals(40f, trail.single().width, 0f)
    }

    @Test
    fun penStopsTheFingerAndItsPalmStaysIgnored() = onHost {
        send(MotionEvent.ACTION_DOWN, 500f to 300f, tool = FINGER, device = 1)
        send(MotionEvent.ACTION_MOVE, 520f to 300f, tool = FINGER, device = 1)
        send(MotionEvent.ACTION_DOWN, 200f to 200f, buttons = BUTTON, device = 2)
        send(MotionEvent.ACTION_MOVE, 540f to 300f, tool = FINGER, device = 1)
        send(MotionEvent.ACTION_UP, 200f to 200f, device = 2)
        send(MotionEvent.ACTION_MOVE, 560f to 300f, tool = FINGER, device = 1)
        send(MotionEvent.ACTION_UP, 560f to 300f, tool = FINGER, device = 1)
        assertEquals(
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL),
            content,
        )
        send(MotionEvent.ACTION_DOWN, 500f to 300f, tool = FINGER, device = 1)
        assertEquals(MotionEvent.ACTION_DOWN, content.last())
    }

    @Test
    fun penIsLeftToTheScreenWhileCropping() = onHost {
        zones.acceptsPen = false
        send(MotionEvent.ACTION_DOWN, 300f to 200f, buttons = BUTTON)
        send(MotionEvent.ACTION_UP, 300f to 200f)
        assertEquals(3, strokes.size)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), content)
    }

    private companion object {
        const val CUT = 1L
    }
}
