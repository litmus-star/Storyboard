package com.litmus.storyboard.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.snapshots.Snapshot
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import com.litmus.storyboard.ui.CELL_WIDTH

/** 화면에 보이는 그림칸 하나. [full]은 칸 전체, [visible]은 스크롤로 가려지지 않은 부분이다. */
class InkZone(val cutId: Long, val full: RectF, val visible: RectF)

/** 지금 화면에 있는 그림칸들의 위치. 키는 칸 컴포저블마다 하나씩 만든다. */
class InkZones {
    private val zones = HashMap<Any, InkZone>()

    fun put(key: Any, zone: InkZone) {
        zones[key] = zone
    }

    fun remove(key: Any) {
        zones.remove(key)
    }

    /** 펜이 그림칸에 닿으면 부른다. 미끄러지거나 확대되던 목록을 세우는 데 쓴다. */
    var onPenDown: () -> Unit = {}

    /** 이미지를 자르는 동안에는 펜으로 그리지 않는다. */
    var acceptsPen = true

    /**
     * 펜이 마지막으로 닿아 있거나 가까이 있던 시각. 이 무렵의 터치는 손바닥일 수 있다.
     * 값은 [MotionEvent.getEventTime]과 같은 시계다.
     */
    var penUsedAt = 0L

    fun at(x: Float, y: Float): InkZone? =
        if (acceptsPen) zones.values.firstOrNull { it.visible.contains(x, y) } else null
}

/** 그림칸에서 펜으로 한 일을 받는다. 좌표는 모두 그림칸 기준이다. */
interface PenListener {
    val brush: Brush

    /** 지우개의 지름 */
    val eraserSize: Float

    /** 펜 버튼을 누르지 않아도 지우는지 */
    val erasing: Boolean

    /** 펜이 그림칸에 닿았다. 획이나 지우개질은 이다음에 시작한다. */
    fun onPenDown()
    fun onStroke(cutId: Long, stroke: Stroke)

    /** 지우는 중이다. [marks]는 펜을 댄 뒤로 지금까지의 자국 전부다. */
    fun onErase(cutId: Long, marks: List<EraserMark>)

    /** 지우개질이 끝났다. 마지막으로 [onErase]에 보낸 자국이 최종 모습이다. */
    fun onEraseEnd(cutId: Long)
}

/**
 * 화면 전체를 감싸며 펜 입력을 나눈다. 그림칸 위에서 시작한 펜은 그리거나 지우는 데 쓰고,
 * 손가락과 그 밖의 펜 입력은 [content]로 보내 스크롤, 탭, 글자 입력에 쓰게 한다.
 */
@SuppressLint("ViewConstructor")
class InkHostLayout(
    context: Context,
    content: View,
    private val zones: InkZones,
    private val listener: PenListener,
) : FrameLayout(context), InProgressStrokesFinishedListener {

    private val inkView = InProgressStrokesView(context)
    private val predictor = MotionEventPredictor.newInstance(this)
    private val strokeOwners = HashMap<InProgressStrokeId, Long>()

    private var activePointerId = NO_POINTER
    private var activeDeviceId = 0

    /** 지우는 중이면 그 상태. 지울지는 펜을 댈 때 정하고 뗄 때까지 바꾸지 않는다. */
    private var erasure: Erasure? = null

    /**
     * 지금 [content]로 보내고 있는 터치의 기기. 펜을 대면 null이 되어, 펜을 뗀 뒤에도
     * 화면에 닿아 있는 손바닥을 새 터치가 시작될 때까지 무시한다.
     */
    private var contentDeviceId: Int? = null

    private val density = resources.displayMetrics.density
    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(inkView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        inkView.addFinishedStrokesListener(this)
        inkView.eagerInit()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val standard = SAMSUNG_BUTTON_ACTIONS[event.actionMasked] ?: return dispatch(event, buttonAction = false)
        val copy = MotionEvent.obtain(event)
        copy.action = standard
        return dispatch(copy, buttonAction = true).also { copy.recycle() }
    }

    /** [buttonAction]은 펜 버튼을 누른 채 보내는 삼성 고유 이벤트였는지다. */
    private fun dispatch(event: MotionEvent, buttonAction: Boolean): Boolean {
        val action = event.actionMasked
        if (activePointerId != NO_POINTER) {
            val sameDevice = event.deviceId == activeDeviceId
            if (action != MotionEvent.ACTION_DOWN || !sameDevice) {
                if (sameDevice) continuePen(event)
                return true
            }
            // 떼는 신호 없이 새 입력이 시작된 경우
            if (erasure != null) endErase() else inkView.cancelUnfinishedStrokes()
            activePointerId = NO_POINTER
        }

        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val index = event.actionIndex
            val tool = event.getToolType(index)
            val isPen = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
            val zone = if (isPen) zones.at(event.getX(index), event.getY(index)) else null
            if (zone != null) {
                // 손가락이나 손바닥이 먼저 하던 스크롤, 탭, 이미지 이동을 멈춘다.
                if (contentDeviceId != null) cancelContentGesture(event)
                contentDeviceId = null
                requestUnbufferedDispatch(event)
                activePointerId = event.getPointerId(index)
                activeDeviceId = event.deviceId
                zones.penUsedAt = event.eventTime
                listener.onPenDown()

                val button = event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
                if (tool == MotionEvent.TOOL_TYPE_ERASER || button || buttonAction || listener.erasing) {
                    startErase(event, index, zone)
                } else {
                    startStroke(event, zone)
                }
                return true
            }
        }
        return dispatchToContent(event)
    }

    private fun dispatchToContent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> contentDeviceId = event.deviceId
            // 다른 기기의 터치가 섞이면 콘텐츠가 손가락을 혼동한다.
            else -> if (event.deviceId != contentDeviceId) return true
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            contentDeviceId = null
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) zones.penUsedAt = event.eventTime
        return super.dispatchHoverEvent(event)
    }

    private fun startStroke(event: MotionEvent, zone: InkZone) {
        // 그리는 동안에도 선이 칸 밖으로 보이지 않게 한다.
        inkView.maskPath = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            addRect(zone.visible, Path.Direction.CW)
        }
        val screenToWorld = Matrix().apply {
            setTranslate(-zone.full.left, -zone.full.top)
            val scale = CELL_WIDTH / zone.full.width()
            postScale(scale, scale)
        }
        predictor.record(event)
        val id = inkView.startStroke(event, activePointerId, listener.brush, screenToWorld)
        strokeOwners[id] = zone.cutId
    }

    private fun startErase(event: MotionEvent, index: Int, zone: InkZone) {
        val x = event.getX(index)
        val y = event.getY(index)
        erasure = Erasure(zone, listener.eraserSize, x, y)
        eraseTo(x, y)
        showErasure()
    }

    private fun continuePen(event: MotionEvent) {
        val pointerId = activePointerId
        val index = event.findPointerIndex(pointerId)
        if (index >= 0) zones.penUsedAt = event.eventTime

        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            // 이미 지워져 보이므로 취소되어도 한 단계로 남긴다.
            if (erasure != null) endErase() else inkView.cancelStroke(event, pointerId)
            activePointerId = NO_POINTER
            return
        }
        if (index < 0) return

        val released = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> event.actionIndex == index
            else -> false
        }
        if (erasure != null) {
            // 빠르게 그으면 여러 점이 한 이벤트에 묶여 온다.
            repeat(event.historySize) { eraseTo(event.getHistoricalX(index, it), event.getHistoricalY(index, it)) }
            eraseTo(event.getX(index), event.getY(index))
            showErasure()
            if (released) endErase()
        } else {
            predictor.record(event)
            when {
                released && event.isCanceledPointer() -> inkView.cancelStroke(event, pointerId)
                released -> inkView.finishStroke(event, pointerId)
                event.actionMasked == MotionEvent.ACTION_MOVE -> {
                    val prediction = predictor.predict()
                    inkView.addToStroke(event, pointerId, prediction)
                    prediction?.recycle()
                }
            }
        }
        if (released) activePointerId = NO_POINTER
    }

    private fun eraseTo(x: Float, y: Float) {
        val erasure = erasure ?: return
        val zone = erasure.zone
        val scale = CELL_WIDTH / zone.full.width()
        // 칸 밖으로 나가 보이지 않는 곳은 지우지 않는다. 다시 들어오면 새 자국으로 잇는다.
        val inside = clipToBounds(erasure.x, erasure.y, x, y, zone.visible)
        if (inside != null) {
            val (x0, y0, x1, y1) = inside
            val mark = erasure.current ?: EraserMark(erasure.width).also {
                it.append((x0 - zone.full.left) * scale, (y0 - zone.full.top) * scale)
                erasure.marks += it
                erasure.current = it
            }
            mark.append((x1 - zone.full.left) * scale, (y1 - zone.full.top) * scale)
        }
        if (!zone.visible.contains(x, y)) erasure.current = null
        erasure.x = x
        erasure.y = y
    }

    private fun showErasure() {
        val erasure = erasure ?: return
        listener.onErase(erasure.zone.cutId, erasure.marks.toList())
        invalidate()
    }

    private fun endErase() {
        val cutId = erasure?.zone?.cutId ?: return
        erasure = null
        listener.onEraseEnd(cutId)
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val erasure = erasure ?: return
        // 어두운 사진 위에서도 보이도록 흰 선 위에 검은 선을 겹친다.
        val radius = erasure.width / 2 * erasure.zone.full.width() / CELL_WIDTH
        eraserPaint.color = Color.WHITE
        eraserPaint.strokeWidth = 4 * density
        canvas.drawCircle(erasure.x, erasure.y, radius, eraserPaint)
        eraserPaint.color = Color.BLACK
        eraserPaint.strokeWidth = 1.5f * density
        canvas.drawCircle(erasure.x, erasure.y, radius, eraserPaint)
    }

    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        strokes.forEach { (id, stroke) ->
            strokeOwners.remove(id)?.let { cutId -> listener.onStroke(cutId, stroke) }
        }
        // 완성된 획이 같은 프레임에 그림칸에 나타나야 깜빡이지 않는다.
        Snapshot.sendApplyNotifications()
        inkView.removeFinishedStrokes(strokes.keys)
    }

    private fun cancelContentGesture(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun MotionEvent.isCanceledPointer(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            flags and MotionEvent.FLAG_CANCELED != 0

    /** 지우개질 한 번. [x], [y]는 마지막으로 지나간 화면 위치다. */
    private class Erasure(val zone: InkZone, val width: Float, var x: Float, var y: Float) {
        val marks = mutableListOf<EraserMark>()

        /** 이어서 긋고 있는 자국. 칸 밖에 있는 동안에는 null이다. */
        var current: EraserMark? = null
    }

    private companion object {
        const val NO_POINTER = -1

        /** 일부 삼성 기기는 펜 버튼을 누른 채 화면에 대면 표준 동작 대신 이 값을 보낸다. */
        val SAMSUNG_BUTTON_ACTIONS = mapOf(
            211 to MotionEvent.ACTION_DOWN,
            212 to MotionEvent.ACTION_UP,
            213 to MotionEvent.ACTION_MOVE,
            214 to MotionEvent.ACTION_CANCEL,
        )
    }
}
