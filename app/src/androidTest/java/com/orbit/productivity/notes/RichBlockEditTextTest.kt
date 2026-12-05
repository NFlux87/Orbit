package com.orbit.productivity.notes

import android.text.style.AbsoluteSizeSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.NoteDocumentEditor
import com.orbit.productivity.ui.notes.RichBlockEditText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RichBlockEditTextTest {
    @Test fun supportedStylesRenderWithoutResettingNativeTextOrSelection() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val block = NoteBlock(text = "Orbit text", formats = listOf(InlineFormat(0, 5, bold = true, italic = true, underline = true, sizeSp = 24)))
            val field = RichBlockEditText(context)
            field.render(block, TextSelection(block.id, 2, 4), 1)
            val editable = field.text
            assertEquals(2, field.selectionStart)
            assertEquals(4, field.selectionEnd)
            assertEquals(1, editable.getSpans(0, 5, StyleSpan::class.java).size)
            assertEquals(1, editable.getSpans(0, 5, UnderlineSpan::class.java).size)
            val size = editable.getSpans(0, 5, AbsoluteSizeSpan::class.java).single()
            assertEquals(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 24f, context.resources.displayMetrics).toInt(), size.size)
            assertFalse(size.dip)
            field.render(block, TextSelection(block.id, 2, 4), 1)
            assertSame(editable, field.text)
            assertEquals(2, field.selectionStart)
            assertEquals(4, field.selectionEnd)
            field.release()
        }
    }

    @Test fun softImeEnterAndDeleteUseRealBlockOperationsAndKeepChecklistHistory() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val original = NoteBlock(kind = BlockKind.CHECKLIST, text = "checked item", checked = true)
            var document = NoteDocument(blocks = listOf(original, NoteBlock()))
            var selection = TextSelection(original.id, original.text.length)
            val field = RichBlockEditText(context)
            field.selectionChanged = { selection = it }
            field.replace = { range, text -> NoteDocumentEditor.replace(document, range, text).let { document = it.document; selection = it.selection } }
            field.enter = { NoteDocumentEditor.split(document, selection).let { document = it.document; selection = it.selection } }
            field.backspaceAtStart = { NoteDocumentEditor.backspace(document, selection).let { document = it.document; selection = it.selection } }
            field.render(original, selection, 1)
            val connection = field.onCreateInputConnection(EditorInfo())!!
            assertTrue(connection.commitText("\n", 1))
            assertTrue(document.blocks.first().checked)
            assertEquals(BlockKind.CHECKLIST, document.blocks[1].kind)
            assertFalse(document.blocks[1].checked)
            field.render(document.blocks[1], selection, 2)
            assertTrue(connection.deleteSurroundingText(1, 0))
            assertEquals(original.id, selection.blockId)
            assertEquals("checked item", document.blocks.first().text)
            assertTrue(document.blocks.first().checked)
            field.release()
        }
    }

    @Test fun nativeMultilinePastePreservesTextAndHardwareBackspaceSelectsImageInsteadOfDeletingIt() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val before = NoteBlock(text = "a😀b", formats = listOf(InlineFormat(1, 3, bold = true)))
            var document = NoteDocument(blocks = listOf(before))
            var selection = TextSelection(before.id, 3)
            val field = RichBlockEditText(context)
            field.replace = { range, text -> NoteDocumentEditor.replace(document, range, text).let { document = it.document; selection = it.selection } }
            field.render(before, selection, 1)
            field.text.insert(3, "one\ntwo")
            assertEquals("a😀one\ntwob", document.plainText())
            val inserted = NoteDocumentEditor.insertImages(document, selection, listOf("real-image-reference"))
            document = inserted.document; selection = inserted.selection
            var selectedImage: String? = null
            field.backspaceAtStart = {
                val result = NoteDocumentEditor.backspace(document, selection)
                document = result.document; selection = result.selection; selectedImage = result.selectedImageId
            }
            field.render(document.blocks.first { it.id == selection.blockId }, selection, 2)
            assertTrue(field.onKeyDown(KeyEvent.KEYCODE_DEL, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)))
            assertEquals("real-image-reference", selectedImage)
            assertEquals(1, document.blocks.count { it.kind == BlockKind.IMAGE })
            field.release()
        }
    }
}
