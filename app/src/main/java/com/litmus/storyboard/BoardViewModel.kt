package com.litmus.storyboard

import android.app.Application
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.ink.strokes.Stroke
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.litmus.storyboard.data.BoardDao
import com.litmus.storyboard.data.BoardFile
import com.litmus.storyboard.data.BoardFileException
import com.litmus.storyboard.data.BoardStore
import com.litmus.storyboard.data.BoardSummary
import com.litmus.storyboard.data.CutEntity
import com.litmus.storyboard.data.ImageEntity
import com.litmus.storyboard.data.fileNameFor
import com.litmus.storyboard.data.toEntity
import com.litmus.storyboard.ink.CutPicture
import com.litmus.storyboard.ink.Drawn
import com.litmus.storyboard.ink.EraserMark
import com.litmus.storyboard.ink.Mark
import com.litmus.storyboard.ink.PenMark
import com.litmus.storyboard.pdf.BoardPdf
import com.litmus.storyboard.ui.Crop
import com.litmus.storyboard.ui.CutImage
import com.litmus.storyboard.ui.CutState
import com.litmus.storyboard.ui.EraserSize
import com.litmus.storyboard.ui.PenSize
import com.litmus.storyboard.ui.moved
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** 파일을 다루는 동안 보여 줄 내용 */
data class FileTask(val name: String, val progress: String? = null, val cancellable: Boolean = false)

class BoardViewModel(application: Application) : AndroidViewModel(application) {
    private val store = (application as StoryboardApp).store
    private val documents = (application as StoryboardApp).documents
    private val files = (application as StoryboardApp).images

    var boardId by mutableLongStateOf(0L)
        private set
    private val document = BoardDocument<Mark, CutImage>()

    var loaded by mutableStateOf(false)
        private set
    val title get() = document.title
    val cuts: List<CutState> get() = document.cuts

    /** 크게 펼쳐 그리는 중인 컷. null이면 목록 화면이다. */
    var openCutId by mutableStateOf<Long?>(null)
        private set
    var penSize by mutableFloatStateOf(PenSize.Medium.value)

    /** 지우개 도구와 펜 버튼이 함께 쓰는 지우개 크기 */
    var eraserSize by mutableFloatStateOf(EraserSize.Medium.value)

    /** 지우개 도구를 골랐는지. 펜 버튼으로 지우는 것과는 별개다. */
    var erasing by mutableStateOf(false)

    /** 긋는 중이라 아직 기록하지 않은 지우개 자국 */
    private var trail by mutableStateOf<EraserTrail?>(null)

    var selectedImageId by mutableStateOf<Long?>(null)

    /** 고른 이미지를 자르는 중이면 지금 틀의 영역 */
    var cropDraft by mutableStateOf<Crop?>(null)

    /** 스토리보드 목록을 보는 중이면 그 내용 */
    var boards by mutableStateOf<List<BoardSummary>?>(null)
        private set

    /** "저장"이 덮어쓸 문서의 이름. 아직 파일로 저장하지 않았으면 null. */
    var fileName by mutableStateOf<String?>(null)
        private set
    private var fileUri: String? = null
    private var edits by mutableLongStateOf(0L)
    private var savedEdits by mutableLongStateOf(0L)
    val changedSinceSave get() = edits != savedEdits

    /** 파일을 다루는 동안 화면을 막고 보여 줄 말 */
    var task by mutableStateOf<FileTask?>(null)
        private set
    private var job: Job? = null

    /** 사용자가 알아야 할 실패 */
    var problem by mutableStateOf<String?>(null)

    /** 연결된 파일에 쓸 수 없게 되어 저장할 곳을 다시 골라야 한다. */
    var needsPlace by mutableStateOf(false)

    /** 다른 앱에 보낼 PDF */
    var pdfToShare by mutableStateOf<File?>(null)

    private var imports by mutableIntStateOf(0)
    val importing get() = imports > 0

    init {
        viewModelScope.launch { show(null) }
    }

    /** 보던 스토리보드의 화면 상태를 모두 버리고 [id]를 연다. */
    private suspend fun show(id: Long?) {
        val data = store.load(id)
        openCut(null)
        trail = null
        boardId = data.board.id
        edits = data.board.edits
        savedEdits = data.board.savedEdits
        fileUri = data.board.fileUri
        fileName = data.board.fileName
        val images = data.images.groupBy({ it.cutId }, { it.toImage() })
        document.load(
            data.board.title,
            data.cuts.map { CutState(it.id, it.context, it.audio, it.time) },
            data.cuts.associate { it.id to CutPicture(data.marks[it.id].orEmpty(), images[it.id].orEmpty()) },
        )
        loaded = true
    }

    private fun write(block: BoardDao.() -> Unit) {
        edits++
        store.write(boardId, block)
    }

    /** 화면에 이미 반영한 변화를 데이터베이스에도 기록한다. */
    private fun save(change: Change<Mark, CutImage>?) {
        val board = boardId
        when (change) {
            null -> return
            is Change.Title -> write { updateTitle(board, change.title) }
            is Change.Texts -> write { updateCuts(change.cuts.map { it.toEntity(board) }) }
            is Change.Picture -> write {
                val cutId = change.cutId
                changeStrokes(change.removed.map { it.id }, change.added.map { it.mark.toEntity(it.id, cutId) })
                change.images?.let { replaceImages(cutId, it.toEntities(cutId)) }
            }
            is Change.Cuts -> write {
                arrangeCuts(
                    change.removed,
                    change.added.map { it.text.toEntity(board) },
                    change.added.flatMap { cut -> cut.marks.map { it.mark.toEntity(it.id, cut.text.id) } },
                    change.added.flatMap { it.images.toEntities(it.text.id) },
                    change.order,
                )
            }
        }
    }

    fun showBoards() = launchQuietly { boards = store.boards() }

    fun closeBoards() {
        boards = null
    }

    fun openBoard(id: Long) = launchQuietly {
        if (id != boardId) show(id)
        boards = null
    }

    fun createBoard() = launchQuietly {
        show(store.createBoard())
        boards = null
    }

    fun deleteBoard(id: Long) = launchQuietly {
        store.linkFile(id, 0, null, null)?.let { documents.dropAccess(Uri.parse(it)) }
        store.deleteBoard(id)
        // 보던 것을 지웠으면 그다음에 최근에 본 것을, 하나도 없으면 빈 것을 연다.
        if (id == boardId) show(null)
        boards = store.boards()
    }

    /** 연결된 문서에 저장한다. 연결이 없거나 끊겼으면 저장할 곳을 고르게 한다. */
    fun save() {
        val uri = fileUri?.let(Uri::parse)
        when {
            uri == null -> needsPlace = true
            !documents.canWrite(uri) -> {
                toast("전에 저장한 파일을 찾을 수 없어 저장할 곳을 다시 고릅니다.")
                needsPlace = true
            }
            else -> saveTo(uri)
        }
    }

    fun saveTo(uri: Uri) = runTask(FileTask("저장하는 중"), "파일로 저장하지 못했습니다. 앱 안의 스토리보드는 그대로 있습니다.") {
        val id = boardId
        val content = store.content(id)
        val missing = documents.write(uri) { BoardFile.write(content, files, it) }
        link(id, content.board.edits, uri)
        toast(
            if (missing == 0) {
                "저장했습니다."
            } else {
                "저장했습니다. 앱에서 읽을 수 없는 이미지 ${missing}장은 빠졌습니다."
            },
        )
    }

    private suspend fun link(id: Long, saved: Long, uri: Uri) {
        // 계속 쓸 수 있게 허용하지 않는 저장소에는 다음에 다시 골라 저장한다.
        val kept = documents.keepAccess(uri)
        val name = if (kept) documents.name(uri) ?: "파일" else null
        val address = if (kept) uri.toString() else null
        val unused = store.linkFile(id, saved, address, name)
        if (unused != null && unused != address) documents.dropAccess(Uri.parse(unused))
        if (id != boardId) return
        savedEdits = saved
        fileUri = address
        fileName = name
    }

    /** 파일을 새 스토리보드로 연다. [keepLink]이면 다음 "저장"이 그 파일을 덮어쓴다. */
    fun openFile(uri: Uri, keepLink: Boolean) = runTask(FileTask("파일을 여는 중"), "파일을 읽지 못했습니다.") {
        val id = documents.read(uri) { source ->
            val content = BoardFile.read(source, files)
            try {
                store.add(content)
            } catch (e: Throwable) {
                content.images.forEach { files.file(it.file).delete() }
                throw e
            }
        }
        if (keepLink) link(id, 0, uri)
        show(id)
        boards = null
    }

    fun exportPdf(uri: Uri) = runTask(FileTask("PDF 만드는 중", cancellable = true), PDF_FAILED) {
        documents.write(uri) { writePdf(it) }
        toast("PDF로 저장했습니다.")
    }

    fun sharePdf() = runTask(FileTask("PDF 만드는 중", cancellable = true), PDF_FAILED) {
        pdfToShare = withContext(Dispatchers.IO) {
            val folder = File(getApplication<Application>().cacheDir, "shared")
            folder.deleteRecursively()
            folder.mkdirs()
            val file = File(folder, fileNameFor(title, "pdf"))
            try {
                file.outputStream().buffered().use { writePdf(it) }
            } catch (e: Throwable) {
                file.delete()
                throw e
            }
            file
        }
    }

    private suspend fun writePdf(out: OutputStream) {
        val content = store.content(boardId)
        val total = content.cuts.size
        BoardPdf(files).write(content, out) { done ->
            viewModelScope.launch {
                // 취소를 누른 뒤에는 그 안내를 덮어쓰지 않는다.
                if (task?.cancellable == true) {
                    task = task?.copy(progress = if (done < total) "컷 $done / $total" else "파일로 쓰는 중입니다.")
                }
            }
        }
    }

    fun cancelTask() {
        // 파일로 쓰는 중이었다면 멈추기까지 몇 초 걸린다.
        task = task?.copy(progress = "취소하는 중입니다.", cancellable = false)
        job?.cancel()
    }

    private fun runTask(first: FileTask, failure: String, block: suspend () -> Unit) {
        if (task != null) return
        task = first
        job = viewModelScope.launch {
            try {
                snapshotFlow { loaded }.first { it }
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: BoardFileException) {
                Log.w("BoardViewModel", "열 수 없는 파일", e)
                problem = e.message
            } catch (e: Exception) {
                Log.e("BoardViewModel", failure, e)
                problem = failure
            } catch (e: OutOfMemoryError) {
                Log.e("BoardViewModel", failure, e)
                problem = "$failure 메모리가 부족합니다."
            } finally {
                task = null
            }
        }
    }

    /** 잠깐이면 끝나서 화면에 진행을 알리지 않는 작업 */
    private fun launchQuietly(block: suspend () -> Unit) {
        if (task != null || job?.isActive == true) return
        job = viewModelScope.launch { block() }
    }

    private fun toast(text: String) = Toast.makeText(getApplication(), text, Toast.LENGTH_LONG).show()

    /** null이면 목록으로 돌아간다. */
    fun openCut(cutId: Long?) {
        openCutId = cutId
        selectedImageId = null
        cropDraft = null
        // 목록에는 도구가 보이지 않으므로 지우개를 고른 채로 두지 않는다.
        if (cutId == null) erasing = false
    }

    fun marksOf(cutId: Long): List<Drawn<Mark>> = document.picture(cutId)?.marks.orEmpty()

    fun erasingOf(cutId: Long): List<EraserMark> = trail?.takeIf { it.cutId == cutId }?.marks.orEmpty()

    fun imagesOf(cutId: Long): List<CutImage> = document.picture(cutId)?.images.orEmpty()

    fun hasPicture(cutId: Long) = marksOf(cutId).isNotEmpty() || imagesOf(cutId).isNotEmpty()

    /** [joined]이면 앞에 친 글자와 한 단계로 묶는다. */
    fun updateTitle(value: String, joined: Boolean) = save(document.typeTitle(value, joined))

    fun updateText(cutId: Long, field: CutField, value: String, joined: Boolean) =
        save(document.type(cutId, field, value, joined))

    fun addCut(index: Int = cuts.size) =
        save(document.insert(index, listOf(CutState(BoardStore.newId()) to CutPicture())))

    fun reorderCuts(order: List<Long>) = save(document.reorder(order))

    fun setTimes(ids: Set<Long>, time: String) = save(document.setTimes(ids, time))

    /** 고른 컷들을 마지막 컷 바로 아래에 묶어서 복사하고 첫 복사본의 위치를 돌려준다. */
    fun duplicateCuts(ids: Set<Long>): Int {
        val sources = cuts.filter { it.id in ids }
        if (sources.isEmpty()) return 0
        val index = cuts.indexOf(sources.last()) + 1
        val copies = sources.map { from ->
            CutState(BoardStore.newId(), from.context, from.audio, from.time) to CutPicture(
                marksOf(from.id).map { Drawn(store.nextStrokeId(), it.mark) },
                imagesOf(from.id).map { it.copy(id = BoardStore.newId()) },
            )
        }
        save(document.insert(index, copies))
        return index
    }

    fun deleteCuts(ids: Set<Long>) = save(document.delete(ids))

    val canUndo get() = document.canUndo
    val canRedo get() = document.canRedo

    /** 목록 화면에서 시간순으로 되돌린다. 달라진 컷을 돌려준다. */
    fun undo(): Long? = saveReverted(document.undo())

    fun redo(): Long? = saveReverted(document.redo())

    fun addStroke(cutId: Long, stroke: Stroke) = addMarks(cutId, listOf(PenMark(stroke)))

    /** 긋는 중인 지우개 자국을 보여 준다. [endErase]를 부르면 기록한다. */
    fun erase(cutId: Long, marks: List<EraserMark>) {
        trail = EraserTrail(cutId, marks)
    }

    fun endErase() {
        val (cutId, marks) = trail ?: return
        trail = null
        // 획이 없는 곳만 지났다면 달라진 것이 없으므로 남기지 않는다.
        val pens = marksOf(cutId).mapNotNull { it.mark as? PenMark }
        addMarks(cutId, marks.filter { mark -> pens.any { mark.touches(it.points, it.stroke.brush.size) } })
    }

    private fun addMarks(cutId: Long, marks: List<Mark>) {
        save(document.addMarks(cutId, marks.map { Drawn(store.nextStrokeId(), it) }))
    }

    fun canUndo(cutId: Long) = document.canUndo(cutId)

    fun canRedo(cutId: Long) = document.canRedo(cutId)

    /** 그리기 화면에서 그 컷의 그림만 되돌린다. */
    fun undo(cutId: Long) {
        saveReverted(document.undo(cutId))
    }

    fun redo(cutId: Long) {
        saveReverted(document.redo(cutId))
    }

    private fun saveReverted(reverted: Reverted<Mark, CutImage>?): Long? {
        if (reverted == null) return null
        save(reverted.change)
        if (openCutId?.let(::imagesOf).orEmpty().none { it.id == selectedImageId }) selectedImageId = null
        return reverted.cutId
    }

    fun startCropping() {
        val image = selectedImage() ?: return
        cropDraft = image.crop
    }

    fun finishCropping() {
        val image = selectedImage()
        val crop = cropDraft
        cropDraft = null
        if (image == null || crop == null || crop == image.crop) return
        val cutId = openCutId ?: return
        showImage(cutId, image.croppedTo(crop))
        saveImages(cutId)
    }

    private fun selectedImage(): CutImage? =
        openCutId?.let { cutId -> imagesOf(cutId).find { it.id == selectedImageId } }

    /** 한 번에 넣은 이미지는 여러 장이어도 실행 취소 한 단계다. */
    fun addImages(cutId: Long, uris: List<Uri>) = importing {
        val imported = uris.mapNotNull { store.importImage(it) }
        reportFailures(uris.size - imported.size)
        if (imported.isEmpty()) return@importing

        val current = imagesOf(cutId)
        val added = imported.mapIndexed { i, it ->
            CutImage.placed(
                BoardStore.newId(),
                it.file,
                it.width,
                it.height,
                order = current.size + i,
                alone = current.isEmpty() && imported.size == 1,
            )
        }
        editImages(cutId) { it + added }
        if (openCutId == cutId) selectedImageId = added.last().id
    }

    fun replaceImage(cutId: Long, imageId: Long, uri: Uri) = importing {
        val imported = store.importImage(uri)
        reportFailures(if (imported == null) 1 else 0)
        if (imported == null) return@importing
        editImages(cutId) { images ->
            images.map { if (it.id == imageId) it.replacedBy(imported.file, imported.width, imported.height) else it }
        }
    }

    /** 끄는 동안 화면에만 반영한다. 손을 떼면 [saveImages]로 기록한다. */
    fun showImage(cutId: Long, image: CutImage) {
        document.showImages(cutId, imagesOf(cutId).map { if (it.id == image.id) image else it })
    }

    /** 화면에 보이는 이미지를 기록한다. 마지막 기록 뒤의 변화가 실행 취소 한 단계다. */
    fun saveImages(cutId: Long) = save(document.recordImages(cutId))

    fun removeImage(cutId: Long, imageId: Long) {
        editImages(cutId) { images -> images.filter { it.id != imageId } }
        if (selectedImageId == imageId) selectedImageId = null
    }

    fun stackImage(cutId: Long, imageId: Long, toFront: Boolean) = editImages(cutId) { images ->
        val from = images.indexOfFirst { it.id == imageId }
        if (from < 0) images else images.moved(from, if (toFront) images.lastIndex else 0)
    }

    private fun editImages(cutId: Long, edit: (List<CutImage>) -> List<CutImage>) {
        // 이미지를 읽는 사이에 컷이 지워졌을 수 있다. 끄는 중이던 변화는 앞 단계로 나눠 둔다.
        if (cuts.none { it.id == cutId }) return
        saveImages(cutId)
        document.showImages(cutId, edit(imagesOf(cutId)))
        saveImages(cutId)
    }

    private fun importing(block: suspend () -> Unit) {
        viewModelScope.launch {
            imports++
            try {
                block()
            } finally {
                imports--
            }
        }
    }

    private fun reportFailures(count: Int) {
        if (count == 0) return
        toast("이미지 ${count}장을 읽지 못했습니다")
    }

    private fun CutText.toEntity(boardId: Long) = CutEntity(id, boardId, position = 0, context, audio, time)

    private fun List<CutImage>.toEntities(cutId: Long) = mapIndexed { i, image -> image.toEntity(cutId, i) }

    private fun CutImage.toEntity(cutId: Long, position: Int) =
        ImageEntity(
            id,
            cutId,
            file,
            x,
            y,
            width,
            height,
            position,
            crop.left,
            crop.top,
            crop.right,
            crop.bottom,
        )

    private fun ImageEntity.toImage() =
        CutImage(id, file, x, y, width, height, Crop(cropLeft, cropTop, cropRight, cropBottom))

    private companion object {
        const val PDF_FAILED = "PDF를 만들지 못했습니다."
    }

    /** 이벤트마다 새로 만들어 화면이 다시 그려지게 한다. */
    private class EraserTrail(val cutId: Long, val marks: List<EraserMark>) {
        operator fun component1() = cutId
        operator fun component2() = marks
    }
}
