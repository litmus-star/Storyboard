package com.litmus.storyboard

import android.graphics.Color
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.litmus.storyboard.data.BoardEntity
import com.litmus.storyboard.data.CutEntity
import com.litmus.storyboard.data.ImageEntity
import com.litmus.storyboard.data.StoryboardDatabase
import com.litmus.storyboard.data.toEntity
import com.litmus.storyboard.data.toMark
import com.litmus.storyboard.ink.EraserMark
import com.litmus.storyboard.ink.PenMark
import com.litmus.storyboard.ink.penBrush
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StrokeStorageTest {
    @Test
    fun strokeSurvivesTheDatabaseAndIsDeletedWithItsCut() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, StoryboardDatabase::class.java).build()
        val dao = db.boardDao()
        dao.createBoard(BoardEntity(1, "제목", "팀"), listOf(CutEntity(10, 1, 0), CutEntity(11, 1, 1)))

        val inputs = MutableStrokeInputBatch()
        repeat(20) {
            inputs.add(
                InputToolType.STYLUS,
                x = 100f + it * 10,
                y = 200f + it * 5,
                elapsedTimeMillis = it * 8L,
                pressure = 0.5f,
            )
        }
        dao.insertStrokes(listOf(PenMark(Stroke(penBrush(8f, Color.BLACK), inputs)).toEntity(id = 1, cutId = 10)))

        val restored = (dao.strokes(1).single().toMark() as PenMark).stroke
        assertEquals(20, restored.inputs.size)
        assertEquals(290f, restored.inputs.get(19).x, 0.1f)
        assertEquals(0.5f, restored.inputs.get(19).pressure, 0.01f)
        assertEquals(8f, restored.brush.size, 0f)
        assertEquals(Color.BLACK, restored.brush.colorIntArgb)

        dao.deleteCuts(listOf(10))
        assertEquals(0, dao.strokes(1).size)
        assertEquals(listOf(11L), dao.cuts(1).map { it.id })
        db.close()
    }

    @Test
    fun duplicatedCutKeepsItsOwnStrokesAndImages() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, StoryboardDatabase::class.java).build()
        val dao = db.boardDao()
        dao.createBoard(BoardEntity(1, "", ""), listOf(CutEntity(10, 1, 0, "메모", "소리", "2.5"), CutEntity(11, 1, 1)))
        repeat(3) { n ->
            val inputs = MutableStrokeInputBatch()
            repeat(5) { inputs.add(InputToolType.STYLUS, x = n * 100f + it, y = 10f, elapsedTimeMillis = it * 8L) }
            dao.insertStrokes(listOf(PenMark(Stroke(penBrush(4f + n, Color.BLACK), inputs)).toEntity(id = n + 1L, cutId = 10)))
        }
        val images = listOf(
            ImageEntity(20, 10, "a.png", 0f, 0f, 800f, 500f, 0),
            ImageEntity(21, 10, "b.jpg", 100f, 50f, 400f, 300f, 1, 0.1f, 0.2f, 0.9f, 0.8f),
        )
        dao.insertImages(images)

        dao.arrangeCuts(
            deleted = emptyList(),
            cuts = listOf(CutEntity(12, 1, 0, "메모", "소리", "2.5")),
            strokes = dao.strokes(1).map { it.toMark().toEntity(id = it.id + 3, cutId = 12) },
            images = images.map { it.copy(id = it.id + 10, cutId = 12) },
            orderedIds = listOf(10, 12, 11),
        )

        assertEquals(listOf(10L, 12L, 11L), dao.cuts(1).map { it.id })
        assertEquals(listOf(4f, 5f, 6f), dao.strokes(1).filter { it.cutId == 12L }.map { it.size })

        // 한쪽을 지워도 다른 쪽의 그림과 이미지, 함께 쓰는 파일은 남는다.
        dao.deleteCuts(listOf(10))
        assertEquals(3, dao.strokes(1).size)
        assertEquals(listOf(30L, 31L), dao.images(1).map { it.id })
        assertEquals(images[1].copy(id = 31, cutId = 12), dao.images(1).last())
        assertEquals(setOf("a.png", "b.jpg"), dao.imageFiles().toSet())
        db.close()
    }

    @Test
    fun eraserMarkSurvivesTheDatabaseAndDuplication() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, StoryboardDatabase::class.java).build()
        val dao = db.boardDao()
        dao.createBoard(BoardEntity(1, "", ""), listOf(CutEntity(10, 1, 0)))
        val points = floatArrayOf(1.5f, 2.25f, 800f, 999.75f, -3f, 0f)
        dao.insertStrokes(listOf(EraserMark(40f, points).toEntity(id = 1, cutId = 10)))
        val copy = dao.strokes(1).single().toMark().toEntity(id = 2, cutId = 11)
        dao.arrangeCuts(emptyList(), listOf(CutEntity(11, 1, 0)), listOf(copy), emptyList(), listOf(10, 11))
        assertEquals(listOf(10L, 11L), dao.strokes(1).map { it.cutId })
        dao.strokes(1).forEach {
            val mark = it.toMark() as EraserMark
            assertEquals(40f, mark.width, 0f)
            assertArrayEquals(points, mark.points, 0f)
        }
        db.close()
    }

    /** 삭제했다가 되살리거나 복제한 획을 다시 저장해도 원래 자료와 한 바이트도 다르지 않아야 한다. */
    @Test
    fun savingALoadedStrokeAgainChangesNothing() {
        val random = kotlin.random.Random(3)
        repeat(30) { n ->
            val inputs = MutableStrokeInputBatch()
            repeat(80) {
                inputs.add(
                    InputToolType.STYLUS,
                    x = random.nextFloat() * 1600,
                    y = random.nextFloat() * 1000,
                    elapsedTimeMillis = it * 7L,
                    pressure = random.nextFloat(),
                )
            }
            val first = PenMark(Stroke(penBrush(8f, Color.BLACK), inputs)).toEntity(id = n + 1L, cutId = 10)
            val again = first.toMark().toEntity(id = n + 1L, cutId = 10)
            assertArrayEquals(first.inputs, again.inputs)
        }
    }

    @Test
    fun imagesOfACutAreReplacedWithoutTouchingOthers() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, StoryboardDatabase::class.java).build()
        val dao = db.boardDao()
        dao.createBoard(BoardEntity(1, "", ""), listOf(CutEntity(10, 1, 0), CutEntity(11, 1, 1)))
        val a = ImageEntity(20, 10, "a.png", 0f, 0f, 800f, 500f, 0)
        val b = ImageEntity(21, 10, "b.jpg", 100f, 50f, 400f, 300f, 1, 0.1f, 0.2f, 0.9f, 0.8f)
        val other = ImageEntity(22, 11, "c.png", 0f, 0f, 10f, 10f, 0)
        dao.insertImages(listOf(a, b, other))
        dao.replaceImages(10, listOf(b.copy(position = 0)))
        assertEquals(setOf(b.copy(position = 0), other), dao.images(1).toSet())
        dao.replaceImages(10, listOf(a, b))
        assertEquals(listOf(a, b), dao.images(1).filter { it.cutId == 10L })
        db.close()
    }

    @Test
    fun restoredStrokeGoesBackToItsPlace() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, StoryboardDatabase::class.java).build()
        val dao = db.boardDao()
        dao.createBoard(BoardEntity(1, "", ""), listOf(CutEntity(10, 1, 0)))
        val strokes = List(3) { n ->
            val inputs = MutableStrokeInputBatch()
            repeat(5) { inputs.add(InputToolType.STYLUS, x = n * 100f + it, y = 10f, elapsedTimeMillis = it * 8L) }
            PenMark(Stroke(penBrush(4f + n, Color.BLACK), inputs)).toEntity(id = n + 1L, cutId = 10)
        }
        dao.insertStrokes(strokes)
        dao.changeStrokes(deleted = listOf(1, 2), inserted = emptyList())
        assertEquals(listOf(3L), dao.strokes(1).map { it.id })
        dao.changeStrokes(deleted = emptyList(), inserted = strokes.take(2))
        assertEquals(listOf(4f, 5f, 6f), dao.strokes(1).map { it.size })
        assertEquals(3L, dao.lastStrokeId())
        db.close()
    }
}
