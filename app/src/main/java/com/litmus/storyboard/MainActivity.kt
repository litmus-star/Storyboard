package com.litmus.storyboard

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.ink.brush.Brush
import androidx.ink.strokes.Stroke
import com.litmus.storyboard.data.BoardFile
import com.litmus.storyboard.data.fileNameFor
import com.litmus.storyboard.ink.EraserMark
import com.litmus.storyboard.ink.ImageLayer
import com.litmus.storyboard.ink.InkCanvas
import com.litmus.storyboard.ink.InkHostLayout
import com.litmus.storyboard.ink.InkZones
import com.litmus.storyboard.ink.MarkRenderer
import com.litmus.storyboard.ink.PenListener
import com.litmus.storyboard.ink.penBrush
import com.litmus.storyboard.ui.BoardActions
import com.litmus.storyboard.ui.BoardScreen
import com.litmus.storyboard.ui.BoardsScreen
import com.litmus.storyboard.ui.DrawScreen
import com.litmus.storyboard.ui.FileActions
import com.litmus.storyboard.ui.FileMenu
import com.litmus.storyboard.ui.FileTaskDialog
import com.litmus.storyboard.ui.ImageActions
import com.litmus.storyboard.ui.ProblemDialog
import com.litmus.storyboard.ui.StoryboardTheme
import com.litmus.storyboard.ui.rememberBoardViewport
import com.litmus.storyboard.ui.rememberCutSelection

class MainActivity : ComponentActivity() {
    private val model by viewModels<BoardViewModel>()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFileFrom(intent)
    }

    /** 다른 앱에서 고른 파일을 연다. 접근 허용이 곧 사라지므로 저장할 파일로 연결하지는 않는다. */
    private fun openFileFrom(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        // 최근 앱에서 다시 켰을 때 같은 파일을 또 열지 않는다.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        intent.data?.let { model.openFile(it, keepLink = false) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 종이처럼 항상 흰 바탕이므로 시스템 아이콘은 어둡게 고정한다.
        val bars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openFileFrom(intent)

        val zones = InkZones()
        val content = ComposeView(this).apply {
            setContent { StoryboardTheme { App(model, zones) } }
        }
        val host = InkHostLayout(
            context = this,
            content = content,
            zones = zones,
            listener = object : PenListener {
                override val brush: Brush get() = penBrush(model.penSize)
                override val eraserSize get() = model.eraserSize
                override val erasing get() = model.erasing

                override fun onPenDown() {
                    zones.onPenDown()
                    model.selectedImageId = null
                }

                override fun onStroke(cutId: Long, stroke: Stroke) = model.addStroke(cutId, stroke)
                override fun onErase(cutId: Long, marks: List<EraserMark>) = model.erase(cutId, marks)
                override fun onEraseEnd(cutId: Long) = model.endErase()
            },
        )
        setContentView(
            host,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }
}

@Composable
private fun App(model: BoardViewModel, zones: InkZones) {
    val fileActions = rememberFileActions(model)
    model.task?.let { FileTaskDialog(it, onCancel = model::cancelTask) }
    model.problem?.let { ProblemDialog(it, onDismiss = { model.problem = null }) }
    if (!model.loaded) return

    model.boards?.let { boards ->
        BackHandler { model.closeBoards() }
        BoardsScreen(
            boards = boards,
            onClose = model::closeBoards,
            onOpen = model::openBoard,
            onCreate = model::createBoard,
            onOpenFile = fileActions.onOpen,
            onDelete = model::deleteBoard,
        )
        return
    }
    // 스토리보드를 바꾸면 스크롤과 확대, 선택을 처음부터 시작한다.
    key(model.boardId) { Board(model, zones, fileActions) }
}

@Composable
private fun Board(model: BoardViewModel, zones: InkZones, fileActions: FileActions) {
    val context = LocalContext.current
    val files = remember { (context.applicationContext as StoryboardApp).images }
    val renderer = remember { MarkRenderer() }
    val video: @Composable (Long, Modifier) -> Unit = { cutId, modifier ->
        Box(modifier) {
            ImageLayer(model.imagesOf(cutId), files, Modifier.fillMaxSize())
            InkCanvas(
                cutId,
                marks = { model.marksOf(cutId) },
                erasing = { model.erasingOf(cutId) },
                zones,
                renderer,
                Modifier.fillMaxSize(),
            )
        }
    }
    val listState = rememberLazyListState()
    val viewport = rememberBoardViewport(listState)
    val selection = rememberCutSelection()
    val imageActions = rememberImageActions(model)
    val openIndex = model.cuts.indexOfFirst { it.id == model.openCutId }
    SideEffect {
        zones.acceptsPen = openIndex < 0 || model.cropDraft == null
        zones.onPenDown = { viewport.stop() }
    }

    if (openIndex >= 0) {
        val cutId = model.cuts[openIndex].id
        BackHandler {
            when {
                model.cropDraft != null -> model.cropDraft = null
                model.selectedImageId != null -> model.selectedImageId = null
                else -> model.openCut(null)
            }
        }
        DrawScreen(
            cutId = cutId,
            cutNumber = openIndex + 1,
            cutCount = model.cuts.size,
            erasing = model.erasing,
            penSize = model.penSize,
            eraserSize = model.eraserSize,
            canUndo = model.canUndo(cutId),
            canRedo = model.canRedo(cutId),
            onErasing = { model.erasing = it },
            onPenSize = { model.penSize = it },
            onEraserSize = { model.eraserSize = it },
            onUndo = { model.undo(cutId) },
            onRedo = { model.redo(cutId) },
            onMove = { model.openCut(model.cuts[openIndex + it].id) },
            onClose = { model.openCut(null) },
            images = model.imagesOf(cutId),
            selectedImageId = model.selectedImageId,
            crop = model.cropDraft,
            penUsedAt = { zones.penUsedAt },
            files = files,
            importing = model.importing,
            imageActions = imageActions,
            video = video,
        )
    } else {
        BackHandler(enabled = selection.active) { selection.clear() }
        BoardScreen(
            title = model.title,
            cuts = model.cuts,
            hasPicture = model::hasPicture,
            actions = remember(model) {
                BoardActions(
                    onTitle = model::updateTitle,
                    onText = model::updateText,
                    onAddCut = { model.addCut(it) },
                    onOpenCut = model::openCut,
                    onReorder = model::reorderCuts,
                    onSetTimes = model::setTimes,
                    onDuplicate = model::duplicateCuts,
                    onDeleteCuts = model::deleteCuts,
                    canUndo = { model.canUndo },
                    canRedo = { model.canRedo },
                    onUndo = { model.undo() },
                    onRedo = { model.redo() },
                )
            },
            viewport = viewport,
            selection = selection,
            menu = { FileMenu(model.fileName, model.changedSinceSave, fileActions) },
            video = video,
        )
    }
}

/** 시스템 파일 선택기를 쓰므로 저장소 권한이 필요 없다. */
@Composable
private fun rememberFileActions(model: BoardViewModel): FileActions {
    val context = LocalContext.current
    val saver = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) model.saveTo(uri)
    }
    val pdfSaver = rememberLauncherForActivityResult(CreateDocument("application/pdf")) { uri ->
        if (uri != null) model.exportPdf(uri)
    }
    val opener = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) model.openFile(uri, keepLink = true)
    }

    fun choose(launch: () -> Unit) {
        try {
            launch()
        } catch (e: ActivityNotFoundException) {
            model.problem = "이 기기에는 파일을 고르는 앱이 없습니다."
        }
    }

    val saveAs = { choose { saver.launch(fileNameFor(model.title, BoardFile.EXTENSION)) } }
    LaunchedEffect(model.needsPlace) {
        if (!model.needsPlace) return@LaunchedEffect
        model.needsPlace = false
        saveAs()
    }
    LaunchedEffect(model.pdfToShare) {
        val file = model.pdfToShare ?: return@LaunchedEffect
        model.pdfToShare = null
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // 공유 창의 미리보기도 파일을 읽을 수 있어야 한다.
        send.clipData = ClipData.newRawUri(file.name, uri)
        context.startActivity(Intent.createChooser(send, null))
    }
    return remember(model) {
        FileActions(
            onSave = model::save,
            onSaveAs = saveAs,
            // .storyboard에는 정해진 종류가 없어 모든 파일을 보여 주고 연 다음에 확인한다.
            onOpen = { choose { opener.launch(arrayOf("*/*")) } },
            onExportPdf = { choose { pdfSaver.launch(fileNameFor(model.title, "pdf")) } },
            onSharePdf = model::sharePdf,
            onShowBoards = model::showBoards,
        )
    }
}

/** 시스템 사진 선택기를 쓰므로 저장소 권한이 필요 없다. */
@Composable
private fun rememberImageActions(model: BoardViewModel): ImageActions {
    // 고르는 동안 화면이 다시 만들어져도 어느 컷에 넣을지 잊지 않게 저장한다.
    var targetCut by rememberSaveable { mutableLongStateOf(0L) }
    var targetImage by rememberSaveable { mutableLongStateOf(0L) }

    val adder = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty() && model.cuts.any { it.id == targetCut }) {
            if (model.openCutId != targetCut) model.openCut(targetCut)
            model.addImages(targetCut, uris)
        }
    }
    val replacer = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) model.replaceImage(targetCut, targetImage, uri)
    }
    return remember(model) {
        ImageActions(
            onAdd = {
                model.openCutId?.let {
                    targetCut = it
                    adder.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                }
            },
            onSelect = { model.selectedImageId = it },
            onShow = { image -> model.openCutId?.let { model.showImage(it, image) } },
            onSave = { model.openCutId?.let(model::saveImages) },
            onReplace = { id ->
                model.openCutId?.let {
                    targetCut = it
                    targetImage = id
                    replacer.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                }
            },
            onRemove = { id -> model.openCutId?.let { model.removeImage(it, id) } },
            onStartCrop = model::startCropping,
            onCrop = { model.cropDraft = it },
            onFinishCrop = model::finishCropping,
            onStack = { id, front -> model.openCutId?.let { model.stackImage(it, id, front) } },
        )
    }
}
