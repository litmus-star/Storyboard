package com.litmus.storyboard

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.litmus.storyboard.data.BoardContent
import com.litmus.storyboard.data.CutEntity
import com.litmus.storyboard.data.ImageFiles
import com.litmus.storyboard.pdf.BoardPdf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.OutputStream

@RunWith(AndroidJUnit4::class)
class BoardPdfTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "pdf-test")
    private val files = ImageFiles(File(folder, "images"), context.contentResolver)

    @Before
    @After
    fun clear() {
        folder.deleteRecursively()
        folder.mkdirs()
    }

    private fun <T> render(content: BoardContent, use: (PdfRenderer) -> T): T {
        val file = File(folder, "a.pdf")
        runBlocking { file.outputStream().use { BoardPdf(files).write(content, it) {} } }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use(use)
        }
    }

    @Test
    fun fiveCutsFitOnOnePage() {
        listOf(0 to 1, 1 to 1, 5 to 1, 6 to 2, 12 to 3).forEach { (cuts, pages) ->
            assertEquals("컷 ${cuts}개", pages, render(sampleBoard(files, cuts)) { it.pageCount })
        }
    }

    @Test
    fun picturesAndErasuresAreOnThePage() = render(sampleBoard(files)) { pdf ->
        val page = pdf.openPage(0)
        val scale = 4
        val bitmap = Bitmap.createBitmap(page.width * scale, page.height * scale, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
        page.close()
        // 그림칸의 왼쪽 위와 크기. BoardPdf의 양식 비율로 계산한 값이다.
        val unit = (595 - 48) / 887f
        val left = 24 + unit * 63 + 1.8f
        val width = unit * 346 - 3.6f
        fun pixel(cut: Int, x: Float, y: Float): Int {
            val row = width / 1.6f + 1.8f
            val top = 24 + 30 + 10 + 20 + cut * row + 0.9f
            return bitmap.getPixel(((left + x / 1600 * width) * scale).toInt(), ((top + y / 1600 * width) * scale).toInt())
        }
        fun dark(cut: Int, x: Float, y: Float) = Color.luminance(pixel(cut, x, y)) < 0.3f
        // 컷 3의 굵은 물결은 지운 곳만 비어 있다.
        val wave = { x: Float -> 800 + kotlin.math.sin((x - 100) / 11.7f / 9) * 60 }
        assertTrue(dark(2, 500f, wave(500f)))
        assertTrue(!dark(2, 790f, wave(790f)))
        assertTrue(dark(2, 1200f, wave(1200f)))
        // 컷 2의 이미지 네 칸
        assertEquals(0xE5.toFloat(), Color.red(pixel(1, 400f, 300f)).toFloat(), 8f)
        assertEquals(0xF6.toFloat(), Color.blue(pixel(1, 400f, 700f)).toFloat(), 8f)
    }

    @Test
    fun longMemoContinuesWithoutLosingText() = assertNothingLost(900) { copy(context = it) }

    @Test
    fun longTimeContinuesWithoutLosingText() = assertNothingLost(60) { copy(time = it) }

    private fun assertNothingLost(count: Int, fill: CutEntity.(String) -> CutEntity) {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        val words = (1..count).map { "w$it" }
        val sample = sampleBoard(files, 2)
        val content = BoardContent(
            sample.board,
            listOf(sample.cuts[0].fill(words.joinToString(" ")), sample.cuts[1]),
            sample.strokes,
            sample.images,
        )
        val text = render(content) { pdf ->
            (0 until pdf.pageCount).joinToString(" ") { i ->
                pdf.openPage(i).use { page -> page.textContents.joinToString(" ") { it.text } }
            }
        }
        val found = text.split(Regex("\\s+")).toSet()
        assertEquals(emptyList<String>(), words.filter { it !in found })
        assertTrue("계속" in found)
        assertTrue("둘째" in found)
    }

    @Test
    fun failureAndCancellationAreReported() {
        val content = sampleBoard(files)
        val full = object : OutputStream() {
            override fun write(b: Int) = throw IOException("가득 참")
        }
        assertThrows(IOException::class.java) { runBlocking { BoardPdf(files).write(content, full) {} } }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                async {
                    BoardPdf(files).write(content, OutputStream.nullOutputStream()) { if (it == 2) cancel() }
                }.await()
            }
        }
    }
}
