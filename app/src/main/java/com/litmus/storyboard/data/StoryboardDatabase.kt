package com.litmus.storyboard.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "boards")
data class BoardEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val team: String,
    /** 마지막으로 고친 시각. 이 값을 기록하기 전 버전에서 만들고 아직 고치지 않았으면 0이다. */
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val openedAt: Long = 0,
    /** 고칠 때마다 1씩 커진다. [savedEdits]와 다르면 파일로 저장하지 않은 변경이 있다. */
    @ColumnInfo(defaultValue = "0") val edits: Long = 0,
    @ColumnInfo(defaultValue = "0") val savedEdits: Long = 0,
    /** "저장"이 덮어쓸 문서 */
    val fileUri: String? = null,
    val fileName: String? = null,
)

/** 스토리보드 목록의 한 줄 */
class BoardSummary(val id: Long, val title: String, val updatedAt: Long, val cutCount: Int)

@Entity(
    tableName = "cuts",
    foreignKeys = [
        ForeignKey(
            entity = BoardEntity::class,
            parentColumns = ["id"],
            childColumns = ["boardId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("boardId")],
)
data class CutEntity(
    @PrimaryKey val id: Long,
    val boardId: Long,
    val position: Int,
    val context: String = "",
    val audio: String = "",
    val time: String = "",
)

/**
 * 획이나 지우개 자국 하나. 좌표는 그림칸 기준(폭 1600)이다. [inputs]는 획이면 Ink의
 * StrokeInputBatch를 직렬화한 값, 지우개 자국이면 지나간 점들의 x와 y다.
 */
@Entity(
    tableName = "strokes",
    foreignKeys = [
        ForeignKey(
            entity = CutEntity::class,
            parentColumns = ["id"],
            childColumns = ["cutId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("cutId")],
)
class StrokeEntity(
    /** 클수록 나중에 그린 것이다. 지우개는 자기보다 먼저 그린 획만 지운다. 되살릴 때도 같은 값을 쓴다. */
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cutId: Long,
    val color: Int,
    val size: Float,
    val inputs: ByteArray,
    @ColumnInfo(defaultValue = "0") val eraser: Boolean = false,
)

/**
 * 컷에 넣은 이미지 한 장. 좌표는 그림칸 기준(1600×1000)이고 [position]이 클수록 위에 놓인다.
 * crop 값은 원본에서 보여 줄 영역을 0~1 비율로 나타내며, 위치와 크기는 그 영역의 것이다.
 */
@Entity(
    tableName = "images",
    foreignKeys = [
        ForeignKey(
            entity = CutEntity::class,
            parentColumns = ["id"],
            childColumns = ["cutId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("cutId")],
)
data class ImageEntity(
    @PrimaryKey val id: Long,
    val cutId: Long,
    /** 앱 내부 images 폴더의 파일 이름. 복제한 컷끼리는 같은 파일을 함께 쓴다. */
    val file: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val position: Int,
    @ColumnInfo(defaultValue = "0") val cropLeft: Float = 0f,
    @ColumnInfo(defaultValue = "0") val cropTop: Float = 0f,
    @ColumnInfo(defaultValue = "1") val cropRight: Float = 1f,
    @ColumnInfo(defaultValue = "1") val cropBottom: Float = 1f,
)

@Dao
abstract class BoardDao {
    @Query("SELECT * FROM boards ORDER BY openedAt DESC, id LIMIT 1")
    abstract fun lastOpenedBoard(): BoardEntity?

    @Query("SELECT * FROM boards WHERE id = :id")
    abstract fun board(id: Long): BoardEntity?

    @Query(
        "SELECT id, title, updatedAt, (SELECT COUNT(*) FROM cuts WHERE cuts.boardId = boards.id) AS cutCount " +
            "FROM boards ORDER BY updatedAt DESC, openedAt DESC",
    )
    abstract fun boards(): List<BoardSummary>

    @Query("UPDATE boards SET openedAt = :now WHERE id = :id")
    abstract fun markOpened(id: Long, now: Long)

    @Query("UPDATE boards SET edits = edits + 1, updatedAt = :now WHERE id = :id")
    abstract fun markEdited(id: Long, now: Long)

    @Query("UPDATE boards SET savedEdits = :edits, fileUri = :uri, fileName = :name WHERE id = :id")
    abstract fun linkFile(id: Long, edits: Long, uri: String?, name: String?)

    @Query("UPDATE boards SET fileUri = NULL, fileName = NULL WHERE fileUri = :uri AND id <> :id")
    abstract fun unlinkOthers(id: Long, uri: String)

    @Query("SELECT COUNT(*) FROM boards WHERE fileUri = :uri")
    abstract fun countLinked(uri: String): Int

    @Query("DELETE FROM boards WHERE id = :id")
    abstract fun deleteBoard(id: Long)

    @Query("SELECT * FROM cuts WHERE boardId = :boardId ORDER BY position")
    abstract fun cuts(boardId: Long): List<CutEntity>

    @Query(
        "SELECT strokes.* FROM strokes JOIN cuts ON cuts.id = strokes.cutId " +
            "WHERE cuts.boardId = :boardId ORDER BY strokes.id",
    )
    abstract fun strokes(boardId: Long): List<StrokeEntity>

    @Query(
        "SELECT images.* FROM images JOIN cuts ON cuts.id = images.cutId " +
            "WHERE cuts.boardId = :boardId ORDER BY images.position, images.id",
    )
    abstract fun images(boardId: Long): List<ImageEntity>

    @Query("SELECT COALESCE(MAX(id), 0) FROM strokes")
    abstract fun lastStrokeId(): Long

    @Query("SELECT DISTINCT file FROM images")
    abstract fun imageFiles(): List<String>

    @Insert
    abstract fun insertBoard(board: BoardEntity)

    @Insert
    abstract fun insertCuts(cuts: List<CutEntity>)

    @Insert
    abstract fun insertStrokes(strokes: List<StrokeEntity>)

    @Insert
    abstract fun insertImages(images: List<ImageEntity>)

    @Query("UPDATE boards SET title = :title WHERE id = :id")
    abstract fun updateTitle(id: Long, title: String)

    @Query("UPDATE cuts SET context = :context, audio = :audio, time = :time WHERE id = :id")
    abstract fun updateCut(id: Long, context: String, audio: String, time: String)

    @Query("UPDATE cuts SET position = :position WHERE id = :id")
    abstract fun updatePosition(id: Long, position: Int)

    @Query("DELETE FROM cuts WHERE id IN (:ids)")
    abstract fun deleteCuts(ids: List<Long>)

    @Query("DELETE FROM images WHERE cutId = :cutId")
    abstract fun deleteImagesOf(cutId: Long)

    @Query("DELETE FROM strokes WHERE id IN (:ids)")
    abstract fun deleteStrokes(ids: List<Long>)

    @Transaction
    open fun changeStrokes(deleted: List<Long>, inserted: List<StrokeEntity>) {
        // SQLite가 한 번에 받는 값의 수에 한계가 있다.
        deleted.chunked(500).forEach { deleteStrokes(it) }
        insertStrokes(inserted)
    }

    @Transaction
    open fun createBoard(board: BoardEntity, cuts: List<CutEntity>) {
        insertBoard(board)
        insertCuts(cuts)
    }

    @Transaction
    open fun addBoard(content: BoardContent) {
        createBoard(content.board, content.cuts)
        insertStrokes(content.strokes)
        insertImages(content.images)
    }

    @Transaction
    open fun reorder(orderedIds: List<Long>) {
        orderedIds.forEachIndexed { index, id -> updatePosition(id, index) }
    }

    /** 컷을 지우고, 그림과 이미지까지 넣고, 순서를 맞춘다. */
    @Transaction
    open fun arrangeCuts(
        deleted: List<Long>,
        cuts: List<CutEntity>,
        strokes: List<StrokeEntity>,
        images: List<ImageEntity>,
        orderedIds: List<Long>,
    ) {
        if (deleted.isNotEmpty()) deleteCuts(deleted)
        insertCuts(cuts)
        insertStrokes(strokes)
        insertImages(images)
        reorder(orderedIds)
    }

    @Transaction
    open fun updateCuts(cuts: List<CutEntity>) {
        cuts.forEach { updateCut(it.id, it.context, it.audio, it.time) }
    }

    /** 컷의 이미지를 [images]와 똑같이 맞춘다. */
    @Transaction
    open fun replaceImages(cutId: Long, images: List<ImageEntity>) {
        deleteImagesOf(cutId)
        insertImages(images)
    }
}

@Database(
    entities = [BoardEntity::class, CutEntity::class, StrokeEntity::class, ImageEntity::class],
    version = 5,
)
abstract class StoryboardDatabase : RoomDatabase() {
    abstract fun boardDao(): BoardDao

    companion object {
        fun open(context: Context): StoryboardDatabase =
            Room.databaseBuilder(context, StoryboardDatabase::class.java, "storyboard.db")
                .addMigrations(*Migrations)
                .build()

        /** 0.1.0에서 만든 그림과 메모를 그대로 두고 이미지 표만 더한다. */
        val AddImages = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `images` (`id` INTEGER NOT NULL, `cutId` INTEGER NOT NULL, " +
                        "`file` TEXT NOT NULL, `x` REAL NOT NULL, `y` REAL NOT NULL, `width` REAL NOT NULL, " +
                        "`height` REAL NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`cutId`) REFERENCES `cuts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_images_cutId` ON `images` (`cutId`)")
            }
        }

        /** 이미 넣은 이미지는 자르지 않은 상태로 둔다. */
        val AddCrop = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `images` ADD COLUMN `cropLeft` REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `images` ADD COLUMN `cropTop` REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `images` ADD COLUMN `cropRight` REAL NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `images` ADD COLUMN `cropBottom` REAL NOT NULL DEFAULT 1")
            }
        }

        /** 이미 그린 것은 모두 펜 획이다. */
        val AddEraser = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `strokes` ADD COLUMN `eraser` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 원래 있던 스토리보드는 하나뿐이므로 업데이트한 다음에도 그대로 열린다. */
        val AddBoardFiles = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("updatedAt", "openedAt", "edits", "savedEdits").forEach {
                    db.execSQL("ALTER TABLE `boards` ADD COLUMN `$it` INTEGER NOT NULL DEFAULT 0")
                }
                db.execSQL("ALTER TABLE `boards` ADD COLUMN `fileUri` TEXT")
                db.execSQL("ALTER TABLE `boards` ADD COLUMN `fileName` TEXT")
            }
        }

        val Migrations = arrayOf(AddImages, AddCrop, AddEraser, AddBoardFiles)
    }
}
