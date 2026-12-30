package com.litmus.storyboard.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

class ImportedImage(val file: String, val width: Int, val height: Int)

/** 넣은 이미지의 사본을 앱 내부에 보관하고, 화면에 맞춘 축소본을 읽어 준다. */
class ImageFiles(private val directory: File, private val resolver: ContentResolver) {
    private val loader = Dispatchers.IO.limitedParallelism(2)
    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** 원본이 지워져도 남도록 복사한다. 회전 정보는 디코더가 픽셀에 반영한다. 읽지 못하면 null. */
    fun import(uri: Uri): ImportedImage? {
        var target: File? = null
        return try {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.fitWithin(info, MAX_SIDE)
            }
            val png = bitmap.hasAlpha()
            val file = create(if (png) "png" else "jpg")
            target = file
            file.outputStream().use {
                val format = if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                check(bitmap.compress(format, 92, it)) { "이미지를 저장하지 못했습니다" }
            }
            ImportedImage(file.name, bitmap.width, bitmap.height).also { bitmap.recycle() }
        } catch (e: Exception) {
            discard(target, e)
        } catch (e: OutOfMemoryError) {
            discard(target, e)
        }
    }

    fun file(name: String) = File(directory, name)

    /** 겹치지 않는 이름의 새 파일 */
    fun create(extension: String): File {
        directory.mkdirs()
        return file("${UUID.randomUUID()}.$extension")
    }

    /** 화면이 아닌 비트맵에 그릴 때 쓴다. 긴 변을 [side] 이하로 줄여 읽고, 읽지 못하면 null. */
    fun decode(name: String, side: Int): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file(name))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.fitWithin(info, side)
        }
    }.onFailure { Log.e("ImageFiles", "$name 을(를) 읽지 못했습니다", it) }.getOrNull()

    private fun discard(target: File?, cause: Throwable): ImportedImage? {
        Log.w("ImageFiles", "이미지를 읽지 못했습니다", cause)
        target?.delete()
        return null
    }

    /** 데이터베이스가 [used]만 쓰고 있을 때 나머지 파일을 지운다. */
    fun deleteUnused(used: Collection<String>) {
        val keep = used.toSet()
        directory.listFiles().orEmpty().forEach { if (it.name !in keep) it.delete() }
    }

    /** 이미 읽어 둔 것 중 [side]에 가장 알맞은 축소본. */
    fun cached(file: String, side: Int): Bitmap? =
        cache[key(file, side)] ?: SIDES.reversed().firstNotNullOfOrNull { cache[key(file, it)] }

    /** 긴 변이 [side]인 축소본. */
    suspend fun load(file: String, side: Int): Bitmap? {
        cache[key(file, side)]?.let { return it }
        return withContext(loader) {
            cache[key(file, side)] ?: runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file(file))) { decoder, info, _ ->
                    decoder.fitWithin(info, side)
                }
            }.onFailure { Log.e("ImageFiles", "$file 을(를) 읽지 못했습니다", it) }
                .getOrNull()
                ?.also { cache.put(key(file, side), it) }
        }
    }

    private fun key(file: String, side: Int) = "$side/$file"

    private fun ImageDecoder.fitWithin(info: ImageDecoder.ImageInfo, side: Int) {
        val longSide = max(info.size.width, info.size.height)
        if (longSide <= side) return
        val f = side.toFloat() / longSide
        setTargetSize(
            (info.size.width * f).roundToInt().coerceAtLeast(1),
            (info.size.height * f).roundToInt().coerceAtLeast(1),
        )
    }

    companion object {
        private const val MAX_SIDE = 3200
        private const val CACHE_BYTES = 128 * 1024 * 1024
        private val SIDES = listOf(256, 512, 1024, 2048, MAX_SIDE)

        /** 화면에서 긴 변이 [pixels]로 보일 때 읽을 크기. 단계로 나눠 확대 중에 계속 다시 읽지 않게 한다. */
        fun sideFor(pixels: Float): Int = SIDES.firstOrNull { it >= pixels } ?: MAX_SIDE
    }
}
