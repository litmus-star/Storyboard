package com.litmus.storyboard

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextStyle
import com.litmus.storyboard.ink.CutPicture
import com.litmus.storyboard.ui.CutState
import com.litmus.storyboard.ui.EditableText
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** 한글을 조합하는 도중에 실행 취소와 다시 실행을 눌러도 글자가 깨지지 않는지 키보드가 쓰는 길로 확인한다. */
@OptIn(ExperimentalComposeUiApi::class)
class EditableTextTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var clock = 0L
    private val document = BoardDocument<String, String> { clock }.apply {
        load("", listOf(CutState(1, "앞")), mapOf(1L to CutPicture()))
    }
    private val text get() = document.cuts[0].context
    private lateinit var connect: () -> InputConnection
    private lateinit var keyboard: InputConnection

    @Before
    fun show() {
        rule.setContent {
            // 기기의 키보드가 끼어들어 조합을 끝내지 않게 입력 연결을 가로챈다.
            InterceptPlatformTextInput({ request, _ ->
                connect = { request.createInputConnection(EditorInfo()) }
                awaitCancellation()
            }) {
                EditableText(
                    document.cuts[0].context,
                    { value, joined -> document.type(1, CutField.Context, value, joined) },
                    Modifier.testTag("메모"),
                    TextStyle.Default,
                )
            }
        }
        rule.onNodeWithTag("메모").performClick()
        reconnect()
        type { setSelection(1, 1) }
    }

    /** 앱이 글자를 바꾸면 키보드는 입력 연결을 새로 받는다. */
    private fun reconnect() = rule.runOnIdle { keyboard = connect() }

    private fun type(block: InputConnection.() -> Unit) {
        rule.runOnIdle { keyboard.block() }
        rule.waitForIdle()
    }

    private fun compose(vararg steps: String) = steps.forEach { step ->
        clock += 3000
        type { setComposingText(step, 1) }
    }

    private fun shown(expected: String) {
        rule.onNodeWithTag("메모").assertTextEquals(expected)
        assertEquals(expected, rule.runOnIdle { text })
    }

    @Test
    fun undoWhileComposingRemovesTheWholeSyllable() {
        compose("ㅎ", "하", "한")
        shown("앞한")
        rule.runOnIdle { document.undo() }
        shown("앞")
        assertFalse(rule.runOnIdle { document.canUndo })

        reconnect()
        compose("ㄱ", "그", "글")
        type { finishComposingText() }
        shown("앞글")
    }

    @Test
    fun redoBringsTheSyllableBackAndTypingGoesOnAfterIt() {
        compose("ㅎ", "하", "한")
        rule.runOnIdle { document.undo() }
        rule.waitForIdle()
        rule.runOnIdle { document.redo() }
        shown("앞한")
        reconnect()
        compose("ㄱ", "그", "글")
        shown("앞한글")
        rule.runOnIdle { document.undo() }
        shown("앞한")
    }

    @Test
    fun nextSyllableIsItsOwnStepAfterAPause() {
        compose("ㅎ", "하", "한")
        type { commitText("한", 1) }
        compose("ㄱ", "그", "글")
        shown("앞한글")
        rule.runOnIdle { document.undo() }
        shown("앞한")
        rule.runOnIdle { document.undo() }
        shown("앞")
    }
}
