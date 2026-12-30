package com.litmus.storyboard

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.litmus.storyboard.data.BoardEntity
import com.litmus.storyboard.data.ImageEntity
import com.litmus.storyboard.data.StoryboardDatabase
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 이전 버전에서 만든 데이터가 새 버전에서 그대로 열리는지. 표의 모양은 Room이 열면서 확인한다. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    @After
    fun deleteDatabase() {
        context.deleteDatabase(NAME)
    }

    private fun createOld(version: Int, extra: SQLiteDatabase.() -> Unit = {}) {
        val db = context.openOrCreateDatabase(NAME, 0, null)
        VERSION_1.forEach(db::execSQL)
        db.execSQL("INSERT INTO boards VALUES (1, '제목', '팀')")
        db.execSQL("INSERT INTO cuts VALUES (10, 1, 0, '메모', '소리', '2.5')")
        db.execSQL("INSERT INTO strokes VALUES (7, 10, -16777216, 8.0, x'0102')")
        db.extra()
        db.version = version
        db.close()
    }

    private fun openNew() = Room.databaseBuilder(context, StoryboardDatabase::class.java, NAME)
        .addMigrations(*StoryboardDatabase.Migrations)
        .build()

    @Test
    fun version1KeepsItsData() {
        createOld(version = 1)
        val db = openNew()
        val dao = db.boardDao()
        assertEquals("제목", dao.lastOpenedBoard()?.title)
        assertEquals("메모", dao.cuts(1).single().context)
        dao.strokes(1).single().let {
            assertEquals(7L, it.id)
            assertFalse(it.eraser)
        }
        assertEquals(emptyList<ImageEntity>(), dao.images(1))
        db.close()
    }

    @Test
    fun version2KeepsItsImagesUncropped() {
        createOld(version = 2) {
            VERSION_2_IMAGES.forEach(::execSQL)
            execSQL("INSERT INTO images VALUES (20, 10, 'a.png', 1.5, 2.5, 300.0, 200.0, 0)")
        }
        val db = openNew()
        val dao = db.boardDao()
        assertEquals(7L, dao.strokes(1).single().id)
        assertEquals(
            ImageEntity(20, 10, "a.png", 1.5f, 2.5f, 300f, 200f, 0, 0f, 0f, 1f, 1f),
            dao.images(1).single(),
        )
        db.close()
    }

    @Test
    fun version3KeepsItsStrokesAndCrops() {
        createOld(version = 3) {
            VERSION_2_IMAGES.forEach(::execSQL)
            listOf("Left" to 0, "Top" to 0, "Right" to 1, "Bottom" to 1).forEach { (side, value) ->
                execSQL("ALTER TABLE `images` ADD COLUMN `crop$side` REAL NOT NULL DEFAULT $value")
            }
            execSQL("INSERT INTO images VALUES (20, 10, 'a.png', 1.5, 2.5, 300.0, 200.0, 0, 0.25, 0.5, 0.75, 1.0)")
        }
        val db = openNew()
        val dao = db.boardDao()
        val stroke = dao.strokes(1).single()
        assertEquals(7L, stroke.id)
        assertEquals(8f, stroke.size, 0f)
        assertArrayEquals(byteArrayOf(1, 2), stroke.inputs)
        assertFalse(stroke.eraser)
        assertEquals(
            ImageEntity(20, 10, "a.png", 1.5f, 2.5f, 300f, 200f, 0, 0.25f, 0.5f, 0.75f, 1f),
            dao.images(1).single(),
        )
        db.close()
    }

    @Test
    fun version4KeepsItsErasersAndIsNotLinkedToAFile() {
        createOld(version = 4) {
            VERSION_2_IMAGES.forEach(::execSQL)
            listOf("Left" to 0, "Top" to 0, "Right" to 1, "Bottom" to 1).forEach { (side, value) ->
                execSQL("ALTER TABLE `images` ADD COLUMN `crop$side` REAL NOT NULL DEFAULT $value")
            }
            execSQL("ALTER TABLE `strokes` ADD COLUMN `eraser` INTEGER NOT NULL DEFAULT 0")
            execSQL("INSERT INTO strokes VALUES (8, 10, 0, 40.0, x'0000000000000000', 1)")
        }
        val db = openNew()
        val dao = db.boardDao()
        assertEquals(BoardEntity(1, "제목", "팀"), dao.lastOpenedBoard())
        assertEquals("메모", dao.cuts(1).single().context)
        assertEquals(listOf(7L to false, 8L to true), dao.strokes(1).map { it.id to it.eraser })
        db.close()
    }

    private companion object {
        const val NAME = "migration-test.db"

        /** app/schemas에 남긴 각 버전의 표 */
        val VERSION_1 = listOf(
            "CREATE TABLE `boards` (`id` INTEGER NOT NULL, `title` TEXT NOT NULL, `team` TEXT NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE `cuts` (`id` INTEGER NOT NULL, `boardId` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
                "`context` TEXT NOT NULL, `audio` TEXT NOT NULL, `time` TEXT NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`boardId`) REFERENCES `boards`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX `index_cuts_boardId` ON `cuts` (`boardId`)",
            "CREATE TABLE `strokes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `cutId` INTEGER NOT NULL, " +
                "`color` INTEGER NOT NULL, `size` REAL NOT NULL, `inputs` BLOB NOT NULL, " +
                "FOREIGN KEY(`cutId`) REFERENCES `cuts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX `index_strokes_cutId` ON `strokes` (`cutId`)",
        )
        val VERSION_2_IMAGES = listOf(
            "CREATE TABLE `images` (`id` INTEGER NOT NULL, `cutId` INTEGER NOT NULL, `file` TEXT NOT NULL, " +
                "`x` REAL NOT NULL, `y` REAL NOT NULL, `width` REAL NOT NULL, `height` REAL NOT NULL, " +
                "`position` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`cutId`) REFERENCES `cuts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX `index_images_cutId` ON `images` (`cutId`)",
        )
    }
}
