package com.litmus.storyboard.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.litmus.storyboard.data.ImageFiles
import com.litmus.storyboard.ink.drawBitmap
import com.litmus.storyboard.ink.rememberBitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 원본 전체를 보여 주고 손가락으로 남길 영역을 정하는 화면. */
@Composable
fun CropLayer(image: CutImage, crop: Crop, files: ImageFiles, onCrop: (Crop) -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        // 이미지 가장자리의 손잡이도 온전히 잡을 수 있게 둘레를 비운다.
        val margin = with(LocalDensity.current) { GripRadius.toPx() }
        val room = Size(constraints.maxWidth - margin * 2, constraints.maxHeight - margin * 2)
        val fit = min(room.width / image.fullWidth, room.height / image.fullHeight).coerceAtLeast(0f)
        val size = Size(image.fullWidth, image.fullHeight) * fit
        val picture = Rect(
            Offset((constraints.maxWidth - size.width) / 2, (constraints.maxHeight - size.height) / 2),
            size,
        )
        val bitmap by rememberBitmap(files, image.file, max(size.width, size.height))
        val state by rememberUpdatedState(CropState(crop, picture, onCrop))
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = "자를 영역" }
                .pointerInput(Unit) { detectCropGestures { state } },
        ) {
            val frame = state.frame
            drawBitmap(bitmap, picture)
            clipRect(frame.left, frame.top, frame.right, frame.bottom, ClipOp.Difference) {
                // 이미지는 정수 픽셀에 맞춰 그려지므로 가장자리가 비지 않게 1픽셀 넓힌다.
                val veil = picture.inflate(1f)
                drawRect(Paper, veil.topLeft, veil.size, alpha = 0.7f)
            }
            drawFrame(frame)
            (frame.corners() + frame.edgeCenters()).forEach { handle(it) }
        }
    }
}

private fun Rect.edgeCenters() = listOf(topCenter, centerRight, bottomCenter, centerLeft)

private class CropState(val crop: Crop, val picture: Rect, val onCrop: (Crop) -> Unit) {
    val frame = Rect(
        picture.left + crop.left * picture.width,
        picture.top + crop.top * picture.height,
        picture.left + crop.right * picture.width,
        picture.top + crop.bottom * picture.height,
    )
}

private suspend fun PointerInputScope.detectCropGestures(state: () -> CropState) = awaitEachGesture {
    val down = awaitFirstDown()
    val start = state()
    if (!down.isFinger() || start.picture.isEmpty) return@awaitEachGesture
    val grip = start.frame.gripAt(down.position, GripRadius.toPx()) ?: return@awaitEachGesture
    down.consume()
    while (true) {
        val event = awaitPointerEvent()
        if (event.isCanceled()) return@awaitEachGesture
        val change = event.changes.find { it.id == down.id } ?: return@awaitEachGesture
        if (!change.pressed) return@awaitEachGesture
        val moved = change.position - down.position
        state().onCrop(start.crop.dragged(grip, moved.x / start.picture.width, moved.y / start.picture.height))
        event.changes.forEach { it.consume() }
    }
}

/** 변에서 [reach] 안을 잡으면 그 변을, 두 변이 만나는 곳을 잡으면 모서리를, 안쪽을 잡으면 틀 전체를 움직인다. */
private fun Rect.gripAt(p: Offset, reach: Float): CropGrip? {
    if (p !in inflate(reach)) return null
    // 틀이 작아도 안쪽을 잡아 옮길 수 있게 안쪽에서는 손잡이를 좁힌다.
    fun near(edge: Float, at: Float, inside: Boolean, length: Float) =
        abs(at - edge) <= if (inside) min(reach, length / 3) else reach
    val grip = CropGrip(
        left = near(left, p.x, p.x > left, width),
        top = near(top, p.y, p.y > top, height),
        right = near(right, p.x, p.x < right, width),
        bottom = near(bottom, p.y, p.y < bottom, height),
    )
    return if (grip == CropGrip()) CropGrip.Whole else grip
}
