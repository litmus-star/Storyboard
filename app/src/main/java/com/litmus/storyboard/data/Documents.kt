package com.litmus.storyboard.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream

/** 사용자가 시스템 파일 선택기에서 고른 문서를 읽고 쓴다. 저장소 권한이 필요 없다. */
class Documents(private val context: Context) {
    private val resolver = context.contentResolver

    /**
     * [produce]가 쓴 내용으로 문서를 바꾼다. 앱 안의 임시 파일에 완성한 다음 옮기므로,
     * 만드는 중에 실패하면 원래 문서는 그대로다. 옮긴 뒤 다시 읽어 똑같은지 확인한다.
     */
    suspend fun <T> write(uri: Uri, produce: suspend (OutputStream) -> T): T = withContext(Dispatchers.IO) {
        // 방금 만든 빈 문서라면 실패했을 때 남기지 않는다.
        val created = size(uri) == 0L
        val temp = File.createTempFile("export", null, context.cacheDir)
        try {
            val result = temp.outputStream().buffered().use { produce(it) }
            ensureActive()
            val out = resolver.openOutputStream(uri, "wt") ?: throw IOException("$uri 을(를) 열 수 없습니다")
            out.use { temp.inputStream().use { source -> source.copyTo(it) } }
            verify(uri, temp)
            result
        } catch (e: Throwable) {
            if (created) runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        } finally {
            temp.delete()
        }
    }

    private fun verify(uri: Uri, expected: File) {
        val written = try {
            resolver.openInputStream(uri)?.use(::fingerprint)
        } catch (e: IOException) {
            // 쓰기만 허용하는 저장소일 수 있다. 쓰는 동안 오류가 없었으므로 그대로 받아들인다.
            Log.w("Documents", "저장한 문서를 다시 읽지 못했습니다", e)
            null
        }
        if (written != null && written != expected.inputStream().use(::fingerprint)) {
            throw IOException("저장한 내용이 원본과 다릅니다")
        }
    }

    private fun fingerprint(input: InputStream): Pair<Long, Long> {
        val checked = CheckedInputStream(input, CRC32())
        val buffer = ByteArray(64 * 1024)
        var length = 0L
        while (true) {
            val n = checked.read(buffer)
            if (n < 0) return length to checked.checksum.value
            length += n
        }
    }

    /** 문서를 임시 파일로 복사해 [use]에 넘긴다. */
    suspend fun <T> read(uri: Uri, use: suspend (File) -> T): T = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("import", null, context.cacheDir)
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("$uri 을(를) 열 수 없습니다")
            input.use { source -> temp.outputStream().use { source.copyAtMost(MAX_DOCUMENT, it) } }
            use(temp)
        } finally {
            temp.delete()
        }
    }

    fun name(uri: Uri): String? = column(uri, OpenableColumns.DISPLAY_NAME) { getString(it) }

    private fun size(uri: Uri): Long? = column(uri, OpenableColumns.SIZE) { getLong(it) }

    private fun <T> column(uri: Uri, name: String, read: android.database.Cursor.(Int) -> T): T? = runCatching {
        resolver.query(uri, arrayOf(name), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.read(0) else null
        }
    }.getOrNull()

    /** 앱을 다시 켠 뒤에도 이 문서에 저장할 수 있게 한다. 허용하지 않는 저장소면 false. */
    fun keepAccess(uri: Uri): Boolean = runCatching { resolver.takePersistableUriPermission(uri, ACCESS) }.isSuccess

    fun dropAccess(uri: Uri) {
        runCatching { resolver.releasePersistableUriPermission(uri, ACCESS) }
    }

    fun canWrite(uri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission } && size(uri) != null

    private companion object {
        const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        const val MAX_DOCUMENT = 2L * 1024 * 1024 * 1024
    }
}

/** 제목으로 파일 이름을 만든다. 파일 이름에 쓸 수 없는 문자는 바꾼다. */
fun fileNameFor(title: String, extension: String): String {
    val name = title
        .map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '_' else it }
        .joinToString("")
        .trim(' ', '.')
        .take(80)
        .trim()
    return "${name.ifEmpty { "스토리보드" }}.$extension"
}
