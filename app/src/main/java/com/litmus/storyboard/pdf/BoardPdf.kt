package com.litmus.storyboard.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.text.LineBreaker
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.withTranslation
import com.litmus.storyboard.data.BoardContent
import com.litmus.storyboard.data.BoardStore.Companion.CUTS_PER_PAGE
import com.litmus.storyboard.data.CutEntity
import com.litmus.storyboard.data.ImageFiles
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** 받은 양식대로 A4 세로 한 장에 컷 다섯 개씩 놓는다. 길이의 단위는 포인트(1/72인치)다. */
class BoardPdf(files: ImageFiles) {
    private val painter = CutPainter(files)

    /** [onProgress]에는 그림을 넣은 컷의 수를 알린다. */
    suspend fun write(content: BoardContent, out: OutputStream, onProgress: (Int) -> Unit) {
        val rows = content.cuts.flatMapIndexed { i, cut -> rowsOf(i + 1, cut) }
        val pages = rows.chunked(CUTS_PER_PAGE).ifEmpty { listOf(emptyList()) }
        val strokes = content.strokes.groupBy { it.cutId }
        val images = content.images.groupBy { it.cutId }

        val document = PdfDocument()
        try {
            var done = 0
            pages.forEachIndexed { index, page ->
                val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, index + 1).create()
                val pdfPage = document.startPage(info)
                try {
                    val canvas = pdfPage.canvas
                    drawHeader(canvas, content.board.title, "${index + 1} / ${pages.size}")
                    repeat(CUTS_PER_PAGE) { slot ->
                        coroutineContext.ensureActive()
                        val row = page.getOrNull(slot)
                        val picture = row?.pictureOf?.let { painter.paint(strokes[it].orEmpty(), images[it].orEmpty()) }
                        drawRow(canvas, TABLE_TOP + HEADER_HEIGHT + slot * ROW_HEIGHT, row, picture)
                        if (row?.pictureOf != null) onProgress(++done)
                    }
                } finally {
                    // 쓰던 페이지를 끝내지 않으면 문서를 닫을 수 없다.
                    document.finishPage(pdfPage)
                }
            }
            val checked = CheckedOutput(out, coroutineContext)
            document.writeTo(checked)
            checked.rethrow()
        } finally {
            document.close()
        }
    }

    /** 표의 한 줄. 메모가 길면 컷 하나가 여러 줄을 쓴다. */
    private class Row(
        val number: String,
        val pictureOf: Long?,
        val context: StaticLayout?,
        val audio: StaticLayout?,
        val time: StaticLayout?,
    )

    private fun rowsOf(number: Int, cut: CutEntity): List<Row> {
        val context = fit(cut.context, CONTEXT_WIDTH - PADDING * 2)
        val audio = fit(cut.audio, AUDIO_WIDTH - PADDING * 2)
        val time = fit(cut.time, TIME_RIGHT - TIME_LEFT - TIME_PADDING * 2)
        return List(maxOf(1, context.size, audio.size, time.size)) { i ->
            Row(
                number = if (i == 0) "$number" else "$number\n계속",
                pictureOf = cut.id.takeIf { i == 0 },
                context = context.getOrNull(i),
                audio = audio.getOrNull(i),
                time = time.getOrNull(i),
            )
        }
    }

    /** 칸에 들어갈 때까지 글자를 줄이고, 읽을 수 있는 가장 작은 크기로도 넘치면 여러 칸으로 나눈다. */
    private fun fit(text: String, width: Float): List<StaticLayout> {
        if (text.isBlank()) return emptyList()
        val height = ROW_HEIGHT - PADDING * 2
        var size = BODY_SIZE
        while (true) {
            val layout = layout(text, textPaint(size), width)
            if (layout.height <= height) return listOf(layout)
            if (size <= SMALLEST_SIZE) return split(text, layout, width, height)
            size -= 0.5f
        }
    }

    private fun split(text: String, whole: StaticLayout, width: Float, height: Float): List<StaticLayout> {
        val parts = mutableListOf<StaticLayout>()
        var first = 0
        while (first < whole.lineCount) {
            var last = first
            while (last + 1 < whole.lineCount && whole.getLineBottom(last + 1) - whole.getLineTop(first) <= height) {
                last++
            }
            // 끝의 줄바꿈을 남기면 빈 줄이 하나 더 생긴다.
            val part = text.substring(whole.getLineStart(first), whole.getLineEnd(last)).removeSuffix("\n")
            parts += layout(part, whole.paint, width)
            first = last + 1
        }
        return parts
    }

    private fun drawHeader(canvas: Canvas, title: String, page: String) {
        val numberPaint = textPaint(BODY_SIZE)
        val numberWidth = numberPaint.measureText(page)
        val baseline = MARGIN + TITLE_HEIGHT - 11f
        canvas.drawText(page, PAGE_WIDTH - MARGIN - numberWidth, baseline, numberPaint)

        val bold = textPaint(TITLE_SIZE, bold = true)
        canvas.drawText(TITLE_LABEL, MARGIN, baseline, bold)
        val left = MARGIN + bold.measureText(TITLE_LABEL) + 6f
        val width = PAGE_WIDTH - MARGIN - numberWidth - 12f - left
        var size = TITLE_SIZE
        while (size > SMALLEST_SIZE && textPaint(size).measureText(title) > width) size -= 0.5f
        if (textPaint(size).measureText(title) <= width) {
            canvas.drawText(title, left, baseline, textPaint(size))
        } else {
            val lines = StaticLayout.Builder
                .obtain(title, 0, title.length, textPaint(size), width.toInt())
                .setIncludePad(false)
                .setMaxLines(3)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
            canvas.withTranslation(left, MARGIN + TITLE_HEIGHT - 6f - lines.height) { lines.draw(this) }
        }
        val y = MARGIN + TITLE_HEIGHT - 2f
        canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, line(2f))

        // 열 이름
        val top = TABLE_TOP
        val bottom = top + HEADER_HEIGHT
        box(canvas, CUT_LEFT, top, CUT_RIGHT, bottom)
        box(canvas, VIDEO_LEFT, top, TIME_RIGHT, bottom)
        val heading = textPaint(BODY_SIZE, bold = true)
        listOf(
            Triple("Cut", CUT_LEFT, CUT_RIGHT),
            Triple("Video", VIDEO_LEFT, CONTEXT_LEFT),
            Triple("Context", CONTEXT_LEFT, AUDIO_LEFT),
            Triple("Audio", AUDIO_LEFT, TIME_LEFT),
            Triple("Time", TIME_LEFT, TIME_RIGHT),
        ).forEach { (name, left, right) ->
            val y = (top + bottom) / 2 - (heading.ascent() + heading.descent()) / 2
            canvas.drawText(name, (left + right - heading.measureText(name)) / 2, y, heading)
        }
        columnLines(canvas, top, bottom)
    }

    private fun drawRow(canvas: Canvas, top: Float, row: Row?, picture: Bitmap?) {
        val bottom = top + ROW_HEIGHT
        box(canvas, CUT_LEFT, top, CUT_RIGHT, bottom)
        box(canvas, CONTEXT_LEFT, top, TIME_RIGHT, bottom)
        columnLines(canvas, top, bottom)

        val half = THICK / 2
        val frame = RectF(VIDEO_LEFT + half, top, CONTEXT_LEFT - half, bottom)
        if (picture != null) {
            val inside = RectF(frame.left + half, top + half, frame.right - half, bottom - half)
            // 획만 있는 비트맵은 투명도만 담고 있어 이 색으로 찍힌다.
            canvas.drawBitmap(picture, null, inside, Paint(Paint.FILTER_BITMAP_FLAG).apply { color = Color.BLACK })
        }
        canvas.drawRect(frame, line(THICK))

        if (row == null) return
        val number = textPaint(BODY_SIZE, bold = true)
        row.number.split("\n").forEachIndexed { i, text ->
            centered(canvas, text, CUT_LEFT, CUT_RIGHT, top + PADDING + i * number.fontSpacing, number)
        }
        row.context?.let { canvas.withTranslation(CONTEXT_LEFT + PADDING, top + PADDING) { it.draw(this) } }
        row.audio?.let { canvas.withTranslation(AUDIO_LEFT + PADDING, top + PADDING) { it.draw(this) } }
        row.time?.let { canvas.withTranslation(TIME_LEFT + TIME_PADDING, top + PADDING) { it.draw(this) } }
    }

    private fun centered(canvas: Canvas, text: String, left: Float, right: Float, top: Float, paint: Paint) =
        canvas.drawText(text, (left + right - paint.measureText(text)) / 2, top - paint.ascent(), paint)

    private fun box(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float) =
        canvas.drawRect(left, top, right, bottom, line(THIN))

    private fun columnLines(canvas: Canvas, top: Float, bottom: Float) {
        canvas.drawLine(CONTEXT_LEFT, top, CONTEXT_LEFT, bottom, line(THIN))
        canvas.drawLine(TIME_LEFT, top, TIME_LEFT, bottom, line(THIN))
        val dotted = line(THIN).apply { pathEffect = DashPathEffect(floatArrayOf(1.2f, 1.8f), 0f) }
        canvas.drawLine(AUDIO_LEFT, top, AUDIO_LEFT, bottom, dotted)
    }

    private fun line(width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        color = Color.BLACK
    }

    private fun textPaint(size: Float, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        color = Color.BLACK
        // 화면에 맞춘 정수 폭을 쓰면 인쇄할 때 글자 간격이 고르지 않다.
        isSubpixelText = true
        isLinearText = true
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun layout(text: String, paint: TextPaint, width: Float) =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt())
            .setIncludePad(false)
            .setLineSpacing(0f, 1.15f)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
            .build()

    /** PdfDocument는 쓰는 중의 오류를 삼킬 수 있어 따로 기억한다. 취소하면 여기서 멈춘다. */
    private class CheckedOutput(private val out: OutputStream, private val context: CoroutineContext) : OutputStream() {
        private var failure: IOException? = null

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            failure?.let { throw it }
            try {
                context.ensureActive()
                out.write(b, off, len)
            } catch (e: Exception) {
                val wrapped = e as? IOException ?: IOException(e)
                failure = wrapped
                throw wrapped
            }
        }

        fun rethrow() {
            context.ensureActive()
            failure?.let { throw it }
        }
    }

    private companion object {
        const val PAGE_WIDTH = 595
        const val PAGE_HEIGHT = 842
        const val MARGIN = 24f
        const val THIN = 0.6f
        const val THICK = 1.8f
        const val PADDING = 5f

        /** Time 칸은 좁아서 좌우 여백을 줄인다. */
        const val TIME_PADDING = 2.5f

        const val TITLE_LABEL = "Title :"
        const val TITLE_SIZE = 12f
        const val BODY_SIZE = 8.5f
        const val SMALLEST_SIZE = 6.5f

        /** 받은 양식에서 잰 열 너비 비율 */
        const val UNIT = (PAGE_WIDTH - MARGIN * 2) / 887f
        const val CUT_LEFT = MARGIN
        const val CUT_RIGHT = CUT_LEFT + UNIT * 38
        const val VIDEO_LEFT = CUT_RIGHT + UNIT * 25
        const val CONTEXT_LEFT = VIDEO_LEFT + UNIT * 346
        const val CONTEXT_WIDTH = UNIT * 278
        const val AUDIO_LEFT = CONTEXT_LEFT + CONTEXT_WIDTH
        const val AUDIO_WIDTH = UNIT * 147
        const val TIME_LEFT = AUDIO_LEFT + AUDIO_WIDTH
        const val TIME_RIGHT = TIME_LEFT + UNIT * 53

        /** 테두리를 뺀 그림칸이 16:10이 되는 높이. 위아래 테두리는 이웃한 줄과 반씩 나눈다. */
        const val ROW_HEIGHT = (UNIT * 346 - THICK * 2) / 1.6f + THICK

        const val TITLE_HEIGHT = 30f
        const val TABLE_TOP = MARGIN + TITLE_HEIGHT + 10f
        const val HEADER_HEIGHT = 20f
    }
}
