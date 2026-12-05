package com.orbit.productivity.domain.usecase

import com.orbit.productivity.domain.model.BlockKind
import com.orbit.productivity.domain.model.InlineFormat
import com.orbit.productivity.domain.model.NoteBlock
import com.orbit.productivity.domain.model.NoteDocument
import com.orbit.productivity.domain.model.TextSelection
import java.util.TreeMap

/** Pure document operations. All positions are UTF-16 offsets, as in Android Editable. */
object NoteDocumentEditor {
    data class EditResult(
        val document: NoteDocument,
        val selection: TextSelection,
        val selectedImageId: String? = null
    )

    enum class FormatAction { BOLD, ITALIC, UNDERLINE }

    /** Overlaps combine flags; the last supplied non-null size wins. Empty styles are omitted. */
    fun normalize(block: NoteBlock): NoteBlock {
        if (block.kind == BlockKind.IMAGE) {
            return block.copy(text = "", formats = emptyList(), baseSizeSp = null, checked = false)
        }
        return block.copy(
            formats = runs(block.text, block.formats),
            checked = block.kind == BlockKind.CHECKLIST && block.checked
        )
    }

    /**
     * Replaces the selected range. A null typing style has left affinity at a caret and
     * inherits the first selected character for a range. An explicit empty style inserts
     * unformatted text. Newlines become native blocks rather than embedded text markers.
     */
    fun replace(
        document: NoteDocument,
        selection: TextSelection,
        text: String,
        typing: InlineFormat? = null
    ): EditResult {
        val target = target(document, selection)
        val block = target.block
        val (start, end) = bounds(block.text, target.selection)
        val inserted = text.replace("\r\n", "\n").replace('\r', '\n')
        val inherited = typing ?: affinity(block, start, end)
        val resultText = block.text.substring(0, start) + inserted + block.text.substring(end)
        val formats = ArrayList<InlineFormat>()
        formats += clipped(block.formats, 0, start)
        if (inserted.isNotEmpty() && inherited != null) {
            formats += inherited.copy(start = start, endExclusive = start + inserted.length)
        }
        formats += clipped(block.formats, end, block.text.length, start + inserted.length)
        val pieces = resultText.split('\n')
        val blocks = ArrayList<NoteBlock>(pieces.size)
        var offset = 0
        pieces.forEachIndexed { index, piece ->
            blocks += normalize(
                if (index == 0) block.copy(text = piece, formats = clipped(formats, offset, offset + piece.length))
                else NoteBlock(
                    kind = continuation(block.kind), text = piece, baseSizeSp = block.baseSizeSp,
                    formats = clipped(formats, offset, offset + piece.length)
                )
            )
            offset += piece.length + 1
        }
        val insertedLines = inserted.split('\n')
        val caretBlock = blocks[insertedLines.lastIndex]
        val caret = if (insertedLines.size == 1) start + inserted.length else insertedLines.last().length
        val changed = target.document.blocks.toMutableList().apply {
            removeAt(target.index)
            addAll(target.index, blocks)
        }
        return EditResult(ensure(target.document.copy(blocks = changed)), TextSelection(caretBlock.id, caret))
    }

    fun split(document: NoteDocument, selection: TextSelection): EditResult {
        val target = target(document, selection)
        val block = target.block
        if (block.text.isEmpty() && block.kind in listKinds) {
            val changed = target.document.blocks.toMutableList()
            changed[target.index] = block.copy(kind = BlockKind.PARAGRAPH, checked = false)
            return EditResult(ensure(target.document.copy(blocks = changed)), TextSelection(block.id))
        }
        return replace(target.document, target.selection, "\n")
    }

    fun backspace(document: NoteDocument, selection: TextSelection): EditResult {
        val target = target(document, selection)
        val block = target.block
        val (start, end) = bounds(block.text, target.selection)
        if (start != end) return replace(target.document, TextSelection(block.id, start, end), "")
        if (start > 0) {
            val previous = block.text.offsetByCodePoints(start, -1)
            return replace(target.document, TextSelection(block.id, previous, start), "")
        }
        if (target.index == 0) return EditResult(target.document, TextSelection(block.id))
        val before = target.document.blocks[target.index - 1]
        if (before.kind == BlockKind.IMAGE) {
            return EditResult(target.document, TextSelection(block.id), before.imageId)
        }
        val prefix = normalize(before)
        val rightFormats = ArrayList<InlineFormat>()
        if (effectiveSize(prefix) != effectiveSize(block) && block.text.isNotEmpty()) {
            rightFormats += InlineFormat(0, block.text.length, sizeSp = effectiveSize(block))
        }
        rightFormats += block.formats
        val joined = normalize(prefix.copy(
            text = prefix.text + block.text,
            formats = prefix.formats + rightFormats.map {
                it.copy(start = it.start + prefix.text.length, endExclusive = it.endExclusive + prefix.text.length)
            }
        ))
        val changed = target.document.blocks.toMutableList().apply {
            this[target.index - 1] = joined
            removeAt(target.index)
        }
        return EditResult(ensure(target.document.copy(blocks = changed)), TextSelection(joined.id, prefix.text.length))
    }

    /** Collapsed toolbar toggles are intentionally handled by the native bridge's typing state. */
    fun format(document: NoteDocument, selection: TextSelection, action: FormatAction): EditResult {
        val target = target(document, selection)
        val (start, end) = bounds(target.block.text, target.selection)
        if (start == end) return EditResult(target.document, TextSelection(target.block.id, start))
        val pieces = selectedRuns(target.block, start, end)
        val enabled = !pieces.all {
            when (action) {
                FormatAction.BOLD -> it.bold
                FormatAction.ITALIC -> it.italic
                FormatAction.UNDERLINE -> it.underline
            }
        }
        return changeSelection(target, start, end, pieces.map {
            when (action) {
                FormatAction.BOLD -> it.copy(bold = enabled)
                FormatAction.ITALIC -> it.copy(italic = enabled)
                FormatAction.UNDERLINE -> it.copy(underline = enabled)
            }
        })
    }

    fun size(document: NoteDocument, selection: TextSelection, sizeSp: Int): EditResult {
        require(sizeSp in 10..40) { "Text size must be between 10 and 40 sp" }
        val target = target(document, selection)
        val (start, end) = bounds(target.block.text, target.selection)
        if (start == end) {
            val changed = target.document.blocks.toMutableList()
            changed[target.index] = target.block.copy(baseSizeSp = sizeSp)
            return EditResult(ensure(target.document.copy(blocks = changed)), TextSelection(target.block.id, start))
        }
        return changeSelection(target, start, end, selectedRuns(target.block, start, end).map { it.copy(sizeSp = sizeSp) })
    }

    fun transform(document: NoteDocument, blockId: String, kind: BlockKind): NoteDocument {
        require(kind != BlockKind.IMAGE) { "Insert images with insertImages" }
        return ensure(document.copy(blocks = document.blocks.map {
            if (it.id == blockId && it.kind != BlockKind.IMAGE) {
                normalize(it.copy(kind = kind, checked = kind == BlockKind.CHECKLIST && it.checked))
            } else it
        }))
    }

    fun insertImages(document: NoteDocument, selection: TextSelection, imageIds: List<String>): EditResult {
        val target = target(document, selection)
        if (imageIds.isEmpty()) return EditResult(target.document, target.selection)
        require(imageIds.all { it.isNotBlank() }) { "Image references must not be blank" }
        val block = target.block
        val (start, end) = bounds(block.text, target.selection)
        val prefix = normalize(block.copy(text = block.text.substring(0, start), formats = clipped(block.formats, 0, start)))
        val tail = normalize(NoteBlock(
            kind = BlockKind.PARAGRAPH,
            text = block.text.substring(end),
            // A heading/list tail becomes a paragraph, retaining its existing character appearance.
            baseSizeSp = block.baseSizeSp ?: effectiveSize(block).takeIf { it != 16 },
            formats = clipped(block.formats, end, block.text.length)
        ))
        val replacement = listOf(prefix) + imageIds.map { NoteBlock(kind = BlockKind.IMAGE, imageId = it) } + tail
        val changed = target.document.blocks.toMutableList().apply {
            removeAt(target.index)
            addAll(target.index, replacement)
        }
        return EditResult(ensure(target.document.copy(blocks = changed)), TextSelection(tail.id))
    }

    fun removeImage(document: NoteDocument, imageId: String): NoteDocument = ensure(document.copy(
        blocks = document.blocks.filterNot { it.kind == BlockKind.IMAGE && it.imageId == imageId }
    ))

    fun setChecked(document: NoteDocument, blockId: String, checked: Boolean): NoteDocument = ensure(document.copy(
        blocks = document.blocks.map {
            if (it.id == blockId && it.kind == BlockKind.CHECKLIST) it.copy(checked = checked) else it
        }
    ))

    private val listKinds = setOf(BlockKind.BULLET, BlockKind.NUMBERED, BlockKind.CHECKLIST)

    private fun continuation(kind: BlockKind): BlockKind = when (kind) {
        BlockKind.HEADING1, BlockKind.HEADING2 -> BlockKind.PARAGRAPH
        else -> kind
    }

    private fun effectiveSize(block: NoteBlock): Int = block.baseSizeSp ?: when (block.kind) {
        BlockKind.HEADING1 -> 28
        BlockKind.HEADING2 -> 22
        else -> 16
    }

    private fun ensure(document: NoteDocument): NoteDocument {
        return if (document.blocks.lastOrNull()?.kind == BlockKind.IMAGE ||
            document.blocks.none { it.kind == BlockKind.PARAGRAPH }) {
            document.copy(blocks = document.blocks + NoteBlock())
        } else document
    }

    private data class Target(val document: NoteDocument, val index: Int, val block: NoteBlock, val selection: TextSelection)

    private fun target(document: NoteDocument, selection: TextSelection): Target {
        var working = ensure(document)
        var index = working.blocks.indexOfFirst { it.id == selection.blockId && it.kind != BlockKind.IMAGE }
        val actualSelection: TextSelection
        if (index < 0) {
            // The remembered block may have disappeared during a picker or restored selection.
            val paragraph = NoteBlock()
            working = working.copy(blocks = working.blocks + paragraph)
            index = working.blocks.lastIndex
            actualSelection = TextSelection(paragraph.id)
        } else actualSelection = selection
        val normalized = normalize(working.blocks[index])
        if (normalized != working.blocks[index]) {
            val blocks = working.blocks.toMutableList()
            blocks[index] = normalized
            working = working.copy(blocks = blocks)
        }
        val (start, end) = bounds(normalized.text, actualSelection)
        return Target(working, index, normalized, TextSelection(normalized.id, start, end))
    }

    private fun floorBoundary(text: String, index: Int): Int {
        val clamped = index.coerceIn(0, text.length)
        return if (clamped > 0 && clamped < text.length && text[clamped - 1].isHighSurrogate() && text[clamped].isLowSurrogate()) clamped - 1 else clamped
    }

    private fun ceilBoundary(text: String, index: Int): Int {
        val clamped = index.coerceIn(0, text.length)
        return if (clamped > 0 && clamped < text.length && text[clamped - 1].isHighSurrogate() && text[clamped].isLowSurrogate()) clamped + 1 else clamped
    }

    private fun bounds(text: String, selection: TextSelection): Pair<Int, Int> {
        val start = minOf(selection.start, selection.end).coerceIn(0, text.length)
        val end = maxOf(selection.start, selection.end).coerceIn(0, text.length)
        return if (start == end) floorBoundary(text, start).let { it to it }
        else floorBoundary(text, start) to ceilBoundary(text, end)
    }

    private fun affinity(block: NoteBlock, start: Int, end: Int): InlineFormat? {
        val at = when {
            start != end -> start
            start > 0 -> block.text.offsetByCodePoints(start, -1)
            else -> 0
        }
        return block.formats.firstOrNull { at >= it.start && at < it.endExclusive }
    }

    /** Clips to a source interval and rebases its beginning to destinationStart. */
    private fun clipped(formats: List<InlineFormat>, start: Int, end: Int, destinationStart: Int = 0): List<InlineFormat> =
        formats.mapNotNull {
            val left = maxOf(start, it.start)
            val right = minOf(end, it.endExclusive)
            if (left < right) it.copy(start = left - start + destinationStart, endExclusive = right - start + destinationStart) else null
        }

    private fun selectedRuns(block: NoteBlock, start: Int, end: Int): List<InlineFormat> {
        val result = ArrayList<InlineFormat>()
        var cursor = start
        for (format in block.formats) {
            if (format.endExclusive <= start) continue
            if (format.start >= end) break
            val left = maxOf(start, format.start)
            val right = minOf(end, format.endExclusive)
            if (cursor < left) result += InlineFormat(cursor, left)
            result += format.copy(start = left, endExclusive = right)
            cursor = right
        }
        if (cursor < end) result += InlineFormat(cursor, end)
        return result
    }

    private fun changeSelection(target: Target, start: Int, end: Int, selected: List<InlineFormat>): EditResult {
        val block = target.block
        val changed = target.document.blocks.toMutableList()
        changed[target.index] = normalize(block.copy(formats =
            clipped(block.formats, 0, start) + selected + clipped(block.formats, end, block.text.length, end)
        ))
        return EditResult(ensure(target.document.copy(blocks = changed)), TextSelection(block.id, start, end))
    }

    private data class Event(val index: Int, val format: InlineFormat, val entering: Boolean)

    private fun runs(text: String, formats: List<InlineFormat>): List<InlineFormat> {
        if (formats.isEmpty() || text.isEmpty()) return emptyList()
        val events = TreeMap<Int, MutableList<Event>>()
        formats.forEachIndexed { index, format ->
            val start = floorBoundary(text, format.start)
            val end = ceilBoundary(text, format.endExclusive)
            if (format.start < format.endExclusive && start < end && styled(format)) {
                val safe = format.copy(start = start, endExclusive = end)
                events.getOrPut(start) { ArrayList() }.add(Event(index, safe, true))
                events.getOrPut(end) { ArrayList() }.add(Event(index, safe, false))
            }
        }
        val sizes = TreeMap<Int, Int>()
        var bold = 0
        var italic = 0
        var underline = 0
        var previous = 0
        val result = ArrayList<InlineFormat>()
        for ((position, changes) in events) {
            if (previous < position) {
                appendRun(result, InlineFormat(previous, position, bold > 0, italic > 0, underline > 0, sizes.lastEntry()?.value))
            }
            for (event in changes) {
                val delta = if (event.entering) 1 else -1
                if (event.format.bold) bold += delta
                if (event.format.italic) italic += delta
                if (event.format.underline) underline += delta
                event.format.sizeSp?.let {
                    if (event.entering) sizes[event.index] = it else sizes.remove(event.index)
                }
            }
            previous = position
        }
        return result
    }

    private fun styled(format: InlineFormat): Boolean = format.bold || format.italic || format.underline || format.sizeSp != null

    private fun appendRun(result: MutableList<InlineFormat>, format: InlineFormat) {
        if (!styled(format)) return
        val previous = result.lastOrNull()
        if (previous != null && previous.endExclusive == format.start &&
            previous.bold == format.bold && previous.italic == format.italic &&
            previous.underline == format.underline && previous.sizeSp == format.sizeSp) {
            result[result.lastIndex] = previous.copy(endExclusive = format.endExclusive)
        } else result += format
    }
}
