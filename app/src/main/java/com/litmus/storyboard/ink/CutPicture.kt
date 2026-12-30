package com.litmus.storyboard.ink

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 그림칸에 남긴 자국. [id]가 클수록 나중에 그린 것이다. */
class Drawn<out M>(val id: Long, val mark: M)

/** 컷 하나의 자국과 이미지. 실행 취소 기록은 스토리보드 전체가 함께 쓰는 BoardDocument에 있다. */
class CutPicture<M, I>(marks: List<Drawn<M>> = emptyList(), images: List<I> = emptyList()) {
    var marks by mutableStateOf(marks)
        private set

    /** 지금 보이는 이미지. 끄는 동안에는 아직 기록하지 않은 모습이다. */
    var images by mutableStateOf(images)
        private set

    /** 마지막으로 기록한 이미지 */
    var recorded = images
        private set

    fun add(added: List<Drawn<M>>) {
        marks = marks + added
    }

    fun remove(removed: List<Drawn<M>>) {
        marks = marks - removed.toSet()
    }

    /** 화면에만 반영한다. */
    fun showImages(images: List<I>) {
        this.images = images
    }

    /** 달라진 것이 있어 기록했으면 true */
    fun recordImages(): Boolean {
        if (images == recorded) return false
        recorded = images
        return true
    }

    fun restoreImages(images: List<I>) {
        this.images = images
        recorded = images
    }
}
