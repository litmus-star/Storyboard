package com.litmus.storyboard

import android.app.Application
import com.litmus.storyboard.data.BoardStore
import com.litmus.storyboard.data.Documents
import com.litmus.storyboard.data.ImageFiles
import com.litmus.storyboard.data.StoryboardDatabase
import java.io.File

class StoryboardApp : Application() {
    val images by lazy { ImageFiles(File(filesDir, "images"), contentResolver) }
    val documents by lazy { Documents(this) }
    val store by lazy { BoardStore(StoryboardDatabase.open(this).boardDao(), images) }
}
