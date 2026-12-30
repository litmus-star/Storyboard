package com.litmus.storyboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.litmus.storyboard.data.ImageFiles

/** 펜 굵기. 값은 폭 1600인 그림칸 좌표계 기준이다. */
enum class PenSize(val label: String, val value: Float) {
    Small("가늘게", 4f),
    Medium("보통", 8f),
    Large("굵게", 18f),
}

/** 지우개의 지름. 값은 폭 1600인 그림칸 좌표계 기준이다. */
enum class EraserSize(val label: String, val value: Float) {
    Small("가늘게", 16f),
    Medium("보통", 40f),
    Large("굵게", 96f),
}

@Composable
fun DrawScreen(
    cutId: Long,
    cutNumber: Int,
    cutCount: Int,
    erasing: Boolean,
    penSize: Float,
    eraserSize: Float,
    canUndo: Boolean,
    canRedo: Boolean,
    onErasing: (Boolean) -> Unit,
    onPenSize: (Float) -> Unit,
    onEraserSize: (Float) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    /** -1이면 이전 컷, 1이면 다음 컷 */
    onMove: (Int) -> Unit,
    onClose: () -> Unit,
    images: List<CutImage>,
    selectedImageId: Long?,
    /** 고른 이미지를 자르는 중이면 지금 틀의 영역 */
    crop: Crop?,
    penUsedAt: () -> Long,
    files: ImageFiles,
    importing: Boolean,
    imageActions: ImageActions,
    video: @Composable (cutId: Long, modifier: Modifier) -> Unit,
) {
    val selected = images.find { it.id == selectedImageId }
    Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()) {
        if (crop != null && selected != null) {
            CropTools(crop, imageActions)
            CropLayer(selected, crop, files, imageActions.onCrop, Modifier.weight(1f).fillMaxWidth())
            return@Column
        }
        ToolRows(
            navigation = {
                TextButton(onClick = onClose) { Text("목록으로") }
                ToolTitle("Cut $cutNumber")
                TextButton(onClick = { onMove(-1) }, enabled = cutNumber > 1) { Text("이전 컷") }
                TextButton(onClick = { onMove(1) }, enabled = cutNumber < cutCount) { Text("다음 컷") }
            },
            history = {
                TextButton(onClick = onUndo, enabled = canUndo) { Text("실행 취소") }
                TextButton(onClick = onRedo, enabled = canRedo) { Text("다시 실행") }
            },
            pens = {
                ToolOptions(erasing, onErasing)
                if (erasing) EraserSizes(eraserSize, onEraserSize) else PenSizes(penSize, onPenSize)
            },
            image = { ImageTools(images.isNotEmpty(), selected, importing, imageActions) },
        )
        DrawArea(cutId, cutNumber, images, selectedImageId, penUsedAt, imageActions, video)
    }
}

@Composable
private fun ColumnScope.DrawArea(
    cutId: Long,
    cutNumber: Int,
    images: List<CutImage>,
    selectedImageId: Long?,
    penUsedAt: () -> Long,
    imageActions: ImageActions,
    video: @Composable (cutId: Long, modifier: Modifier) -> Unit,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var cell by remember { mutableStateOf(Rect.Zero) }
    Box(
        Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .background(Ink)
                .padding(4.dp)
                .background(Paper),
        ) {
            video(
                cutId,
                Modifier
                    .aspectRatio(CELL_WIDTH / CELL_HEIGHT)
                    .onGloballyPositioned { cell = Rect(it.positionInRoot(), it.size.toSize()) }
                    .semantics { contentDescription = "컷 $cutNumber 그림" },
            )
        }
        if (images.isNotEmpty()) {
            ImageAdjustLayer(
                images,
                selectedImageId,
                cell.translate(-origin),
                imageActions,
                penUsedAt,
                Modifier.matchParentSize().clipToBounds(),
            )
        }
    }
}

/**
 * 폭과 글꼴 크기에 맞춰 도구를 한 줄에서 세 줄로 나눈다. 이미지를 고를 때 줄 수가 바뀌면
 * 그림칸이 움직이므로, 도구가 가장 많을 때를 기준으로 줄 수를 미리 정한다.
 */
@Composable
private fun ToolRows(
    navigation: @Composable () -> Unit,
    history: @Composable () -> Unit,
    pens: @Composable () -> Unit,
    image: @Composable () -> Unit,
) {
    BoxWithConstraints {
        val room = maxWidth / LocalDensity.current.fontScale
        Column {
            when {
                room >= 1240.dp -> ToolRow {
                    ToolGroup(navigation)
                    ToolGroup(image)
                    ToolGroup {
                        pens()
                        history()
                    }
                }
                room >= 760.dp -> {
                    ToolRow {
                        ToolGroup(navigation)
                        ToolGroup(history)
                    }
                    ToolRow {
                        ToolGroup(pens)
                        ToolGroup(image)
                    }
                }
                else -> {
                    ToolRow {
                        ToolGroup(navigation)
                        ToolGroup(history)
                    }
                    ToolRow { ToolGroup(pens) }
                    ToolRow { ToolGroup(image) }
                }
            }
        }
    }
}

/** 그래도 폭이 모자라면 잘리지 않고 다음 줄로 넘어간다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolRow(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolGroup(content: @Composable () -> Unit) {
    FlowRow(itemVerticalAlignment = Alignment.CenterVertically) { content() }
}

@Composable
private fun ToolTitle(text: String) {
    Text(text, Modifier.padding(horizontal = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.Black)
}

/** 이미지를 고르지 않았으면 고르는 방법을, 골랐으면 할 수 있는 일을 보여 준다. */
@Composable
private fun ImageTools(hasImages: Boolean, selected: CutImage?, importing: Boolean, actions: ImageActions) {
    if (selected != null) {
        TextButton(onClick = actions.onStartCrop, enabled = !importing) { Text("자르기") }
        TextButton(onClick = { actions.onReplace(selected.id) }, enabled = !importing) { Text("바꾸기") }
        TextButton(onClick = { actions.onRemove(selected.id) }) { Text("삭제") }
        TextButton(onClick = { actions.onStack(selected.id, true) }) { Text("맨 앞으로") }
        TextButton(onClick = { actions.onStack(selected.id, false) }) { Text("맨 뒤로") }
    } else if (hasImages) {
        Text(
            "손가락으로 이미지를 탭하면 조정할 수 있습니다",
            Modifier.padding(horizontal = 8.dp),
            color = Muted,
            fontSize = 14.sp,
        )
    }
    TextButton(onClick = actions.onAdd, enabled = !importing) { Text(if (importing) "넣는 중" else "이미지 넣기") }
}

@Composable
private fun CropTools(crop: Crop, actions: ImageActions) {
    ToolRow {
        ToolGroup {
            TextButton(onClick = { actions.onCrop(null) }) { Text("취소") }
            ToolTitle("자르기")
        }
        ToolGroup {
            TextButton(onClick = { actions.onCrop(Crop.Full) }, enabled = crop != Crop.Full) { Text("원본으로") }
            TextButton(onClick = actions.onFinishCrop) { Text("완료") }
        }
    }
}

@Composable
private fun ToolOptions(erasing: Boolean, onErasing: (Boolean) -> Unit) {
    Row(Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        PenOption("펜", selected = !erasing, onSelect = { onErasing(false) }) { color ->
            Box(Modifier.size(12.dp).background(color, CircleShape))
        }
        PenOption("지우개", selected = erasing, onSelect = { onErasing(true) }) { color ->
            Box(Modifier.size(16.dp).border(2.dp, color, CircleShape))
        }
        Box(Modifier.padding(horizontal = 8.dp).size(1.dp, 32.dp).background(Muted))
    }
}

@Composable
private fun PenSizes(penSize: Float, onPenSize: (Float) -> Unit) {
    Row(Modifier.selectableGroup()) {
        PenSize.entries.forEach { size ->
            PenOption(size.label, selected = size.value == penSize, onSelect = { onPenSize(size.value) }) { color ->
                Box(Modifier.width(36.dp).height((size.value / 2.5f).dp).background(color))
            }
        }
    }
}

@Composable
private fun EraserSizes(eraserSize: Float, onEraserSize: (Float) -> Unit) {
    Row(Modifier.selectableGroup()) {
        EraserSize.entries.forEach { size ->
            PenOption(size.label, size.value == eraserSize, onSelect = { onEraserSize(size.value) }) { color ->
                Box(Modifier.size((6 + size.value / 6).dp).border(2.dp, color, CircleShape))
            }
        }
    }
}

@Composable
private fun PenOption(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    mark: @Composable (Color) -> Unit,
) {
    val color = if (selected) Ink else Muted
    Column(
        Modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .widthIn(min = 64.dp)
            .heightIn(min = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) { mark(color) }
        Text(
            label,
            color = color,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Black else FontWeight.Normal,
        )
        Spacer(Modifier.height(4.dp))
    }
}
