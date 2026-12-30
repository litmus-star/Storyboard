package com.litmus.storyboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.litmus.storyboard.CutField
import com.litmus.storyboard.R
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class BoardActions(
    /** 마지막 값은 앞에 친 글자와 실행 취소 한 단계로 묶을지다. */
    val onTitle: (String, Boolean) -> Unit,
    val onText: (Long, CutField, String, Boolean) -> Unit,
    /** 새 컷이 들어갈 위치 */
    val onAddCut: (Int) -> Unit,
    val onOpenCut: (Long) -> Unit,
    val onReorder: (List<Long>) -> Unit,
    val onSetTimes: (Set<Long>, String) -> Unit,
    /** 첫 복사본의 위치를 돌려준다. */
    val onDuplicate: (Set<Long>) -> Int,
    val onDeleteCuts: (Set<Long>) -> Unit,
    val canUndo: () -> Boolean,
    val canRedo: () -> Boolean,
    /** 달라진 컷을 돌려준다. 보여 줄 컷이 없으면 null. */
    val onUndo: () -> Long?,
    val onRedo: () -> Long?,
)

private val ThinLine = 1.dp
private val ThickLine = 3.dp
private val HeaderHeight = 36.dp
internal val PageMargin = 16.dp
private val AddCutHeight = 56.dp
private val BottomSpace = 48.dp
private val HeaderStyle = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Black)
private val BodyStyle = TextStyle(color = Ink, fontSize = 15.sp, lineHeight = 21.sp)

/** 받은 양식에서 잰 열 너비 비율 그대로 화면 폭에 맞춘다. */
private class FormColumns(total: Dp) {
    private val unit = total / 887f
    val cut = unit * 38f
    val gap = unit * 25f
    val video = unit * 346f
    val context = unit * 278f
    val audio = unit * 147f
    val time = unit * 53f

    /** 테두리를 뺀 그림칸이 16:10이 되는 높이 */
    val rowHeight = (video - ThickLine * 2) / 1.6f + ThickLine
}

@Composable
fun BoardScreen(
    title: String,
    cuts: List<CutState>,
    /** 그림이나 이미지가 있는 컷인지 */
    hasPicture: (Long) -> Boolean,
    actions: BoardActions,
    viewport: BoardViewport,
    selection: CutSelection,
    /** Title 줄 오른쪽에 놓는 메뉴 */
    menu: @Composable () -> Unit,
    video: @Composable (cutId: Long, modifier: Modifier) -> Unit,
) {
    var cutsToDelete by remember { mutableStateOf(emptySet<Long>()) }
    var settingTime by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun revert(action: () -> Long?) {
        viewport.stop()
        viewport.hold()
        val index = action()?.let { id -> cuts.indexOfFirst { it.id == id } } ?: return
        if (index >= 0) viewport.reveal(scope, index)
    }

    fun requestDelete(ids: Set<Long>) {
        val empty = cuts.filter { it.id in ids }.all {
            it.context.isEmpty() && it.audio.isEmpty() && it.time.isEmpty() && !hasPicture(it.id)
        }
        if (empty) {
            actions.onDeleteCuts(ids)
            selection.clear()
        } else {
            cutsToDelete = ids
        }
    }

    Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()) {
        Box(Modifier.padding(horizontal = PageMargin)) {
            // 선택 막대가 떠도 표가 움직이지 않도록 Title 줄의 자리를 그대로 둔다.
            BoardHeader(title, actions.onTitle, hidden = selection.active) {
                HistoryButtons(actions, ::revert)
                ScaleButton(viewport, scope)
                menu()
            }
            if (selection.active) {
                SelectionBar(
                    count = selection.ids.size,
                    onClose = selection::clear,
                    onSelectAll = { selection.selectAll(cuts.map { it.id }) },
                    onSetTime = { settingTime = true },
                    onDuplicate = {
                        val first = actions.onDuplicate(selection.ids)
                        selection.clear()
                        scope.launch { viewport.list.animateScrollToItem(first) }
                    },
                    onDelete = { requestDelete(selection.ids) },
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        BoardTable(cuts, actions, viewport, selection, { requestDelete(setOf(it)) }, video)
    }

    if (cutsToDelete.isNotEmpty()) {
        val single = cutsToDelete.singleOrNull()
        AlertDialog(
            onDismissRequest = { cutsToDelete = emptySet() },
            title = {
                Text(
                    if (single != null) {
                        "컷 ${cuts.indexOfFirst { it.id == single } + 1}을 삭제할까요?"
                    } else {
                        "컷 ${cutsToDelete.size}개를 삭제할까요?"
                    },
                )
            },
            text = { Text("그림과 이미지, 메모가 함께 지워집니다. 앱을 닫기 전에는 실행 취소로 되돌릴 수 있습니다.") },
            confirmButton = {
                TextButton(onClick = {
                    actions.onDeleteCuts(cutsToDelete)
                    cutsToDelete = emptySet()
                    selection.clear()
                }) { Text("삭제") }
            },
            dismissButton = {
                TextButton(onClick = { cutsToDelete = emptySet() }) { Text("취소") }
            },
        )
    }

    if (settingTime) {
        TimeDialog(
            count = selection.ids.size,
            initial = cuts.filter { it.id in selection }.map { it.time }.distinct().singleOrNull().orEmpty(),
            onDismiss = { settingTime = false },
            onConfirm = {
                actions.onSetTimes(selection.ids, it)
                settingTime = false
                selection.clear()
            },
        )
    }
}

@Composable
private fun ColumnScope.BoardTable(
    cuts: List<CutState>,
    actions: BoardActions,
    viewport: BoardViewport,
    selection: CutSelection,
    onDelete: (Long) -> Unit,
    video: @Composable (cutId: Long, modifier: Modifier) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scroll = rememberBoardScroll(viewport)
    val touch = remember(viewport, scroll, selection) { BoardTouch(viewport, scroll, selection, scope) }

    val corner = with(density) { ScrollbarCorner.toPx() }
    val verticalBar = rememberScrollbar(viewport) {
        Scrollbar(
            vertical = true,
            extent = { viewport.verticalExtent },
            onScrollTo = viewport::scrollToY,
            before = { viewport.headerHeight },
            after = { if (viewport.horizontalExtent.overflows) corner else 0f },
        )
    }
    val horizontalBar = rememberScrollbar(viewport) {
        Scrollbar(
            vertical = false,
            extent = { viewport.horizontalExtent },
            onScrollTo = viewport::scrollToX,
            after = { if (viewport.verticalExtent.overflows) corner else 0f },
        )
    }

    // 메모를 쓰던 중이면 키보드가 남아 다음 화면을 가린다.
    val stopEditing = {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    BoxWithConstraints(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .clipToBounds()
            .scrollbar(verticalBar)
            .scrollbar(horizontalBar)
            .overscroll(scroll.horizontal)
            .pointerInput(touch) { touch.detect(this) }
            .pointerInput(touch) { touch.detectWheel(this) }
            .semantics {
                verticalScrollAxisRange = ScrollAxisRange(
                    value = { viewport.list.firstVisibleItemIndex.toFloat() },
                    maxValue = { cuts.size.toFloat() },
                )
                scrollBy { _, y ->
                    scope.launch { viewport.list.animateScrollBy(y) }
                    true
                }
            },
    ) {
        val columns = remember(maxWidth) { FormColumns(maxWidth - PageMargin * 2) }
        val drag = touch.drag
        val byId = cuts.associateBy { it.id }
        val rows = drag?.order?.mapNotNull { byId[it] } ?: cuts

        with(density) {
            viewport.width = constraints.maxWidth.toFloat()
            viewport.height = constraints.maxHeight.toFloat()
            viewport.baseHeaderHeight = HeaderHeight.toPx()
            viewport.baseRowHeight = columns.rowHeight.toPx()
            viewport.baseFooterHeight = (AddCutHeight + BottomSpace).toPx()
            viewport.rowCount = rows.size
            touch.baseCutColumnEnd = (PageMargin + columns.cut + columns.gap / 2).toPx()
            touch.edge = 72.dp.toPx()
        }
        touch.cutIds = { cuts.map { it.id } }
        touch.onReorder = actions.onReorder
        touch.onLift = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            stopEditing()
        }
        viewport.ApplyPending()

        val row: @Composable (Int, CutState, Modifier) -> Unit = { index, cut, modifier ->
            val dragged = drag != null && drag.cutId == cut.id
            // 함께 옮기는 컷은 접혀 있으므로 그 아래 번호를 그만큼 민다.
            val folded = if (drag != null && index > rows.indexOfFirst { it.id == drag.cutId }) {
                drag.moving.size - 1
            } else {
                0
            }
            CutRow(
                number = index + folded + 1,
                badge = if (dragged && drag.moving.size > 1) "${drag.moving.size}개" else null,
                cut = cut,
                columns = columns,
                selecting = selection.active,
                selected = cut.id in selection,
                menuOpen = touch.menuCutId == cut.id,
                onMenu = { open -> touch.menuCutId = if (open) cut.id else null },
                onToggle = { selection.toggle(cut.id) },
                onMove = { step ->
                    val target = index + step
                    if (target in cuts.indices) actions.onReorder(cuts.map { it.id }.moved(index, target))
                },
                onText = { field, value, joined -> actions.onText(cut.id, field, value, joined) },
                onOpen = {
                    stopEditing()
                    actions.onOpenCut(cut.id)
                },
                onInsertBelow = { actions.onAddCut(index + 1) },
                onDelete = { onDelete(cut.id) },
                video = video,
                modifier = modifier,
            )
        }

        CompositionLocalProvider(
            LocalDensity provides Density(density.density * viewport.layoutScale, density.fontScale),
        ) {
            Column(Modifier.page(viewport).padding(horizontal = PageMargin)) {
                ColumnHeader(columns)
                LazyColumn(
                    Modifier.overscroll(scroll.vertical).graphicsLayer { translationY = -viewport.residue },
                    state = viewport.list,
                    // 가로와 세로를 함께 움직여야 하므로 BoardTouch가 BoardScroll로 스크롤한다.
                    userScrollEnabled = false,
                    overscrollEffect = null,
                    contentPadding = PaddingValues(bottom = BottomSpace),
                ) {
                    itemsIndexed(rows, key = { _, cut -> cut.id }, contentType = { _, _ -> "cut" }) { index, cut ->
                        when {
                            drag == null -> row(index, cut, Modifier)
                            drag.cutId == cut.id -> Spacer(Modifier.height(columns.rowHeight))
                            else -> row(index, cut, Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null))
                        }
                    }
                    item(key = "add", contentType = "add") {
                        Box(
                            Modifier
                                .padding(start = columns.cut + columns.gap)
                                .fillMaxWidth()
                                .height(AddCutHeight)
                                .clickable(enabled = !selection.active) {
                                    actions.onAddCut(cuts.size)
                                    scope.launch { viewport.list.animateScrollToItem(cuts.size) }
                                }
                                .drawBehind { outline(top = false) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("컷 추가", style = HeaderStyle, color = if (selection.active) Muted else Ink)
                        }
                    }
                }
            }

            // 끄는 줄은 목록 위에 띄워 그린다. 목록에는 놓일 자리만 비워 둔다.
            val dragged = drag?.let { byId[it.cutId] }
            if (drag != null && dragged != null) {
                Box(Modifier.padding(top = HeaderHeight).fillMaxSize().clipToBounds()) {
                    Box(
                        Modifier
                            .page(viewport) { drag.shownTop.roundToInt() }
                            .padding(horizontal = PageMargin)
                            .background(Paper)
                            .drawWithContent {
                                drawContent()
                                val line = ThickLine.toPx()
                                drawLine(Ink, Offset(0f, 0f), Offset(size.width, 0f), line)
                                drawLine(Ink, Offset(0f, size.height), Offset(size.width, size.height), line)
                            },
                    ) {
                        row(rows.indexOf(dragged), dragged, Modifier)
                    }
                }
            }
        }
    }
}

/** 배율을 곱한 폭으로 배치하고 [viewport]가 보는 곳에 맞춰 옆으로 민다. 확대하는 동안에는 늘여서 그리기만 한다. */
private fun Modifier.page(viewport: BoardViewport, top: () -> Int = { 0 }) = layout { measurable, constraints ->
    val width = (constraints.maxWidth * viewport.layoutScale).roundToInt()
    // 줄여 보는 동안에는 그만큼 더 많은 줄이 보여야 한다.
    val height = ceil(constraints.maxHeight / viewport.stretch).toInt()
    val placeable = measurable.measure(
        constraints.copy(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = height),
    )
    layout(constraints.maxWidth, placeable.height.coerceAtMost(constraints.maxHeight)) {
        placeable.placeWithLayer(viewport.pageLeft.roundToInt(), top()) {
            scaleX = viewport.stretch
            scaleY = viewport.stretch
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

@Composable
private fun HistoryButtons(actions: BoardActions, revert: (() -> Long?) -> Unit) {
    IconButton(onClick = { revert(actions.onUndo) }, enabled = actions.canUndo()) {
        Icon(painterResource(R.drawable.ic_undo), "실행 취소")
    }
    IconButton(onClick = { revert(actions.onRedo) }, enabled = actions.canRedo()) {
        Icon(painterResource(R.drawable.ic_redo), "다시 실행")
    }
}

private val Scales = listOf(50, 75, 125, 150, 200, 300, 400)

/** 지금 배율을 보여 주고 누르면 고르게 한다. 배율은 여기서만 읽어 확대하는 동안 목록을 다시 구성하지 않는다. */
@Composable
private fun ScaleButton(viewport: BoardViewport, scope: CoroutineScope) {
    val percent by remember(viewport) { derivedStateOf { (viewport.scale * 100).roundToInt() } }
    var open by remember { mutableStateOf(false) }

    @Composable
    fun item(text: String, scale: Int) {
        val current = percent == scale
        DropdownMenuItem(
            text = { Text(text, fontWeight = if (current) FontWeight.Black else FontWeight.Normal) },
            onClick = {
                open = false
                viewport.changeScale(scope, scale / 100f)
            },
            modifier = Modifier.semantics { selected = current },
            leadingIcon = {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    if (current) Box(Modifier.size(8.dp).background(Ink, CircleShape))
                }
            },
        )
    }

    Box {
        TextButton(
            onClick = { open = true },
            modifier = Modifier.semantics { contentDescription = "배율 $percent%" },
        ) {
            Box(contentAlignment = Alignment.Center) {
                // 자릿수가 달라져도 버튼의 폭이 그대로이게 가장 긴 글자의 자리를 잡아 둔다.
                Text("400%", Modifier.alpha(0f).clearAndSetSemantics {}, maxLines = 1, softWrap = false)
                Text("$percent%", Modifier.clearAndSetSemantics {}, maxLines = 1, softWrap = false)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            item("화면 너비에 맞추기 (100%)", 100)
            HorizontalDivider(color = Ink)
            Scales.forEach { item("$it%", it) }
        }
    }
}

@Composable
private fun BoardHeader(title: String, onTitle: (String, Boolean) -> Unit, hidden: Boolean, menu: @Composable () -> Unit) {
    val style = HeaderStyle.copy(fontSize = 18.sp)
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .drawBehind { thickBottomLine() }
            .padding(bottom = 4.dp)
            .then(if (hidden) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LabeledField("Title :", title, onTitle, style, enabled = !hidden, Modifier.weight(1f))
            // 선택 막대에 가려진 동안 눌리지 않게 뺀다.
            if (!hidden) menu()
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onSetTime: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
) {
    Row(modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onClose) { Text("닫기") }
        Text("${count}개 선택", Modifier.padding(horizontal = 8.dp), style = HeaderStyle.copy(fontSize = 18.sp))
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onSelectAll) { Text("전체 선택") }
        TextButton(onClick = onSetTime) { Text("시간 입력") }
        TextButton(onClick = onDuplicate) { Text("복제") }
        TextButton(onClick = onDelete) { Text("삭제") }
    }
}

@Composable
private fun TimeDialog(count: Int, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var time by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("컷 ${count}개의 시간") },
        text = {
            Column {
                BasicTextField(
                    value = time,
                    onValueChange = { time = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .semantics { contentDescription = "시간" }
                        .drawBehind { outline() }
                        .padding(12.dp),
                    textStyle = BodyStyle.copy(fontSize = 18.sp, lineHeight = 26.sp),
                    maxLines = 4,
                    cursorBrush = SolidColor(Ink),
                )
                Text("비워 두면 고른 컷의 시간이 지워집니다.", Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(time.text) }) { Text("적용") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
private fun LabeledField(
    label: String,
    value: String,
    onValueChange: (String, Boolean) -> Unit,
    style: TextStyle,
    enabled: Boolean,
    modifier: Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = style)
        Spacer(Modifier.width(8.dp))
        EditableText(
            value,
            onValueChange,
            Modifier
                .weight(1f)
                .semantics { contentDescription = label },
            style.copy(fontWeight = FontWeight.Normal),
            enabled,
            singleLine = true,
        )
    }
}

@Composable
private fun ColumnHeader(columns: FormColumns) {
    Row(Modifier.fillMaxWidth().height(HeaderHeight)) {
        HeaderCell("Cut", Modifier.width(columns.cut).drawBehind { outline() })
        Spacer(Modifier.width(columns.gap))
        Row(
            Modifier.fillMaxHeight().drawBehind {
                outline()
                // 첫 그림칸의 위쪽 굵은 테두리
                val y = size.height - ThickLine.toPx() / 2
                drawLine(Ink, Offset(0f, y), Offset(columns.video.toPx(), y), ThickLine.toPx())
            },
        ) {
            HeaderCell("Video", Modifier.width(columns.video))
            HeaderCell("Context", Modifier.width(columns.context).drawBehind { leftLine() })
            HeaderCell("Audio", Modifier.width(columns.audio).drawBehind { leftLine(dotted = true) })
            HeaderCell("Time", Modifier.width(columns.time).drawBehind { leftLine() })
        }
    }
}

@Composable
private fun HeaderCell(text: String, modifier: Modifier) {
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        // 시스템 글꼴을 키우면 좁은 열의 제목이 칸을 넘으므로 그 열만 글자를 줄인다.
        BasicText(
            text,
            Modifier.padding(horizontal = 2.dp),
            style = HeaderStyle,
            softWrap = false,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(6.sp, HeaderStyle.fontSize, 0.5.sp),
        )
    }
}

@Composable
private fun CutRow(
    number: Int,
    badge: String?,
    cut: CutState,
    columns: FormColumns,
    selecting: Boolean,
    selected: Boolean,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    onToggle: () -> Unit,
    /** -1이면 위로, 1이면 아래로 */
    onMove: (Int) -> Unit,
    onText: (CutField, String, Boolean) -> Unit,
    onOpen: () -> Unit,
    onInsertBelow: () -> Unit,
    onDelete: () -> Unit,
    video: @Composable (cutId: Long, modifier: Modifier) -> Unit,
    modifier: Modifier,
) {
    Row(modifier.fillMaxWidth().height(columns.rowHeight)) {
        // 터치는 BoardTouch가 판단한다. 여기에는 화면 읽기 프로그램이 쓸 동작만 둔다.
        val semantics = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "컷 $number"
            role = Role.Button
            if (selecting) this.selected = selected
            onClick(if (selecting) "선택 바꾸기" else "컷 메뉴") {
                if (selecting) onToggle() else onMenu(true)
                true
            }
            onLongClick("여러 컷 선택") {
                if (!selected) onToggle()
                true
            }
            customActions = listOf(
                CustomAccessibilityAction("위로 이동") { onMove(-1); true },
                CustomAccessibilityAction("아래로 이동") { onMove(1); true },
            )
        }
        CutNumberCell(
            number,
            badge,
            selected,
            menuOpen,
            { onMenu(false) },
            onInsertBelow,
            onDelete,
            semantics.width(columns.cut),
        )
        Spacer(Modifier.width(columns.gap))
        Box(
            Modifier
                .width(columns.video)
                .fillMaxHeight()
                .background(Ink)
                .padding(start = ThickLine, end = ThickLine, bottom = ThickLine)
                .background(Paper),
        ) {
            video(
                cut.id,
                Modifier
                    .fillMaxSize()
                    .clickable(onClickLabel = "크게 그리기", onClick = if (selecting) onToggle else onOpen)
                    .semantics { contentDescription = "컷 $number 그림" },
            )
        }
        Row(Modifier.fillMaxHeight().drawBehind { outline(top = false, left = false) }) {
            CellField(cut.context, "컷 $number Context", Modifier.width(columns.context), enabled = !selecting) { value, joined ->
                onText(CutField.Context, value, joined)
            }
            CellField(
                cut.audio,
                "컷 $number Audio",
                Modifier.width(columns.audio).drawBehind { leftLine(dotted = true) },
                enabled = !selecting,
            ) { value, joined -> onText(CutField.Audio, value, joined) }
            CellField(
                cut.time,
                "컷 $number Time",
                Modifier.width(columns.time).drawBehind { leftLine() },
                enabled = !selecting,
                horizontalPadding = 4.dp,
            ) { value, joined -> onText(CutField.Time, value, joined) }
        }
    }
}

@Composable
private fun CutNumberCell(
    number: Int,
    badge: String?,
    selected: Boolean,
    menuOpen: Boolean,
    onCloseMenu: () -> Unit,
    onInsertBelow: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
) {
    val color = if (selected) Paper else Ink
    Box(
        modifier
            .fillMaxHeight()
            .background(if (selected) Ink else Paper)
            .drawBehind {
                outline(top = false)
                // 검은 칸이 이어져도 컷의 경계가 보이게 한다.
                if (selected) drawLine(Paper, Offset(0f, size.height), Offset(size.width, size.height), 2.dp.toPx())
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // 줄 높이를 메모칸과 맞춰야 첫 줄이 나란해진다.
            Text("$number", style = HeaderStyle.copy(color = color, lineHeight = BodyStyle.lineHeight))
            if (badge != null) Text(badge, style = BodyStyle.copy(color = color), maxLines = 1, softWrap = false)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = onCloseMenu) {
            DropdownMenuItem(
                text = { Text("아래에 컷 추가") },
                onClick = {
                    onCloseMenu()
                    onInsertBelow()
                },
            )
            DropdownMenuItem(
                text = { Text("컷 삭제") },
                onClick = {
                    onCloseMenu()
                    onDelete()
                },
            )
        }
    }
}

@Composable
private fun CellField(
    value: String,
    label: String,
    modifier: Modifier,
    enabled: Boolean,
    horizontalPadding: Dp = 8.dp,
    onValueChange: (String, Boolean) -> Unit,
) {
    EditableText(
        value,
        onValueChange,
        modifier
            .fillMaxHeight()
            .semantics { contentDescription = label },
        BodyStyle,
        enabled,
    ) { field ->
        Box(Modifier.fillMaxSize().padding(horizontal = horizontalPadding, vertical = 8.dp)) { field() }
    }
}

/**
 * 실행 취소로 [value]가 밖에서 바뀌면 조합 중이던 글자를 버리고 바뀐 곳 뒤에 커서를 둔다.
 * [onValueChange]의 둘째 값은 조합 중인 글자를 이어서 고쳤는지다.
 */
@Composable
internal fun EditableText(
    value: String,
    onValueChange: (String, Boolean) -> Unit,
    modifier: Modifier,
    style: TextStyle,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    decoration: @Composable (@Composable () -> Unit) -> Unit = { it() },
) {
    var typed by remember { mutableStateOf(TextFieldValue(value)) }
    val shown = if (typed.text == value) typed else TextFieldValue(value, TextRange(endOfChange(typed.text, value)))
    SideEffect { if (typed.text != shown.text) typed = shown }
    BasicTextField(
        value = shown,
        onValueChange = {
            val before = typed
            typed = it
            val joined = before.composition != null && before.composition?.start == it.composition?.start
            if (it.text != before.text) onValueChange(it.text, joined)
        },
        modifier = modifier,
        enabled = enabled,
        textStyle = style,
        singleLine = singleLine,
        cursorBrush = SolidColor(Ink),
        decorationBox = decoration,
    )
}

private fun endOfChange(before: String, after: String): Int {
    val same = before.commonSuffixWith(after).length
    return (after.length - same).coerceAtLeast(before.commonPrefixWith(after).length)
}

private fun DrawScope.thickBottomLine() {
    val y = size.height - 2.dp.toPx()
    drawLine(Ink, Offset(0f, y), Offset(size.width, y), 4.dp.toPx())
}

private fun DrawScope.outline(top: Boolean = true, left: Boolean = true) {
    val w = ThinLine.toPx()
    val right = size.width - w / 2
    val bottom = size.height - w / 2
    if (top) drawLine(Ink, Offset(0f, w / 2), Offset(size.width, w / 2), w)
    if (left) drawLine(Ink, Offset(w / 2, 0f), Offset(w / 2, size.height), w)
    drawLine(Ink, Offset(right, 0f), Offset(right, size.height), w)
    drawLine(Ink, Offset(0f, bottom), Offset(size.width, bottom), w)
}

private fun DrawScope.leftLine(dotted: Boolean = false) {
    val effect = if (dotted) {
        PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx()))
    } else {
        null
    }
    drawLine(Ink, Offset(0f, 0f), Offset(0f, size.height), ThinLine.toPx(), pathEffect = effect)
}
