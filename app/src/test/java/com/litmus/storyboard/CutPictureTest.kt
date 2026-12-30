package com.litmus.storyboard

import com.litmus.storyboard.ink.CutPicture
import com.litmus.storyboard.ink.Drawn
import com.litmus.storyboard.ui.CutState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CutPictureTest {
    private class Picture(marks: List<Drawn<String>> = emptyList(), images: List<String> = emptyList()) {
        private val document = BoardDocument<String, String>().apply {
            load("", listOf(CutState(1)), mapOf(1L to CutPicture(marks, images)))
        }
        private val picture get() = document.picture(1)!!
        val marks get() = picture.marks
        val images get() = picture.images
        val canUndo get() = document.canUndo(1)
        val canRedo get() = document.canRedo(1)
        fun add(marks: List<Drawn<String>>) = document.addMarks(1, marks)
        fun showImages(images: List<String>) = document.showImages(1, images)
        fun recordImages() = document.recordImages(1) != null
        fun undo() = document.undo(1)?.change as Change.Picture?
        fun redo() = document.redo(1)?.change as Change.Picture?
    }

    private val picture = Picture()
    private val shown get() = picture.marks.joinToString("") { it.mark }

    private fun draw(vararg names: String) = names.forEach { gesture(it) }

    private fun gesture(vararg names: String) =
        picture.add(names.map { Drawn(id = it[0].code.toLong(), mark = it) })

    private fun setImages(vararg names: String): Boolean {
        picture.showImages(names.toList())
        return picture.recordImages()
    }

    @Test
    fun oneErasingGestureIsOneStep() {
        draw("a", "b")
        gesture("c", "d")
        val change = picture.undo()!!
        assertEquals("ab", shown)
        assertEquals(listOf("c", "d"), change.removed.map { it.mark })
        assertNull(change.images)
        assertEquals(listOf("c", "d"), picture.redo()!!.added.map { it.mark })
        assertEquals("abcd", shown)
    }

    @Test
    fun undoAndRedoGoThroughMarksAndImagesInOrder() {
        draw("a")
        setImages("사진", "그림")
        draw("b")
        setImages("그림")
        setImages("그림", "사진")

        assertEquals(listOf("그림"), picture.undo()!!.images)
        assertEquals(listOf("사진", "그림"), picture.undo()!!.images)
        assertEquals("ab", shown)
        picture.undo()
        assertEquals("a", shown)
        assertEquals(listOf("사진", "그림"), picture.images)
        picture.undo()
        assertEquals(emptyList<String>(), picture.images)
        picture.undo()
        assertEquals("", shown)
        assertFalse(picture.canUndo)
        assertNull(picture.undo())

        repeat(5) { picture.redo() }
        assertEquals("ab", shown)
        assertEquals(listOf("그림", "사진"), picture.images)
        assertFalse(picture.canRedo)
        assertNull(picture.redo())
    }

    @Test
    fun wholeDragIsOneStep() {
        setImages("0")
        picture.showImages(listOf("1"))
        picture.showImages(listOf("2"))
        assertTrue(setImages("3"))
        assertEquals(listOf("0"), picture.undo()!!.images)
        assertEquals(listOf("3"), picture.redo()!!.images)
    }

    @Test
    fun undoWhileDraggingGoesBackToWhereTheDragStarted() {
        setImages("0")
        picture.showImages(listOf("1"))
        assertEquals(listOf("0"), picture.undo()!!.images)
        assertEquals(listOf("0"), picture.images)
        assertEquals(listOf("1"), picture.redo()!!.images)
    }

    @Test
    fun newEditForgetsWhatWasUndone() {
        draw("a", "b")
        picture.undo()
        draw("c")
        assertFalse(picture.canRedo)
        assertEquals("ac", shown)
        picture.undo()
        setImages("사진")
        assertFalse(picture.canRedo)
    }

    @Test
    fun changingNothingIsNotAStep() {
        draw("a")
        picture.undo()
        gesture()
        assertFalse(setImages())
        assertTrue(picture.canRedo)
        assertFalse(picture.canUndo)
    }

    @Test
    fun loadedPictureHasNothingToUndo() {
        val loaded = Picture(listOf(Drawn(1, "a")), listOf("사진"))
        assertFalse(loaded.canUndo)
        assertNull(loaded.undo())
    }
}
