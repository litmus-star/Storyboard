package com.litmus.storyboard.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.litmus.storyboard.data.BoardSummary

@Composable
fun BoardsScreen(
    boards: List<BoardSummary>,
    onClose: () -> Unit,
    onOpen: (Long) -> Unit,
    onCreate: () -> Unit,
    onOpenFile: () -> Unit,
    onDelete: (Long) -> Unit,
) {
    var deleting by remember { mutableStateOf<BoardSummary?>(null) }
    val context = LocalContext.current
    val scroll = rememberScrollState()
    val bar = rememberScrollbar(scroll) {
        Scrollbar(
            vertical = true,
            extent = {
                val height = scroll.viewportSize.toFloat()
                ScrollExtent(scroll.value.toFloat(), height, height + scroll.maxValue)
            },
            onScrollTo = { scroll.dispatchRawDelta(it - scroll.value) },
        )
    }

    Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = PageMargin).heightIn(min = 60.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("닫기") }
            Text(
                "스토리보드 목록",
                Modifier.padding(horizontal = 8.dp),
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onOpenFile) { Text("파일 열기") }
            TextButton(onClick = onCreate) { Text("새로 만들기") }
        }
        HorizontalDivider(Modifier.padding(horizontal = PageMargin), thickness = 4.dp, color = Ink)
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .scrollbar(bar)
                .verticalScroll(scroll)
                .padding(horizontal = PageMargin),
        ) {
            boards.forEach { board ->
                key(board.id) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 72.dp)
                            .clickable(onClickLabel = "열기") { onOpen(board.id) }
                            .padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            board.name,
                            Modifier.weight(1f),
                            color = if (board.title.isBlank()) Muted else Ink,
                            fontSize = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(16.dp))
                        Text("컷 ${board.cutCount}개", fontSize = 15.sp)
                        Spacer(Modifier.width(24.dp))
                        if (board.updatedAt > 0) {
                            val time = DateUtils.formatDateTime(
                                context,
                                board.updatedAt,
                                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR,
                            )
                            Text(time, Modifier.semantics { contentDescription = "마지막 수정 $time" }, fontSize = 15.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = { deleting = board },
                            modifier = Modifier.semantics { contentDescription = "${board.name} 삭제" },
                        ) { Text("삭제") }
                    }
                    HorizontalDivider(color = Ink)
                }
            }
        }
    }

    deleting?.let { board ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("'${board.name}' 스토리보드를 삭제할까요?") },
            text = {
                Text(
                    "컷 ${board.cutCount}개의 그림과 이미지, 메모가 앱에서 지워지며 되돌릴 수 없습니다. " +
                        "따로 저장한 파일은 그대로 남습니다.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDelete(board.id)
                }) { Text("삭제") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}

private val BoardSummary.name get() = title.ifBlank { "제목 없음" }
