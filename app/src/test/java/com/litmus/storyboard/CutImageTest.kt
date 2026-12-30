package com.litmus.storyboard

import com.litmus.storyboard.ui.Crop
import com.litmus.storyboard.ui.CropGrip
import com.litmus.storyboard.ui.CutImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CutImageTest {
    private fun place(width: Int, height: Int, order: Int = 0, alone: Boolean = true) =
        CutImage.placed(1, "a.jpg", width, height, order, alone)

    @Test
    fun singleImageFitsInsideTheCellAndIsCentered() {
        assertEquals(CutImage(1, "a.jpg", 425f, 0f, 750f, 1000f), place(3000, 4000))
        assertEquals(CutImage(1, "a.jpg", 0f, 100f, 1600f, 800f), place(200, 100))
    }

    @Test
    fun severalImagesDoNotHideEachOther() {
        val images = List(15) { place(4000, 3000, order = it, alone = false) }
        assertEquals(15, images.map { it.x to it.y }.distinct().size)
        assertTrue(images.all { it.width < 1600f })
    }

    @Test
    fun scalingKeepsTheAspectRatioAndTheAnchor() {
        val scaled = CutImage(1, "a.jpg", 100f, 100f, 400f, 200f).scaledAround(100f, 100f, 2f)
        assertEquals(CutImage(1, "a.jpg", 100f, 100f, 800f, 400f), scaled)
        val tiny = scaled.scaledAround(100f, 100f, 0.0001f)
        assertEquals(80f, tiny.width, 0.01f)
        assertEquals(40f, tiny.height, 0.01f)
    }

    @Test
    fun partOfTheImageAlwaysStaysInTheCell() {
        val image = CutImage(1, "a.jpg", 100f, 100f, 400f, 200f)
        assertEquals(-300f, image.movedBy(-9999f, 0f).x, 0f)
        assertEquals(1500f, image.movedBy(9999f, 0f).x, 0f)
        assertEquals(900f, image.movedBy(0f, 9999f).y, 0f)
    }

    @Test
    fun replacingKeepsTheCenterAndFitsTheOldArea() {
        val replaced = CutImage(1, "a.jpg", 100f, 100f, 400f, 200f).replacedBy("b.png", 100, 100)
        assertEquals(CutImage(1, "b.png", 200f, 100f, 200f, 200f), replaced)
    }

    @Test
    fun croppingKeepsTheRestInPlaceAndCanBeUndone() {
        val image = CutImage(1, "a.jpg", 100f, 100f, 800f, 400f)
        val cropped = image.croppedTo(Crop(0.25f, 0.5f, 0.75f, 1f))
        assertEquals(CutImage(1, "a.jpg", 300f, 300f, 400f, 200f, Crop(0.25f, 0.5f, 0.75f, 1f)), cropped)
        assertEquals(image, cropped.croppedTo(Crop.Full))
    }

    @Test
    fun scalingKeepsTheCropAndItsRatio() {
        val crop = Crop(0f, 0f, 0.5f, 1f)
        val scaled = CutImage(1, "a.jpg", 0f, 0f, 400f, 200f, crop).scaledAround(0f, 0f, 1.5f)
        assertEquals(CutImage(1, "a.jpg", 0f, 0f, 600f, 300f, crop), scaled)
        // 잘라서 아주 작아진 이미지도 잡는 순간 커지지 않는다.
        assertEquals(40f, CutImage(1, "a.jpg", 0f, 0f, 40f, 20f, crop).scaledAround(0f, 0f, 1f).width, 0f)
    }

    @Test
    fun replacingAnImageClearsItsCrop() {
        val image = CutImage(1, "a.jpg", 0f, 0f, 400f, 200f, Crop(0f, 0f, 0.5f, 0.5f))
        assertEquals(Crop.Full, image.replacedBy("b.png", 100, 100).crop)
    }

    @Test
    fun cropFrameStaysInsideTheImageAndDoesNotCollapse() {
        val crop = Crop(0.2f, 0.2f, 0.6f, 0.6f)
        assertEquals(Crop(0f, 0.2f, 0.6f, 0.6f), crop.dragged(CropGrip(left = true), -5f, 5f))
        val small = crop.dragged(CropGrip(right = true, bottom = true), -5f, -5f)
        assertEquals(0.25f, small.right, 0.0001f)
        assertEquals(0.25f, small.bottom, 0.0001f)
        val moved = crop.dragged(CropGrip.Whole, 5f, -5f)
        assertEquals(1f, moved.right, 0.0001f)
        assertEquals(0f, moved.top, 0.0001f)
        assertEquals(0.4f, moved.width, 0.0001f)
    }
}
