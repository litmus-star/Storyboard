package com.litmus.storyboard

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.litmus.storyboard.data.BoardContent
import com.litmus.storyboard.data.BoardFile
import com.litmus.storyboard.data.BoardFileException
import com.litmus.storyboard.data.BoardStore
import com.litmus.storyboard.data.ImageFiles
import com.litmus.storyboard.data.StoryboardDatabase
import com.litmus.storyboard.data.fileNameFor
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class BoardFileTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "board-file-test")
    private val files = ImageFiles(File(folder, "images"), context.contentResolver)

    @Before
    @After
    fun clear() {
        folder.deleteRecursively()
        folder.mkdirs()
    }

    private fun saved(content: BoardContent, name: String = "a.storyboard") = File(folder, name).also { file ->
        file.outputStream().use { assertEquals(0, BoardFile.write(content, files, it)) }
    }

    private fun assertSame(expected: BoardContent, actual: BoardContent) {
        assertEquals(expected.board.title, actual.board.title)
        assertEquals(expected.board.team, actual.board.team)
        // 겹침 순서는 컷 안에서만 뜻이 있다.
        val expectedImages = expected.images.sortedBy { image -> expected.cuts.indexOfFirst { it.id == image.cutId } }
        val actualImages = actual.images.sortedBy { image -> actual.cuts.indexOfFirst { it.id == image.cutId } }
        fun BoardContent.cutIndex(id: Long) = cuts.indexOfFirst { it.id == id }
        assertEquals(expected.cuts.map { it.copy(id = 0, boardId = 0) }, actual.cuts.map { it.copy(id = 0, boardId = 0) })
        // 이미지는 새 이름을 얻으므로 내용으로 비교한다.
        assertEquals(
            expectedImages.map { it.copy(id = 0, cutId = 0, file = "") to expected.cutIndex(it.cutId) },
            actualImages.map { it.copy(id = 0, cutId = 0, file = "") to actual.cutIndex(it.cutId) },
        )
        expectedImages.zip(actualImages) { a, b ->
            assertArrayEquals(files.file(a.file).readBytes(), files.file(b.file).readBytes())
        }
        assertEquals(expected.strokes.size, actual.strokes.size)
        expected.strokes.zip(actual.strokes) { a, b ->
            assertEquals(expected.cutIndex(a.cutId), actual.cutIndex(b.cutId))
            assertEquals(listOf(a.color, a.size, a.eraser), listOf(b.color, b.size, b.eraser))
            assertArrayEquals(a.inputs, b.inputs)
        }
    }

    @Test
    fun openingASavedFileGivesTheSameBoard() {
        val content = sampleBoard(files)
        val opened = BoardFile.read(saved(content), files)
        assertSame(content, opened)
        assertNotEquals(content.board.id, opened.board.id)
        assertTrue(opened.images.none { image -> content.images.any { it.file == image.file } })
    }

    @Test
    fun timeKeepsWhateverWasTyped() {
        val times = listOf("", "5", "3.5", "90", "00:05", "3초", "1:20~1:25", "첫 줄\n둘째 줄\n", " 앞뒤 빈칸 ")
        val sample = sampleBoard(files, times.size)
        val cuts = sample.cuts.zip(times) { cut, time -> cut.copy(time = time) }
        val content = BoardContent(sample.board, cuts, sample.strokes, sample.images)
        assertEquals(times, BoardFile.read(saved(content), files).cuts.map { it.time })
    }

    @Test
    fun emptyBoardSurvives() {
        val content = sampleBoard(files, cutCount = 0)
        assertSame(content, BoardFile.read(saved(content), files))
    }

    @Test
    fun openedFileIsAddedWithoutTouchingOtherBoards() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StoryboardDatabase::class.java).build()
        val store = BoardStore(db.boardDao(), files)
        val mine = store.load().board.id
        val content = sampleBoard(files)
        val first = store.add(BoardFile.read(saved(content), files))
        val before = store.content(first)
        val second = store.add(BoardFile.read(saved(content), files))

        assertEquals(setOf(mine, first, second), store.boards().map { it.id }.toSet())
        assertSame(before, store.content(first))
        assertSame(content, store.content(second))
        assertEquals(5, store.content(mine).cuts.size)

        store.deleteBoard(first)
        assertSame(content, store.content(second))
        // 다시 저장해도 같은 내용이다.
        assertSame(content, BoardFile.read(saved(store.content(second), "b.storyboard"), files))
        db.close()
    }

    @Test
    fun savingIsLinkedToOneBoardAtATime() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StoryboardDatabase::class.java).build()
        val store = BoardStore(db.boardDao(), files)
        val a = store.load().board.id
        val b = store.createBoard()
        store.linkFile(a, 0, "content://x/1", "하나")
        assertEquals(null, store.linkFile(b, 0, "content://x/1", "하나"))
        assertEquals(null, store.content(a).board.fileUri)
        store.write(b) { updateTitle(b, "고침") }
        store.content(b).board.let { assertEquals(it.savedEdits + 1, it.edits) }
        assertEquals("content://x/1", store.linkFile(b, 1, "content://x/2", "둘"))
        db.close()
    }

    /** [change]로 바꾼 파일은 이유를 알리며 거절하고, 복사하던 이미지도 남기지 않는다. */
    private fun assertRejected(message: String, change: (MutableMap<String, ByteArray>) -> Unit) {
        val entries = linkedMapOf<String, ByteArray>()
        ZipFile(saved(sampleBoard(files))).use { zip ->
            zip.entries().asSequence().forEach { entries[it.name] = zip.getInputStream(it).readBytes() }
        }
        change(entries)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        assertRejected(message, bytes.toByteArray())
    }

    private fun assertRejected(message: String, bytes: ByteArray) {
        val images = File(folder, "images").list().orEmpty().toSet()
        val file = File(folder, "bad.storyboard").apply { writeBytes(bytes) }
        val error = assertThrows(BoardFileException::class.java) { BoardFile.read(file, files) }
        assertTrue("${error.message}", error.message!!.contains(message))
        assertEquals(images, File(folder, "images").list().orEmpty().toSet())
    }

    private fun MutableMap<String, ByteArray>.editJson(edit: JSONObject.() -> Unit) {
        this["board.json"] = JSONObject(String(getValue("board.json"))).apply(edit).toString().toByteArray()
    }

    private fun JSONObject.cut(i: Int) = getJSONArray("cuts").getJSONObject(i)

    @Test
    fun otherKindsOfFilesAreRejected() {
        assertRejected("스토리보드 파일이 아닙니다", ByteArray(0))
        assertRejected("스토리보드 파일이 아닙니다", "그냥 글".toByteArray())
        assertRejected("스토리보드 파일이 아닙니다") { it.remove("board.json") }
        assertRejected("스토리보드 파일이 아닙니다") { it.editJson { put("format", "other") } }
    }

    @Test
    fun newerFormatAsksForAnUpdate() =
        assertRejected("업데이트") { it.editJson { put("formatVersion", 2) } }

    @Test
    fun damagedFilesAreRejected() {
        val whole = saved(sampleBoard(files)).readBytes()
        assertRejected("손상", whole.copyOf(whole.size / 2))
        assertRejected("손상") { it["board.json"] = "{".toByteArray() }
        assertRejected("손상") { it.remove("strokes.bin") }
        assertRejected("손상") { it["strokes.bin"] = it.getValue("strokes.bin").copyOf(100) }
        assertRejected("손상") { it["strokes.bin"] = ByteArray(it.getValue("strokes.bin").size) }
        assertRejected("손상") { it["strokes.bin"] = it.getValue("strokes.bin") + 1 }
        assertRejected("손상") { it.editJson { cut(0).getJSONArray("images").getJSONObject(0).put("width", -1) } }
        assertRejected("손상") { it.editJson { cut(0).getJSONArray("images").getJSONObject(0).put("x", "NaN") } }
        assertRejected("손상") { it.editJson { cut(0).getJSONArray("marks").getJSONObject(0).put("bytes", -5) } }
        assertRejected("손상") { it.editJson { cut(0).remove("context") } }
        assertRejected("손상") { all -> all.keys.first { it.startsWith("images/") }.let { all[it] = ByteArray(50) } }
    }

    @Test
    fun aChangedByteNeverChangesTheBoardSilently() {
        val content = sampleBoard(files)
        val whole = saved(content).readBytes()
        val bad = File(folder, "bad.storyboard")
        var rejected = 0
        // 날짜처럼 내용과 상관없는 자리면 열려도 되지만, 열렸다면 원래와 똑같아야 한다.
        for (i in 0 until 80) {
            val at = (whole.size - 1L) * i / 79
            bad.writeBytes(whole.copyOf().also { it[at.toInt()] = (it[at.toInt()] + 1).toByte() })
            val opened = try {
                BoardFile.read(bad, files)
            } catch (e: BoardFileException) {
                rejected++
                continue
            }
            assertSame(content, opened)
        }
        assertTrue("$rejected", rejected > 60)
    }

    @Test
    fun missingImageIsRejected() =
        assertRejected("이미지가 없습니다") { all -> all.remove(all.keys.last { it.startsWith("images/") }) }

    @Test
    fun entriesOutsideTheFileAreRejected() {
        assertRejected("손상") { it["../evil.txt"] = ByteArray(3) }
        assertRejected("손상") { it["/evil.txt"] = ByteArray(3) }
        assertRejected("손상") { it["images/..\\evil.png"] = ByteArray(3) }
    }

    @Test
    fun hugeEntryIsRejected() =
        assertRejected("너무 커서") { it["board.json"] = ByteArray(65 * 1024 * 1024) { ' '.code.toByte() } }

    @Test
    fun fileNamesAreSafe() {
        assertEquals("스토리보드.storyboard", fileNameFor("  ", "storyboard"))
        assertEquals("새벽 _ 지하철_ 1부.pdf", fileNameFor("새벽 / 지하철: 1부", "pdf"))
        assertEquals("a_b.pdf", fileNameFor("..a\nb.", "pdf"))
    }
}
