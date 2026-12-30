package com.litmus.storyboard.data

import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 스토리보드 하나의 전체 내용. [strokes]는 그린 순서, [images]는 겹침 순서다. */
class BoardContent(
    val board: BoardEntity,
    val cuts: List<CutEntity>,
    val strokes: List<StrokeEntity>,
    val images: List<ImageEntity>,
)

/** 사용자에게 그대로 보여 줄 수 있는 이유로 파일을 열지 못했다. */
class BoardFileException(message: String) : IOException(message)

/**
 * .storyboard 파일. ZIP 안에 다음을 담는다.
 * - board.json: 제목, 컷, 이미지 배치, 획의 굵기와 색
 * - strokes.bin: 획의 자료를 board.json에 나오는 순서대로 이어 붙인 것
 * - images/: 이미지 사본
 */
object BoardFile {
    const val EXTENSION = "storyboard"
    private const val FORMAT = "com.litmus.storyboard"
    private const val VERSION = 1
    private const val BOARD = "board.json"
    private const val STROKES = "strokes.bin"
    private const val IMAGES = "images/"

    private const val MB = 1024L * 1024
    private const val MAX_JSON = 64 * MB
    private const val MAX_STROKES = 128 * MB
    private const val MAX_IMAGE = 64 * MB
    private const val MAX_IMAGE_SIDE = 8192
    private const val MAX_CUTS = 10_000

    /** 앱에서도 읽을 수 없어 뺀 이미지의 수를 돌려준다. */
    fun write(content: BoardContent, files: ImageFiles, out: OutputStream): Int {
        val images = content.images.filter { files.file(it.file).isFile }
        val strokesOf = content.strokes.groupBy { it.cutId }
        val imagesOf = images.groupBy { it.cutId }
        val cuts = content.cuts.map { cut ->
            JSONObject()
                .put("context", cut.context)
                .put("audio", cut.audio)
                .put("time", cut.time)
                .put("images", JSONArray(imagesOf[cut.id].orEmpty().map(::imageToJson)))
                .put("marks", JSONArray(strokesOf[cut.id].orEmpty().map(::strokeToJson)))
        }
        val json = JSONObject()
            .put("format", FORMAT)
            .put("formatVersion", VERSION)
            .put("title", content.board.title)
            .put("team", content.board.team)
            .put("cuts", JSONArray(cuts))

        val zip = ZipOutputStream(out)
        zip.entry(BOARD) { write(json.toString().toByteArray()) }
        zip.entry(STROKES) {
            content.cuts.forEach { cut -> strokesOf[cut.id].orEmpty().forEach { write(it.inputs) } }
        }
        images.map { it.file }.distinct().forEach { name ->
            zip.entry(IMAGES + name) { files.file(name).inputStream().use { it.copyTo(this) } }
        }
        zip.finish()
        return content.images.size - images.size
    }

    /**
     * 파일 전체를 확인하고 새 id를 붙여 돌려준다. 이미지는 앱 안에 새 이름으로 복사한다.
     * 하나라도 맞지 않으면 복사한 것을 지우고 [BoardFileException]을 던진다.
     */
    fun read(source: File, files: ImageFiles): BoardContent {
        val copied = mutableMapOf<String, String>()
        try {
            return ZipFile(source).use { zip -> read(zip, files, copied) }
        } catch (e: Throwable) {
            copied.values.forEach { files.file(it).delete() }
            throw when (e) {
                is BoardFileException -> e
                is ZipException, is EOFException, is JSONException, is IllegalArgumentException ->
                    BoardFileException(if (isZip(source)) DAMAGED else NOT_A_BOARD).apply { initCause(e) }
                is OutOfMemoryError -> BoardFileException("파일이 너무 커서 열 수 없습니다.").apply { initCause(e) }
                else -> e
            }
        }
    }

    private fun read(zip: ZipFile, files: ImageFiles, copied: MutableMap<String, String>): BoardContent {
        // 경로를 조작한 항목이 있으면 이 앱에서 만든 파일이 아니다.
        zip.entries().asSequence().forEach { if (!isSafe(it.name)) throw BoardFileException(DAMAGED) }

        val entry = zip.getEntry(BOARD) ?: throw BoardFileException(NOT_A_BOARD)
        val json = JSONObject(String(zip.bytes(entry, MAX_JSON)))
        if (json.optString("format") != FORMAT) throw BoardFileException(NOT_A_BOARD)
        if (json.getInt("formatVersion") > VERSION) {
            throw BoardFileException("더 새로운 버전의 앱에서 만든 파일입니다. 앱을 업데이트한 다음 열어 주세요.")
        }
        val cutsJson = json.getJSONArray("cuts")
        require(cutsJson.length() <= MAX_CUTS)

        val board = BoardEntity(BoardStore.newId(), json.getString("title"), json.optString("team"))
        val cuts = mutableListOf<CutEntity>()
        val strokes = mutableListOf<StrokeEntity>()
        val images = mutableListOf<ImageEntity>()
        val data = zip.bytes(zip.required(STROKES), MAX_STROKES)
        var used = 0
        cutsJson.objects().forEachIndexed { position, cutJson ->
            val cut = CutEntity(
                BoardStore.newId(),
                board.id,
                position,
                cutJson.getString("context"),
                cutJson.getString("audio"),
                cutJson.getString("time"),
            )
            cuts += cut
            cutJson.getJSONArray("marks").objects().forEach {
                val length = it.getInt("bytes")
                require(length > 0 && length <= data.size - used)
                strokes += strokeFromJson(it, cut.id, data.copyOfRange(used, used + length))
                used += length
            }
            cutJson.getJSONArray("images").objects().forEachIndexed { order, it ->
                val name = it.getString("file")
                val file = copied[name] ?: copyImage(zip, name, files, copied)
                images += imageFromJson(it, cut.id, file, order)
            }
        }
        require(used == data.size)
        return BoardContent(board, cuts, strokes, images)
    }

    private fun strokeToJson(stroke: StrokeEntity) = JSONObject()
        .put("type", if (stroke.eraser) "eraser" else "pen")
        .put("size", stroke.size.toDouble())
        .put("color", stroke.color)
        .put("bytes", stroke.inputs.size)

    private fun strokeFromJson(json: JSONObject, cutId: Long, inputs: ByteArray): StrokeEntity {
        val type = json.getString("type")
        require(type == "pen" || type == "eraser")
        val size = json.float("size")
        require(size > 0)
        // 지우개 자국은 x와 y의 쌍이다.
        require(type == "pen" || inputs.size % (Float.SIZE_BYTES * 2) == 0)
        val stroke = StrokeEntity(0, cutId, json.getInt("color"), size, inputs, eraser = type == "eraser")
        // 읽을 수 없는 획이면 여기서 드러난다.
        runCatching { stroke.toMark() }.onFailure { throw BoardFileException(DAMAGED) }
        return stroke
    }

    private fun imageToJson(image: ImageEntity) = JSONObject()
        .put("file", image.file)
        .put("x", image.x.toDouble())
        .put("y", image.y.toDouble())
        .put("width", image.width.toDouble())
        .put("height", image.height.toDouble())
        .put("cropLeft", image.cropLeft.toDouble())
        .put("cropTop", image.cropTop.toDouble())
        .put("cropRight", image.cropRight.toDouble())
        .put("cropBottom", image.cropBottom.toDouble())

    private fun imageFromJson(json: JSONObject, cutId: Long, file: String, position: Int): ImageEntity {
        val image = ImageEntity(
            BoardStore.newId(),
            cutId,
            file,
            json.float("x"),
            json.float("y"),
            json.float("width"),
            json.float("height"),
            position,
            json.float("cropLeft"),
            json.float("cropTop"),
            json.float("cropRight"),
            json.float("cropBottom"),
        )
        require(image.width > 0 && image.height > 0)
        require(image.cropLeft >= 0 && image.cropLeft < image.cropRight && image.cropRight <= 1)
        require(image.cropTop >= 0 && image.cropTop < image.cropBottom && image.cropBottom <= 1)
        return image
    }

    private fun copyImage(
        zip: ZipFile,
        name: String,
        files: ImageFiles,
        copied: MutableMap<String, String>,
    ): String {
        val entry = zip.getEntry(IMAGES + name)
            ?: throw BoardFileException("파일에 들어 있어야 할 이미지가 없습니다.")
        val target = files.create(if (name.endsWith(".png", ignoreCase = true)) "png" else "jpg")
        copied[name] = target.name
        target.outputStream().use { zip.copy(entry, MAX_IMAGE, it) }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(target.path, bounds)
        require(bounds.outWidth in 1..MAX_IMAGE_SIDE && bounds.outHeight in 1..MAX_IMAGE_SIDE)
        return target.name
    }

    private fun ZipFile.required(name: String) = getEntry(name) ?: throw BoardFileException(DAMAGED)

    private fun ZipFile.bytes(entry: ZipEntry, limit: Long) =
        ByteArrayOutputStream().also { copy(entry, limit, it) }.toByteArray()

    /** 적힌 크기를 믿지 않고 실제로 나온 양을 센다. ZipFile은 CRC를 확인하지 않으므로 직접 비교한다. */
    private fun ZipFile.copy(entry: ZipEntry, limit: Long, out: OutputStream) {
        val crc = CRC32()
        CheckedInputStream(getInputStream(entry), crc).use { it.copyAtMost(limit, out) }
        if (crc.value != entry.crc) throw BoardFileException(DAMAGED)
    }

    private fun isSafe(name: String) =
        !name.startsWith("/") && '\\' !in name && name.split('/').none { it == ".." }

    private fun isZip(file: File) = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }

    private fun ZipOutputStream.entry(name: String, write: ZipOutputStream.() -> Unit) {
        putNextEntry(ZipEntry(name))
        write()
        closeEntry()
    }

    private fun JSONArray.objects() = (0 until length()).asSequence().map { getJSONObject(it) }

    private fun JSONObject.float(name: String): Float =
        getDouble(name).toFloat().also { require(it.isFinite()) }

    private const val NOT_A_BOARD = "스토리보드 파일이 아닙니다."
    private const val DAMAGED = "파일이 손상되어 열 수 없습니다."
}

/** [limit]바이트보다 길면 멈춘다. */
fun InputStream.copyAtMost(limit: Long, out: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = read(buffer)
        if (n < 0) return
        total += n
        if (total > limit) throw BoardFileException("파일이 너무 커서 열 수 없습니다.")
        out.write(buffer, 0, n)
    }
}
