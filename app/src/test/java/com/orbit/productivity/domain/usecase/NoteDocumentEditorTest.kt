package com.orbit.productivity.domain.usecase

import com.orbit.productivity.domain.model.BlockKind
import com.orbit.productivity.domain.model.InlineFormat
import com.orbit.productivity.domain.model.NoteBlock
import com.orbit.productivity.domain.model.NoteDocument
import com.orbit.productivity.domain.model.OrbitJson
import com.orbit.productivity.domain.model.TextSelection
import com.orbit.productivity.domain.usecase.NoteDocumentEditor.FormatAction
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class NoteDocumentEditorTest {
    private fun text(
        value: String, kind: BlockKind = BlockKind.PARAGRAPH,
        formats: List<InlineFormat> = emptyList(), checked: Boolean = false, size: Int? = null,
        id: String = "text"
    ) = NoteBlock(id = id, kind = kind, text = value, formats = formats, checked = checked, baseSizeSp = size)

    private fun document(vararg blocks: NoteBlock) = NoteDocument(blocks = blocks.toList())
    private fun selection(start: Int, end: Int = start, id: String = "text") = TextSelection(id, start, end)
    private fun block(result: NoteDocumentEditor.EditResult) = result.document.blocks.first { it.id == "text" }

    @Test fun overlapNormalizationCombinesFlagsAndLastExplicitSize() {
        val normalized = NoteDocumentEditor.normalize(text("abcdef", formats = listOf(
            InlineFormat(0, 4, bold = true, sizeSp = 18),
            InlineFormat(2, 6, italic = true),
            InlineFormat(3, 5, underline = true, sizeSp = 24)
        )))
        assertEquals(listOf(
            InlineFormat(0, 2, bold = true, sizeSp = 18),
            InlineFormat(2, 3, bold = true, italic = true, sizeSp = 18),
            InlineFormat(3, 4, bold = true, italic = true, underline = true, sizeSp = 24),
            InlineFormat(4, 5, italic = true, underline = true, sizeSp = 24),
            InlineFormat(5, 6, italic = true)
        ), normalized.formats)
        assertEquals(normalized, NoteDocumentEditor.normalize(normalized))
    }

    @Test fun normalizationClampsMergesAndNeverSplitsSurrogatePairs() {
        val normalized = NoteDocumentEditor.normalize(text("A😀BC", formats = listOf(
            InlineFormat(-4, 2, bold = true), InlineFormat(3, 90, bold = true),
            InlineFormat(4, 4, underline = true), InlineFormat(4, 1, italic = true),
            InlineFormat(0, 5)
        )))
        assertEquals(listOf(InlineFormat(0, 5, bold = true)), normalized.formats)
    }

    @Test fun togglesApplyAcrossGapsAndRemoveOnlyEntirelySelectedFormat() {
        val original = document(text("abcdef", formats = listOf(
            InlineFormat(0, 2, bold = true), InlineFormat(2, 4, italic = true),
            InlineFormat(4, 6, underline = true)
        )))
        val bold = NoteDocumentEditor.format(original, selection(0, 6), FormatAction.BOLD)
        assertEquals(listOf(
            InlineFormat(0, 2, bold = true), InlineFormat(2, 4, bold = true, italic = true),
            InlineFormat(4, 6, bold = true, underline = true)
        ), block(bold).formats)
        val unbold = NoteDocumentEditor.format(bold.document, selection(0, 6), FormatAction.BOLD)
        assertEquals(listOf(InlineFormat(2, 4, italic = true), InlineFormat(4, 6, underline = true)), block(unbold).formats)
        val italic = NoteDocumentEditor.format(unbold.document, selection(0, 4), FormatAction.ITALIC)
        val underline = NoteDocumentEditor.format(italic.document, selection(1, 5), FormatAction.UNDERLINE)
        assertEquals(listOf(
            InlineFormat(0, 1, italic = true), InlineFormat(1, 4, italic = true, underline = true),
            InlineFormat(4, 6, underline = true)
        ), block(underline).formats)
        assertEquals("abcdef", block(underline).text)
    }

    @Test fun selectionSizePreservesOtherFlagsAndCollapsedSizeChangesBaseOnly() {
        val original = document(text("abcd", formats = listOf(InlineFormat(0, 4, bold = true))))
        val sized = NoteDocumentEditor.size(original, selection(1, 3), 24)
        assertEquals(listOf(InlineFormat(0, 1, bold = true), InlineFormat(1, 3, bold = true, sizeSp = 24),
            InlineFormat(3, 4, bold = true)), block(sized).formats)
        val base = NoteDocumentEditor.size(sized.document, selection(2), 20)
        assertEquals(20, block(base).baseSizeSp)
        assertEquals(block(sized).formats, block(base).formats)
        assertEquals(base.document, NoteDocumentEditor.format(base.document, selection(2), FormatAction.BOLD).document)
    }

    @Test fun selectionInsideSurrogateExpandsSafelyAndReversedSelectionWorks() {
        val original = document(text("a😀z"))
        val styled = NoteDocumentEditor.format(original, selection(3, 2), FormatAction.UNDERLINE)
        assertEquals(selection(1, 3), styled.selection)
        assertEquals(listOf(InlineFormat(1, 3, underline = true)), block(styled).formats)
        val replaced = NoteDocumentEditor.replace(styled.document, selection(2, 3), "X")
        assertEquals("aXz", block(replaced).text)
        assertEquals(listOf(InlineFormat(1, 2, underline = true)), block(replaced).formats)
        val inserted = NoteDocumentEditor.replace(original, selection(2), "X")
        assertEquals("aX😀z", block(inserted).text)
        assertEquals(selection(2), inserted.selection)
    }

    @Test fun typingAtBothFormatBoundariesUsesLeftAffinityAndExplicitOverride() {
        val original = document(text("abcd", formats = listOf(InlineFormat(1, 3, bold = true))))
        val atStart = NoteDocumentEditor.replace(original, selection(1), "X")
        assertEquals("aXbcd", block(atStart).text)
        assertEquals(listOf(InlineFormat(2, 4, bold = true)), block(atStart).formats)
        val atEnd = NoteDocumentEditor.replace(original, selection(3), "X")
        assertEquals(listOf(InlineFormat(1, 4, bold = true)), block(atEnd).formats)
        val clear = NoteDocumentEditor.replace(original, selection(2), "X", InlineFormat(0, 0))
        assertEquals(listOf(InlineFormat(1, 2, bold = true), InlineFormat(3, 4, bold = true)), block(clear).formats)
        val typing = NoteDocumentEditor.replace(original, selection(2), "Y", InlineFormat(0, 0, italic = true, sizeSp = 18))
        assertEquals(listOf(InlineFormat(1, 2, bold = true), InlineFormat(2, 3, italic = true, sizeSp = 18),
            InlineFormat(3, 4, bold = true)), block(typing).formats)
        val beginning = NoteDocumentEditor.replace(document(text("abc", formats = listOf(InlineFormat(0, 2, underline = true)))), selection(0), "X")
        assertEquals(listOf(InlineFormat(0, 3, underline = true)), block(beginning).formats)
    }

    @Test fun replacementClipsAndRebasesFormatsWithoutLosingTail() {
        val original = document(text("before after", formats = listOf(
            InlineFormat(0, 6, bold = true), InlineFormat(7, 12, italic = true)
        )))
        val replaced = NoteDocumentEditor.replace(original, selection(3, 9), "XY", InlineFormat(0, 0, underline = true))
        assertEquals("befXYter", block(replaced).text)
        assertEquals(listOf(InlineFormat(0, 3, bold = true), InlineFormat(3, 5, underline = true),
            InlineFormat(5, 8, italic = true)), block(replaced).formats)
        assertEquals(selection(5), replaced.selection)
    }

    @Test fun enterContinuesCheckedListWithUncheckedItemAndPreservesTextStyles() {
        val original = document(text("abcd", BlockKind.CHECKLIST, listOf(InlineFormat(1, 4, bold = true)), checked = true))
        val split = NoteDocumentEditor.split(original, selection(2))
        val items = split.document.blocks.filter { it.kind == BlockKind.CHECKLIST }
        assertEquals(listOf("ab", "cd"), items.map { it.text })
        assertTrue(items[0].checked)
        assertFalse(items[1].checked)
        assertEquals(listOf(InlineFormat(1, 2, bold = true)), items[0].formats)
        assertEquals(listOf(InlineFormat(0, 2, bold = true)), items[1].formats)
        assertEquals(TextSelection(items[1].id), split.selection)
    }

    @Test fun enterFromHeadingContinuesParagraphAndEmptyListExitsWithoutExtraItem() {
        val split = NoteDocumentEditor.split(document(text("Title", BlockKind.HEADING1)), selection(2, 4))
        assertEquals(listOf("Ti", "e", ""), split.document.blocks.map { it.text })
        assertEquals(BlockKind.HEADING1, split.document.blocks[0].kind)
        assertEquals(BlockKind.PARAGRAPH, split.document.blocks[1].kind)
        assertEquals(TextSelection(split.document.blocks[1].id), split.selection)
        for (kind in listOf(BlockKind.BULLET, BlockKind.NUMBERED, BlockKind.CHECKLIST)) {
            val exited = NoteDocumentEditor.split(document(text("", kind, checked = true)), selection(0))
            assertEquals(BlockKind.PARAGRAPH, block(exited).kind)
            assertFalse(block(exited).checked)
            assertEquals(2, exited.document.blocks.size)
        }
    }

    @Test fun multilinePasteProducesBlocksRetainsTailAndReturnsEndpoint() {
        val original = document(text("abTAIL", BlockKind.NUMBERED, listOf(InlineFormat(2, 6, underline = true))))
        val pasted = NoteDocumentEditor.replace(original, selection(2), "one\r\ntwo\nthree", InlineFormat(0, 0, bold = true))
        val items = pasted.document.blocks.filter { it.kind == BlockKind.NUMBERED }
        assertEquals(listOf("abone", "two", "threeTAIL"), items.map { it.text })
        assertEquals("text", items.first().id)
        assertEquals(listOf(InlineFormat(2, 5, bold = true)), items[0].formats)
        assertEquals(listOf(InlineFormat(0, 3, bold = true)), items[1].formats)
        assertEquals(listOf(InlineFormat(0, 5, bold = true), InlineFormat(5, 9, underline = true)), items[2].formats)
        assertEquals(TextSelection(items[2].id, 5), pasted.selection)
    }

    @Test fun trailingNewlineCreatesEditableEmptyBlockAndPasteKeepsAllParagraphs() {
        val pasted = NoteDocumentEditor.replace(document(text("")), selection(0), "first\n\nlast\n")
        assertEquals(listOf("first", "", "last", ""), pasted.document.blocks.map { it.text })
        assertEquals(TextSelection(pasted.document.blocks.last().id), pasted.selection)
        val hundred = NoteDocumentEditor.replace(document(text("")), selection(0), (1..100).joinToString("\n") { "Paragraph $it" })
        assertEquals(100, hundred.document.blocks.size)
        assertEquals("Paragraph 100", hundred.document.blocks.last().text)
    }

    @Test fun backspaceDeletesWholeCodePointOrSelection() {
        val original = document(text("a😀z", formats = listOf(InlineFormat(1, 3, italic = true))))
        val removed = NoteDocumentEditor.backspace(original, selection(3))
        assertEquals("az", block(removed).text)
        assertTrue(block(removed).formats.isEmpty())
        assertEquals(selection(1), removed.selection)
        val selected = NoteDocumentEditor.backspace(original, selection(3, 1))
        assertEquals("az", block(selected).text)
        assertEquals(original, NoteDocumentEditor.backspace(original, selection(0)).document)
    }

    @Test fun joinRetainsBothFormatsAndPreviousChecklistStateAndRightBaseAppearance() {
        val first = text("ab", BlockKind.CHECKLIST, listOf(InlineFormat(0, 2, bold = true)), checked = true)
        val second = text("cd", formats = listOf(InlineFormat(0, 1, italic = true)), size = 24, id = "second")
        val joined = NoteDocumentEditor.backspace(document(first, second), selection(0, id = "second"))
        assertEquals("abcd", block(joined).text)
        assertTrue(block(joined).checked)
        assertEquals(BlockKind.CHECKLIST, block(joined).kind)
        assertEquals(listOf(InlineFormat(0, 2, bold = true), InlineFormat(2, 3, italic = true, sizeSp = 24),
            InlineFormat(3, 4, sizeSp = 24)), block(joined).formats)
        assertEquals(selection(2), joined.selection)
        assertFalse(joined.document.blocks.any { it.id == "second" })
    }

    @Test fun backspaceBeforeImageSelectsItWithoutRemovingIt() {
        val image = NoteBlock(id = "image-block", kind = BlockKind.IMAGE, imageId = "photo")
        val original = document(text("left", id = "left"), image, text("right"))
        val selected = NoteDocumentEditor.backspace(original, selection(0))
        assertEquals(original, selected.document)
        assertEquals("photo", selected.selectedImageId)
        assertEquals(selection(0), selected.selection)
        val removed = NoteDocumentEditor.removeImage(selected.document, "photo")
        assertEquals(listOf("left", "right"), removed.blocks.map { it.text })
    }

    @Test fun imageInsertionReplacesSelectionClipsSpansKeepsPickerOrderAndFocusesTail() {
        val original = document(text("before😀after", formats = listOf(
            InlineFormat(0, 8, bold = true), InlineFormat(8, 13, italic = true, sizeSp = 24)
        )))
        val inserted = NoteDocumentEditor.insertImages(original, selection(6, 8), listOf("purple", "green"))
        assertEquals(listOf(BlockKind.PARAGRAPH, BlockKind.IMAGE, BlockKind.IMAGE, BlockKind.PARAGRAPH), inserted.document.blocks.map { it.kind })
        assertEquals("before", inserted.document.blocks.first().text)
        assertEquals("after", inserted.document.blocks.last().text)
        assertEquals(listOf("purple", "green"), inserted.document.blocks.filter { it.kind == BlockKind.IMAGE }.map { it.imageId })
        assertEquals(listOf(InlineFormat(0, 6, bold = true)), inserted.document.blocks.first().formats)
        assertEquals(listOf(InlineFormat(0, 5, italic = true, sizeSp = 24)), inserted.document.blocks.last().formats)
        assertEquals(TextSelection(inserted.document.blocks.last().id), inserted.selection)
        val removed = NoteDocumentEditor.removeImage(inserted.document, "purple")
        assertEquals(listOf("green"), removed.blocks.filter { it.kind == BlockKind.IMAGE }.map { it.imageId })
        assertEquals("before\nafter", removed.plainText())
    }

    @Test fun imagesInsertedAtEndLeaveParagraphAndStaleSelectionAppends() {
        val original = document(text("body"))
        val inserted = NoteDocumentEditor.insertImages(original, selection(4), listOf("one", "two"))
        assertEquals(BlockKind.PARAGRAPH, inserted.document.blocks.last().kind)
        assertEquals("", inserted.document.blocks.last().text)
        val appended = NoteDocumentEditor.insertImages(original, selection(99, id = "deleted"), listOf("late"))
        assertEquals("body", appended.document.blocks.first().text)
        assertEquals("late", appended.document.blocks[appended.document.blocks.lastIndex - 1].imageId)
        assertEquals(TextSelection(appended.document.blocks.last().id), appended.selection)
    }

    @Test fun transformAndCheckControlsRetainContentAndOnlyCheckChecklistBlocks() {
        val source = text("keep😀text", formats = listOf(InlineFormat(0, 10, bold = true, underline = true)), size = 18)
        var current = document(source)
        for (kind in listOf(BlockKind.HEADING1, BlockKind.HEADING2, BlockKind.BULLET, BlockKind.NUMBERED, BlockKind.CHECKLIST, BlockKind.PARAGRAPH)) {
            current = NoteDocumentEditor.transform(current, "text", kind)
            val transformed = current.blocks.first()
            assertEquals(source.text, transformed.text)
            assertEquals(source.formats, transformed.formats)
            assertEquals(source.baseSizeSp, transformed.baseSizeSp)
            assertEquals(kind, transformed.kind)
            assertTrue(current.blocks.any { it.kind == BlockKind.PARAGRAPH })
        }
        current = NoteDocumentEditor.transform(current, "text", BlockKind.CHECKLIST)
        current = NoteDocumentEditor.setChecked(current, "text", true)
        assertTrue(current.blocks.first().checked)
        current = NoteDocumentEditor.setChecked(current, "text", false)
        assertFalse(current.blocks.first().checked)
        current = NoteDocumentEditor.transform(current, "text", BlockKind.HEADING2)
        current = NoteDocumentEditor.setChecked(current, "text", true)
        assertFalse(current.blocks.first().checked)
    }

    @Test fun imageInsertionAtUnsafeCursorRetainsWholeSurrogateAndHeadingSize() {
        val original = document(text("A😀B", BlockKind.HEADING2,
            listOf(InlineFormat(1, 3, italic = true))))
        val inserted = NoteDocumentEditor.insertImages(original, selection(2), listOf("photo"))
        val tail = inserted.document.blocks.first { it.id == inserted.selection.blockId }
        assertEquals("A", inserted.document.blocks.first().text)
        assertEquals("😀B", tail.text)
        assertEquals(BlockKind.PARAGRAPH, tail.kind)
        assertEquals(22, tail.baseSizeSp)
        assertEquals(listOf(InlineFormat(0, 2, italic = true)), tail.formats)
        val joined = NoteDocumentEditor.backspace(
            NoteDocumentEditor.removeImage(inserted.document, "photo"), inserted.selection)
        assertEquals("A😀B", block(joined).text)
        assertEquals(listOf(InlineFormat(1, 3, italic = true)), block(joined).formats)
    }

    @Test fun imageOnlyOrEmptyDocumentAlwaysRetainsEditableParagraph() {
        val image = NoteBlock(id = "image", kind = BlockKind.IMAGE, imageId = "photo")
        assertEquals(BlockKind.PARAGRAPH, NoteDocumentEditor.removeImage(document(image), "missing").blocks.last().kind)
        val emptied = NoteDocumentEditor.removeImage(document(image), "photo")
        assertEquals(1, emptied.blocks.size)
        assertEquals(BlockKind.PARAGRAPH, emptied.blocks.single().kind)
        val typed = NoteDocumentEditor.replace(NoteDocument(blocks = emptyList()), selection(0), "new")
        assertEquals("new", typed.document.blocks.last().text)
        assertTrue(typed.document.blocks.all { it.kind == BlockKind.PARAGRAPH })
    }

    @Test fun richDocumentRoundTripRetainsStylesChecksImagesAndSubsequentEditing() {
        val original = document(
            text("A😀B", BlockKind.CHECKLIST, listOf(InlineFormat(1, 3, bold = true, italic = true, underline = true, sizeSp = 24)), checked = true),
            NoteBlock(id = "photo-block", kind = BlockKind.IMAGE, imageId = "photo-id"),
            text("tail", id = "tail")
        )
        val encoded = OrbitJson.encodeToString(original)
        val restored = OrbitJson.decodeFromString<NoteDocument>(encoded)
        assertEquals(original, restored)
        val replaced = NoteDocumentEditor.replace(restored, selection(3), "X")
        assertEquals("A😀XB", block(replaced).text)
        assertTrue(block(replaced).checked)
        assertEquals(listOf(InlineFormat(1, 4, bold = true, italic = true, underline = true, sizeSp = 24)), block(replaced).formats)
        assertEquals(listOf("photo-id"), replaced.document.blocks.filter { it.kind == BlockKind.IMAGE }.map { it.imageId })
        assertEquals(replaced.document, OrbitJson.decodeFromString<NoteDocument>(OrbitJson.encodeToString(replaced.document)))
    }
}
