package com.litmus.storyboard

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.litmus.storyboard.data.Documents
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class DocumentsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "documents-test")
    private val target = File(folder, "a.storyboard")
    private val documents = Documents(context)

    @Before
    @After
    fun clear() {
        folder.deleteRecursively()
        folder.mkdirs()
    }

    private fun temporaryFiles() =
        context.cacheDir.list().orEmpty().filter { it.startsWith("export") || it.startsWith("import") }

    private fun write(file: File, text: String) =
        runBlocking { documents.write(Uri.fromFile(file)) { it.write(text.toByteArray()) } }

    @Test
    fun shorterContentLeavesNothingBehind() {
        write(target, "처음에는 긴 내용이었다".repeat(1000))
        write(target, "짧다")
        assertEquals("짧다", target.readText())
        assertEquals("짧다", runBlocking { documents.read(Uri.fromFile(target)) { it.readText() } })
        assertEquals(emptyList<String>(), temporaryFiles())
    }

    @Test
    fun failureWhileMakingTheContentKeepsTheOldFile() {
        write(target, "원래 내용")
        assertThrows(IOException::class.java) {
            runBlocking {
                documents.write(Uri.fromFile(target)) {
                    it.write(ByteArray(100_000))
                    throw IOException("만들다 실패")
                }
            }
        }
        assertEquals("원래 내용", target.readText())
        assertEquals(emptyList<String>(), temporaryFiles())
    }

    @Test
    fun unwritablePlaceIsReported() {
        assertThrows(IOException::class.java) { write(File(folder, "없는 폴더/a.storyboard"), "내용") }
        assertEquals(emptyList<String>(), temporaryFiles())
    }
}
