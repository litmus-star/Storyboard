package com.litmus.storyboard.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

@Stable
class CutState(val id: Long, context: String = "", audio: String = "", time: String = "") {
    var context by mutableStateOf(context)
    var audio by mutableStateOf(audio)
    var time by mutableStateOf(time)
}
