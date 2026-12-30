package com.litmus.storyboard

import com.litmus.storyboard.ink.CutPicture
import com.litmus.storyboard.ink.Drawn
import com.litmus.storyboard.ui.CutState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BoardDocumentTest {
    private var clock = 0L
    private val document = BoardDocument<String, String> { clock }.apply {
        load("제목", List(3) { CutState(it + 1L, "메모${it + 1}") }, List(3) { it + 1L to CutPicture<String, String>() }.toMap())
    }

    /** 데이터베이스를 흉내 내 받은 변화만으로 같은 내용을 만든다. */
    private val database = Database(document)

    private class Row(var text: CutText, var marks: Map<Long, String>, var images: List<String>)

    private class Database(document: BoardDocument<String, String>) {
        var title = document.title
        val rows = document.cuts.associate { it.id to Row(CutText(it.id, it.context, it.audio, it.time), emptyMap(), emptyList()) }
            .toMutableMap()
        var order = document.cuts.map { it.id }

        fun apply(change: Change<String, String>?) {
            when (change) {
                null -> Unit
                is Change.Title -> title = change.title
                is Change.Texts -> change.cuts.forEach { rows.getValue(it.id).text = it }
                is Change.Picture -> rows.getValue(change.cutId).let { row ->
                    row.marks = row.marks - change.removed.map { it.id }.toSet() + change.added.associate { it.id to it.mark }
                    change.images?.let { row.images = it }
                }
                is Change.Cuts -> {
                    change.removed.forEach { assertTrue(rows.remove(it) != null) }
                    change.added.forEach { cut ->
                        assertNull(rows.put(cut.text.id, Row(cut.text, cut.marks.associate { it.id to it.mark }, cut.images)))
                    }
                    order = change.order
                    assertEquals(rows.keys, order.toSet())
                }
            }
        }

        override fun toString() = title + order.joinToString("") { id ->
            val row = rows.getValue(id)
            "|$id ${row.text.context},${row.text.audio},${row.text.time} ${row.marks.toSortedMap()} ${row.images}"
        }
    }

    private fun shown() = document.title + document.cuts.joinToString("") { cut ->
        val picture = document.picture(cut.id)!!
        "|${cut.id} ${cut.context},${cut.audio},${cut.time} " +
            "${picture.marks.associate { it.id to it.mark }.toSortedMap()} ${picture.recorded}"
    }

    private fun apply(change: Change<String, String>?) {
        database.apply(change)
        assertEquals(shown(), database.toString())
    }

    private fun undo() = document.undo()?.also { apply(it.change) }
    private fun redo() = document.redo()?.also { apply(it.change) }
    private fun type(cutId: Long, text: String, joined: Boolean = false) =
        apply(document.type(cutId, CutField.Context, text, joined))

    @Test
    fun deletedCutComesBackWithEverythingInItsPlace() {
        apply(document.addMarks(2, listOf(Drawn(1, "a"), Drawn(2, "b"))))
        document.showImages(2, listOf("사진"))
        apply(document.recordImages(2))
        type(2, "바꾼 메모")
        val before = shown()
        apply(document.delete(setOf(2, 3)))
        assertEquals(listOf(1L), document.cuts.map { it.id })
        assertEquals(2L, undo()!!.cutId)
        assertEquals(before, shown())
        assertNull(redo()!!.cutId)
        assertEquals(listOf(1L), document.cuts.map { it.id })
    }

    @Test
    fun continuousTypingIsOneStepAndAPauseSplitsIt() {
        type(1, "가")
        clock += 500
        type(1, "가나")
        clock += 3000
        type(1, "가나다")
        undo()
        assertEquals("가나", document.cuts[0].context)
        undo()
        assertEquals("메모1", document.cuts[0].context)
        assertFalse(document.canUndo)
        redo()
        redo()
        assertEquals("가나다", document.cuts[0].context)
    }

    @Test
    fun syllableBeingComposedIsNotSplit() {
        type(1, "ㅎ")
        clock += 5000
        type(1, "하", joined = true)
        clock += 5000
        type(1, "한", joined = true)
        undo()
        assertEquals("메모1", document.cuts[0].context)
        assertFalse(document.canUndo)
    }

    @Test
    fun otherFieldOrOtherWorkEndsTheTyping() {
        type(1, "가")
        apply(document.type(1, CutField.Audio, "소리"))
        type(1, "가나")
        apply(document.addMarks(1, listOf(Drawn(1, "a"))))
        type(1, "가나다")
        listOf("가나", "가나", "가", "가", "메모1").forEach {
            undo()
            assertEquals(it, document.cuts[0].context)
        }
        assertFalse(document.canUndo)
    }

    @Test
    fun typingAfterUndoStartsANewStep() {
        apply(document.typeTitle("제목1"))
        undo()
        assertEquals("제목", document.title)
        apply(document.typeTitle("제목2"))
        assertFalse(document.canRedo)
        undo()
        assertEquals("제목", document.title)
    }

    @Test
    fun drawingScreenRevertsOnlyItsOwnCutAndTheBoardStaysInStep() {
        apply(document.addMarks(1, listOf(Drawn(1, "a"))))
        type(2, "메모")
        apply(document.addMarks(2, listOf(Drawn(2, "b"))))
        apply(document.reorder(listOf(3, 1, 2)))

        assertTrue(document.canUndo(1))
        assertFalse(document.canUndo(3))
        val reverted = document.undo(1)!!
        apply(reverted.change)
        assertTrue(document.picture(1)!!.marks.isEmpty())
        assertEquals(1, document.picture(2)!!.marks.size)
        assertNull(document.undo(1))

        undo()
        assertEquals(listOf(1L, 2L, 3L), document.cuts.map { it.id })
        undo()
        undo()
        assertFalse(document.canUndo)
        repeat(4) { redo() }
        assertFalse(document.canRedo)
        assertEquals("a", document.picture(1)!!.marks.single().mark)
        assertEquals(listOf(3L, 1L, 2L), document.cuts.map { it.id })
    }

    @Test
    fun movedCutIsTheOneToShow() {
        apply(document.reorder(listOf(2, 3, 1)))
        assertEquals(1L, undo()!!.cutId)
        assertEquals(1L, redo()!!.cutId)
        undo()
        apply(document.reorder(listOf(3, 1, 2)))
        assertEquals(3L, undo()!!.cutId)
    }

    @Test
    fun timesOfManyCutsAreOneStep() {
        apply(document.type(1, CutField.Time, "5"))
        apply(document.setTimes(setOf(1, 3), "1:20"))
        assertEquals(listOf("1:20", "", "1:20"), document.cuts.map { it.time })
        undo()
        assertEquals(listOf("5", "", ""), document.cuts.map { it.time })
        assertNull(document.setTimes(setOf(2), ""))
    }

    /** 아무 순서로 섞어 해도 화면과 데이터베이스가 같고, 끝까지 되돌리면 처음으로 돌아간다. */
    @Test
    fun randomEditsNeverDriftFromTheDatabase() {
        val random = Random(7)
        val first = shown()
        var nextId = 10L
        repeat(4000) { step ->
            clock += random.nextLong(0, 4000)
            val ids = document.cuts.map { it.id }
            val id = ids.randomOrNull(random)
            when (random.nextInt(12)) {
                0 -> apply(document.typeTitle("제목$step"))
                1 -> if (id != null) apply(document.type(id, CutField.entries.random(random), "글$step", random.nextBoolean()))
                2, 3 -> if (id != null) apply(document.addMarks(id, List(random.nextInt(1, 3)) { Drawn(nextId++, "획") }))
                4 -> if (id != null) {
                    document.showImages(id, List(random.nextInt(3)) { "사진$step-$it" })
                    apply(document.recordImages(id))
                }
                5 -> {
                    val copies = List(random.nextInt(1, 3)) {
                        CutState(nextId++, "새 컷") to CutPicture(listOf(Drawn(nextId++, "복사")), listOf("사진"))
                    }
                    apply(document.insert(random.nextInt(ids.size + 1), copies))
                }
                6 -> apply(document.delete(ids.filter { random.nextInt(4) == 0 }.toSet()))
                7 -> apply(document.reorder(ids.shuffled(random)))
                8, 9 -> undo()
                10 -> redo()
                11 -> if (id != null) apply((if (random.nextBoolean()) document.undo(id) else document.redo(id))?.change)
            }
        }
        val last = shown()
        var undone = 0
        while (undo() != null) undone++
        assertEquals(first, shown())
        repeat(undone) { redo() }
        // 다시 실행할 것이 남아 있었다면 그것까지 되살아나므로 그만큼만 다시 한다.
        assertEquals(last, shown())
    }
}
