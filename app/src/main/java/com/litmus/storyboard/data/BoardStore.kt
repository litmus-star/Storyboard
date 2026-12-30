package com.litmus.storyboard.data

import android.net.Uri
import android.util.Log
import com.litmus.storyboard.ink.Drawn
import com.litmus.storyboard.ink.Mark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

class LoadedBoard(
    val board: BoardEntity,
    val cuts: List<CutEntity>,
    val marks: Map<Long, List<Drawn<Mark>>>,
    val images: List<ImageEntity>,
)

/**
 * 변경이 생길 때마다 바로 저장한다. 작업을 한 줄로 세워 호출한 순서대로 기록하고,
 * 화면이 닫혀도 남은 저장이 끝나도록 앱 전체 범위에서 실행한다.
 */
class BoardStore(private val dao: BoardDao, private val files: ImageFiles) {
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** 파일을 정리했는지. 앱을 새로 시작할 때 한 번만 한다. */
    private var cleaned = false

    /** 획의 id는 스토리보드가 달라도 겹치지 않아야 하므로 한 곳에서 나눠 준다. */
    private val lastStrokeId = AtomicLong()

    fun nextStrokeId(): Long = lastStrokeId.incrementAndGet()

    /** 스토리보드 [id]를 연다. null이거나 이미 없으면 마지막에 보던 것을 연다. */
    suspend fun load(id: Long? = null): LoadedBoard = withContext(dispatcher) {
        val board = id?.let(dao::board) ?: dao.lastOpenedBoard() ?: createBlank()
        dao.markOpened(board.id, System.currentTimeMillis())
        lastStrokeId.accumulateAndGet(dao.lastStrokeId(), ::maxOf)
        val marks = dao.strokes(board.id).mapNotNull { entity ->
            // 획 하나가 손상돼도 나머지 그림은 열려야 한다.
            runCatching { entity.cutId to Drawn(entity.id, entity.toMark()) }
                .onFailure { Log.e("BoardStore", "획 ${entity.id}을(를) 읽지 못했습니다", it) }
                .getOrNull()
        }
        // 실행 취소로 되살릴 수 있는 동안에는 지운 이미지의 파일도 남겨 둔다. 앱을 새로 시작하면
        // 그 기록이 없고 넣는 중인 이미지도 아직 없으므로, 쓰지 않는 파일을 지워도 안전하다.
        if (!cleaned) files.deleteUnused(dao.imageFiles())
        cleaned = true
        LoadedBoard(
            board,
            dao.cuts(board.id),
            marks.groupBy({ it.first }, { it.second }),
            dao.images(board.id),
        )
    }

    fun write(boardId: Long, block: BoardDao.() -> Unit) {
        scope.launch {
            dao.block()
            dao.markEdited(boardId, System.currentTimeMillis())
        }
    }

    suspend fun boards(): List<BoardSummary> = withContext(dispatcher) { dao.boards() }

    suspend fun createBoard(): Long = withContext(dispatcher) { createBlank().id }

    suspend fun deleteBoard(id: Long) = withContext(dispatcher) { dao.deleteBoard(id) }

    /** 앞서 맡긴 저장이 모두 끝난 상태의 내용 */
    suspend fun content(id: Long): BoardContent = withContext(dispatcher) {
        BoardContent(checkNotNull(dao.board(id)), dao.cuts(id), dao.strokes(id), dao.images(id))
    }

    /** 파일에서 읽은 내용을 새 스토리보드로 더한다. 원래 있던 것은 건드리지 않는다. */
    suspend fun add(content: BoardContent): Long = withContext(dispatcher) {
        val now = System.currentTimeMillis()
        val strokes = content.strokes.map {
            StrokeEntity(nextStrokeId(), it.cutId, it.color, it.size, it.inputs, it.eraser)
        }
        val board = content.board.copy(updatedAt = now)
        dao.addBoard(BoardContent(board, content.cuts, strokes, content.images))
        board.id
    }

    /**
     * [edits]번째 변경까지 [uri]에 저장했다고 기록한다. 두 스토리보드가 한 파일을 번갈아 덮어쓰지 않게
     * 다른 스토리보드와의 연결은 끊는다. 더는 아무도 쓰지 않게 된 문서를 돌려준다.
     */
    suspend fun linkFile(id: Long, edits: Long, uri: String?, name: String?): String? = withContext(dispatcher) {
        val old = dao.board(id)?.fileUri
        dao.linkFile(id, edits, uri, name)
        if (uri != null) dao.unlinkOthers(id, uri)
        old?.takeIf { dao.countLinked(it) == 0 }
    }

    /** 이미지를 앱 안에 복사한다. */
    suspend fun importImage(uri: Uri): ImportedImage? = withContext(dispatcher) { files.import(uri) }

    private fun createBlank(): BoardEntity {
        val board = BoardEntity(id = newId(), title = "", team = "", updatedAt = System.currentTimeMillis())
        dao.createBoard(
            board,
            List(CUTS_PER_PAGE) { CutEntity(id = newId(), boardId = board.id, position = it) },
        )
        return board
    }

    companion object {
        /** 양식 한 장에 들어가는 컷 수 */
        const val CUTS_PER_PAGE = 5

        /** 저장이 끝나기를 기다리지 않고 화면에 바로 쓰기 위해 앱에서 id를 만든다. */
        fun newId(): Long = Random.nextLong(1, Long.MAX_VALUE)
    }
}
