package com.litmus.storyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.litmus.storyboard.ink.CutPicture
import com.litmus.storyboard.ink.Drawn
import com.litmus.storyboard.ui.CutState

/** 이어서 친 글자로 보는 간격 */
private const val TYPING_PAUSE_MS = 2_000L

/** 글자를 적는 칸 */
enum class CutField { Context, Audio, Time }

/** 데이터베이스에도 똑같이 반영해야 할 변화. 나중에 다른 스레드에서 기록하므로 그때의 값을 담아 둔다. */
sealed interface Change<out M, out I> {
    class Title(val title: String) : Change<Nothing, Nothing>

    class Texts(val cuts: List<CutText>) : Change<Nothing, Nothing>

    class Picture<M, I>(
        val cutId: Long,
        val removed: List<Drawn<M>> = emptyList(),
        val added: List<Drawn<M>> = emptyList(),
        /** null이면 이미지는 그대로다. */
        val images: List<I>? = null,
    ) : Change<M, I>

    /** 컷이 생기거나 없어지거나 순서가 바뀌었다. */
    class Cuts<M, I>(val removed: List<Long>, val added: List<CutContent<M, I>>, val order: List<Long>) : Change<M, I>
}

class CutText(val id: Long, val context: String, val audio: String, val time: String)

class CutContent<M, I>(val text: CutText, val marks: List<Drawn<M>>, val images: List<I>)

/** 되돌리거나 다시 한 일. [cutId]는 달라진 컷이고, 제목이거나 그 컷이 없어졌으면 null이다. */
class Reverted<M, I>(val change: Change<M, I>, val cutId: Long?)

/**
 * 열어 둔 스토리보드의 내용과 편집 기록. 목록과 그리기 화면이 기록 하나를 함께 쓴다.
 * 목록에서는 시간순으로, 그리기 화면에서는 그 컷의 그림만 골라 되돌린다. 한 컷의 그림은 다른 편집과
 * 겹치지 않으므로 골라 되돌려도 나머지 기록과 어긋나지 않는다. 기록은 앱이 켜져 있는 동안만 남는다.
 */
class BoardDocument<M, I>(private val now: () -> Long = System::currentTimeMillis) {
    private sealed interface Step<M, I>
    private class SetTitle<M, I>(val before: String, val after: String) : Step<M, I>
    private class SetTexts<M, I>(val field: CutField, val before: Map<Long, String>, val after: Map<Long, String>) :
        Step<M, I>
    private class AddMarks<M, I>(val cutId: Long, val marks: List<Drawn<M>>) : Step<M, I>
    private class SetImages<M, I>(val cutId: Long, val before: List<I>, val after: List<I>) : Step<M, I>
    private class SetCuts<M, I>(val before: List<Long>, val after: List<Long>) : Step<M, I>

    /** 지금 글자를 치고 있는 칸. [cutId]가 null이면 제목이다. */
    private class Typing(val cutId: Long?, val field: CutField?, val at: Long)

    var title by mutableStateOf("")
        private set
    val cuts = mutableStateListOf<CutState>()

    /** 삭제한 컷도 실행 취소로 되살릴 수 있게 지우지 않는다. */
    private val pictures = mutableStateMapOf<Long, CutPicture<M, I>>()
    private val known = HashMap<Long, CutState>()

    private var done by mutableStateOf(emptyList<Step<M, I>>())
    private var undone by mutableStateOf(emptyList<Step<M, I>>())
    private var typing: Typing? = null

    val canUndo get() = done.isNotEmpty()
    val canRedo get() = undone.isNotEmpty()
    fun canUndo(cutId: Long) = done.any { it.isPictureOf(cutId) }
    fun canRedo(cutId: Long) = undone.any { it.isPictureOf(cutId) }

    fun picture(cutId: Long): CutPicture<M, I>? = pictures[cutId]

    fun load(title: String, cuts: List<CutState>, pictures: Map<Long, CutPicture<M, I>>) {
        this.title = title
        this.cuts.clear()
        this.cuts.addAll(cuts)
        this.pictures.clear()
        this.pictures.putAll(pictures)
        known.clear()
        cuts.associateByTo(known) { it.id }
        done = emptyList()
        undone = emptyList()
        typing = null
    }

    /** [joined]이면 앞에 친 글자에 이어진다. 조합 중인 글자를 가운데에서 나누지 않는 데 쓴다. */
    fun typeTitle(value: String, joined: Boolean = false): Change<M, I>? {
        if (value == title) return null
        val before = continued(null, null, joined, { it as? SetTitle })?.before ?: title
        title = value
        // 쳤다가 도로 지웠으면 되돌릴 것이 없다.
        if (before != value) {
            record(SetTitle(before, value))
            typing = Typing(null, null, now())
        }
        return Change.Title(value)
    }

    fun type(cutId: Long, field: CutField, value: String, joined: Boolean = false): Change<M, I>? {
        val cut = known[cutId] ?: return null
        if (cut[field] == value) return null
        val before = continued(cutId, field, joined, { it as? SetTexts })?.before ?: mapOf(cutId to cut[field])
        cut[field] = value
        if (before[cutId] != value) {
            record(SetTexts(field, before, mapOf(cutId to value)))
            typing = Typing(cutId, field, now())
        }
        return Change.Texts(listOf(cut.text()))
    }

    /** 이어서 치는 중이면 그 단계를 기록에서 꺼내 돌려준다. */
    private fun <S : Step<M, I>> continued(cutId: Long?, field: CutField?, joined: Boolean, cast: (Step<M, I>) -> S?): S? {
        val last = typing ?: return null
        if (last.cutId != cutId || last.field != field) return null
        if (!joined && now() - last.at > TYPING_PAUSE_MS) return null
        return done.lastOrNull()?.let(cast)?.also {
            done = done.dropLast(1)
            typing = null
        }
    }

    fun setTimes(ids: Set<Long>, time: String): Change<M, I>? {
        val changed = cuts.filter { it.id in ids && it.time != time }
        if (changed.isEmpty()) return null
        record(SetTexts(CutField.Time, changed.associate { it.id to it.time }, changed.associate { it.id to time }))
        return setTexts(CutField.Time, changed.associate { it.id to time })
    }

    /** [added] 전체가 실행 취소 한 단계다. */
    fun addMarks(cutId: Long, added: List<Drawn<M>>): Change<M, I>? {
        val picture = pictures[cutId] ?: return null
        if (added.isEmpty()) return null
        picture.add(added)
        record(AddMarks(cutId, added))
        return Change.Picture(cutId, added = added)
    }

    /** 화면에만 반영한다. [recordImages]를 부르면 그때까지의 변화가 한 단계가 된다. */
    fun showImages(cutId: Long, images: List<I>) {
        pictures[cutId]?.showImages(images)
    }

    /** 달라진 것이 없으면 null */
    fun recordImages(cutId: Long): Change<M, I>? {
        val picture = pictures[cutId] ?: return null
        val before = picture.recorded
        if (!picture.recordImages()) return null
        record(SetImages(cutId, before, picture.images))
        return Change.Picture(cutId, images = picture.images)
    }

    /** [content]의 컷들을 [index]번째 자리에 넣는다. */
    fun insert(index: Int, content: List<Pair<CutState, CutPicture<M, I>>>): Change<M, I>? {
        if (content.isEmpty()) return null
        content.forEach { (cut, picture) ->
            known[cut.id] = cut
            pictures[cut.id] = picture
        }
        val before = order()
        return changeOrder(before, before.toMutableList().apply { addAll(index, content.map { it.first.id }) })
    }

    fun delete(ids: Set<Long>): Change<M, I>? {
        val before = order()
        return changeOrder(before, before.filter { it !in ids })
    }

    fun reorder(order: List<Long>): Change<M, I>? {
        val before = order()
        // 옮기는 사이에 컷이 달라졌다면 순서를 믿을 수 없다.
        if (order.size != before.size || order.toSet() != before.toSet()) return null
        return changeOrder(before, order)
    }

    private fun changeOrder(before: List<Long>, after: List<Long>): Change<M, I>? {
        if (before == after) return null
        record(SetCuts(before, after))
        return setOrder(after)
    }

    fun undo(): Reverted<M, I>? = undo { true }

    /** 컷 [cutId]의 그림에서 마지막에 한 일만 되돌린다. */
    fun undo(cutId: Long): Reverted<M, I>? = undo { it.isPictureOf(cutId) }

    fun redo(): Reverted<M, I>? = redo { true }

    fun redo(cutId: Long): Reverted<M, I>? = redo { it.isPictureOf(cutId) }

    private fun undo(which: (Step<M, I>) -> Boolean): Reverted<M, I>? {
        recordShownImages()
        typing = null
        val index = done.indexOfLast(which)
        if (index < 0) return null
        val step = done[index]
        done = done.filterIndexed { i, _ -> i != index }
        undone = undone + step
        return when (step) {
            is SetTitle -> retitle(step.before)
            is SetTexts -> Reverted(setTexts(step.field, step.before), firstOf(step.before.keys))
            is AddMarks -> {
                pictures.getValue(step.cutId).remove(step.marks)
                Reverted(Change.Picture(step.cutId, removed = step.marks), step.cutId)
            }
            is SetImages -> restoreImages(step.cutId, step.before)
            is SetCuts -> rearrange(from = step.after, to = step.before)
        }
    }

    private fun redo(which: (Step<M, I>) -> Boolean): Reverted<M, I>? {
        // 새 편집이 생겼으므로 다시 실행할 것은 없지만 그 편집은 데이터베이스에 남겨야 한다.
        recordShownImages()?.let { return Reverted(it, null) }
        typing = null
        val index = undone.indexOfLast(which)
        if (index < 0) return null
        val step = undone[index]
        undone = undone.filterIndexed { i, _ -> i != index }
        done = done + step
        return when (step) {
            is SetTitle -> retitle(step.after)
            is SetTexts -> Reverted(setTexts(step.field, step.after), firstOf(step.after.keys))
            is AddMarks -> {
                pictures.getValue(step.cutId).add(step.marks)
                Reverted(Change.Picture(step.cutId, added = step.marks), step.cutId)
            }
            is SetImages -> restoreImages(step.cutId, step.after)
            is SetCuts -> rearrange(from = step.before, to = step.after)
        }
    }

    /** 끄는 중이던 이미지가 있으면 한 단계로 남기고 나서 되돌린다. 데이터베이스는 되돌린 결과만 받으면 된다. */
    private fun recordShownImages(): Change<M, I>? = cuts.firstNotNullOfOrNull { recordImages(it.id) }

    private fun retitle(value: String): Reverted<M, I> {
        title = value
        return Reverted(Change.Title(value), null)
    }

    private fun restoreImages(cutId: Long, images: List<I>): Reverted<M, I> {
        pictures.getValue(cutId).restoreImages(images)
        return Reverted(Change.Picture(cutId, images = images), cutId)
    }

    private fun rearrange(from: List<Long>, to: List<Long>): Reverted<M, I> {
        val change = setOrder(to)
        val appeared = to.firstOrNull { it !in from }
        val removed = from.size > to.size
        return Reverted(change, appeared ?: if (removed) null else to.moved(from))
    }

    /** 순서만 바뀌었을 때 옮겨진 컷 */
    private fun List<Long>.moved(from: List<Long>): Long? {
        val first = indices.firstOrNull { this[it] != from[it] } ?: return null
        // 위에서 내려간 것인지 아래에서 올라온 것인지는 그다음 컷들이 이어지는 쪽으로 안다.
        return if (getOrNull(first + 1) == from[first]) this[first] else from[first]
    }

    private fun firstOf(ids: Set<Long>) = cuts.firstOrNull { it.id in ids }?.id

    private fun setTexts(field: CutField, values: Map<Long, String>): Change<M, I> {
        val changed = values.mapNotNull { (id, value) -> known[id]?.also { it[field] = value } }
        return Change.Texts(changed.map { it.text() })
    }

    private fun setOrder(order: List<Long>): Change<M, I> {
        val before = order().toSet()
        val after = order.toSet()
        cuts.clear()
        cuts.addAll(order.map(known::getValue))
        val added = cuts.filter { it.id !in before }.map {
            val picture = pictures.getValue(it.id)
            CutContent(it.text(), picture.marks, picture.images)
        }
        return Change.Cuts(before.filter { it !in after }, added, order)
    }

    private fun order() = cuts.map { it.id }

    private fun record(step: Step<M, I>) {
        done = done + step
        undone = emptyList()
        typing = null
    }

    private fun Step<M, I>.isPictureOf(cutId: Long) =
        (this is AddMarks && this.cutId == cutId) || (this is SetImages && this.cutId == cutId)

    private fun CutState.text() = CutText(id, context, audio, time)

    private operator fun CutState.get(field: CutField) = when (field) {
        CutField.Context -> context
        CutField.Audio -> audio
        CutField.Time -> time
    }

    private operator fun CutState.set(field: CutField, value: String) = when (field) {
        CutField.Context -> context = value
        CutField.Audio -> audio = value
        CutField.Time -> time = value
    }
}
