package com.litmus.storyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import com.litmus.storyboard.data.BoardContent
import com.litmus.storyboard.data.BoardEntity
import com.litmus.storyboard.data.CutEntity
import com.litmus.storyboard.data.ImageEntity
import com.litmus.storyboard.data.ImageFiles
import com.litmus.storyboard.data.StrokeEntity
import com.litmus.storyboard.data.toEntity
import com.litmus.storyboard.ink.EraserMark
import com.litmus.storyboard.ink.PenMark
import com.litmus.storyboard.ink.penBrush
import kotlin.math.sin

/** 물결 획 세 개를 그리고 가운데를 세로로 지운 다음 한 획을 더 그은 것 */
fun sampleStrokes(cutId: Long, firstId: Long): List<StrokeEntity> {
    fun wave(y: Float, size: Float) = PenMark(
        Stroke(
            penBrush(size),
            MutableStrokeInputBatch().apply {
                repeat(120) {
                    add(
                        InputToolType.STYLUS,
                        x = 100f + it * 11.7f,
                        y = y + sin(it / 9f) * 60,
                        elapsedTimeMillis = it * 8L,
                        pressure = 0.3f + 0.4f * it / 120,
                    )
                }
            },
        ),
    )
    val marks = listOf(
        wave(200f, 8f),
        wave(500f, 14f),
        wave(800f, 28f),
        EraserMark(96f, floatArrayOf(800f, 50f, 820f, 400f, 780f, 950f)),
        wave(650f, 8f),
    )
    return marks.mapIndexed { i, mark -> mark.toEntity(firstId + i, cutId) }
}

/** 색이 다른 네 칸짜리 이미지를 만들어 그 이름을 돌려준다. */
fun sampleImage(files: ImageFiles, extension: String): String {
    val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    listOf(0xFFE57373, 0xFF81C784, 0xFF64B5F6, 0xFFFFD54F).forEachIndexed { i, color ->
        val x = i % 2 * 400f
        val y = i / 2 * 300f
        canvas.drawRect(x, y, x + 400, y + 300, Paint().apply { this.color = color.toInt() })
    }
    val file = files.create(extension)
    val format = if (extension == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
    file.outputStream().use { bitmap.compress(format, 92, it) }
    return file.name
}

/** 컷 1에는 획과 자른 이미지, 컷 2에는 같은 이미지, 컷 3에는 획만 있다. 나머지는 메모뿐이다. */
fun sampleBoard(files: ImageFiles, cutCount: Int = 5): BoardContent {
    val cuts = List(cutCount) {
        CutEntity(it + 1L, 1, it, "메모 ${it + 1}\n둘째 줄 \"따옴표\" \\ / 🙂", "효과음 ${it + 1}", "${it + 1}.5")
    }
    val png = sampleImage(files, "png")
    val jpg = sampleImage(files, "jpg")
    val images = listOf(
        ImageEntity(1, 1, png, 700.123f, 33.3f, 600f, 450.7f, 0, 0.1f, 0f, 0.9f, 0.77f),
        ImageEntity(2, 1, jpg, -50f, 500f, 480f, 360f, 1),
        ImageEntity(3, 2, png, 133.33f, 0f, 1333.33f, 1000f, 0),
    )
    return BoardContent(
        BoardEntity(1, "새벽 / 지하철: 1부", "팀"),
        cuts,
        sampleStrokes(1, 1) + sampleStrokes(3, 10),
        images,
    ).let { all ->
        val ids = cuts.map { it.id }
        BoardContent(all.board, cuts, all.strokes.filter { it.cutId in ids }, images.filter { it.cutId in ids })
    }
}
