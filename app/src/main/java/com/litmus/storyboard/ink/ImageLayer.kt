package com.litmus.storyboard.ink

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.litmus.storyboard.data.ImageFiles
import com.litmus.storyboard.ui.CELL_WIDTH
import com.litmus.storyboard.ui.Crop
import com.litmus.storyboard.ui.CutImage
import kotlin.math.max
import kotlin.math.roundToInt

/** 컷에 넣은 이미지들. 펜 선 아래에 겹침 순서대로 그린다. */
@Composable
fun ImageLayer(images: List<CutImage>, files: ImageFiles, modifier: Modifier = Modifier) {
    var width by remember { mutableIntStateOf(0) }
    Box(modifier.onSizeChanged { width = it.width }.clipToBounds()) {
        if (width == 0) return@Box
        val scale = width / CELL_WIDTH
        images.forEach { image ->
            key(image.id) {
                val bitmap by rememberBitmap(files, image.file, max(image.fullWidth, image.fullHeight) * scale)
                Spacer(
                    Modifier.fillMaxSize().drawBehind {
                        val full = Rect(
                            Offset(image.fullX, image.fullY) * scale,
                            Size(image.fullWidth, image.fullHeight) * scale,
                        )
                        if (image.crop == Crop.Full) {
                            drawBitmap(bitmap, full)
                        } else {
                            clipRect(
                                image.x * scale,
                                image.y * scale,
                                (image.x + image.width) * scale,
                                (image.y + image.height) * scale,
                            ) { drawBitmap(bitmap, full) }
                        }
                    },
                )
            }
        }
    }
}

/** 긴 변이 화면에서 [pixels]로 보일 때 알맞은 크기를 읽는다. 읽는 동안에는 이미 읽어 둔 다른 크기를 보여 준다. */
@Composable
fun rememberBitmap(files: ImageFiles, file: String, pixels: Float): State<Bitmap?> {
    val side = ImageFiles.sideFor(pixels)
    return produceState(files.cached(file, side), file, side) {
        files.cached(file, side)?.let { value = it }
        files.load(file, side)?.let { value = it }
    }
}

fun DrawScope.drawBitmap(bitmap: Bitmap?, to: Rect) {
    if (bitmap == null) return
    drawImage(
        bitmap.asImageBitmap(),
        dstOffset = IntOffset(to.left.roundToInt(), to.top.roundToInt()),
        dstSize = IntSize(to.width.roundToInt().coerceAtLeast(1), to.height.roundToInt().coerceAtLeast(1)),
        filterQuality = FilterQuality.Medium,
    )
}
