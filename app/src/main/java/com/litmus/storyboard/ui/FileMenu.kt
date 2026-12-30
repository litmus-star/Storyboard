package com.litmus.storyboard.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.litmus.storyboard.FileTask

class FileActions(
    val onSave: () -> Unit,
    val onSaveAs: () -> Unit,
    val onOpen: () -> Unit,
    val onExportPdf: () -> Unit,
    val onSharePdf: () -> Unit,
    val onShowBoards: () -> Unit,
)

@Composable
fun FileMenu(
    /** 연결된 파일의 이름. 파일로 저장한 적이 없으면 null. */
    fileName: String?,
    changed: Boolean,
    actions: FileActions,
) {
    var open by remember { mutableStateOf(false) }

    @Composable
    fun item(text: String, detail: String? = null, onClick: () -> Unit) = DropdownMenuItem(
        text = {
            Column {
                Text(text)
                if (detail != null) Text(detail, color = Muted, fontSize = 12.sp)
            }
        },
        onClick = {
            open = false
            onClick()
        },
    )

    Box {
        TextButton(onClick = { open = true }) { Text("파일") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val state = when {
                fileName == null -> "연결된 파일 없음"
                changed -> "$fileName, 저장하지 않은 변경 있음"
                else -> "$fileName, 모두 저장됨"
            }
            item("저장", state, actions.onSave)
            item("다른 이름으로 저장", onClick = actions.onSaveAs)
            item("파일 열기", onClick = actions.onOpen)
            HorizontalDivider(color = Ink)
            item("PDF 내보내기", onClick = actions.onExportPdf)
            item("PDF 공유", onClick = actions.onSharePdf)
            HorizontalDivider(color = Ink)
            item("스토리보드 목록", onClick = actions.onShowBoards)
        }
    }
}

/** 파일을 다루는 동안 화면을 막는다. 창이 따로 떠서 펜 입력도 그림칸에 닿지 않는다. */
@Composable
fun FileTaskDialog(task: FileTask, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(task.name) },
        text = { Text(task.progress ?: "잠시 기다려 주세요.") },
        confirmButton = { if (task.cancellable) TextButton(onClick = onCancel) { Text("취소") } },
    )
}

@Composable
fun ProblemDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("확인") } },
    )
}
